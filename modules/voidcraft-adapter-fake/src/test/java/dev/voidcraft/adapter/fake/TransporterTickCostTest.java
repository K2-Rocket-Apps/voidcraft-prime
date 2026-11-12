package dev.voidcraft.adapter.fake;

import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.component.ComponentDiscoveryCatalog;
import dev.voidcraft.domain.component.ComponentRegistry;
import dev.voidcraft.domain.component.ComponentTypeCatalog;
import dev.voidcraft.domain.component.IncrementalComponentDiscovery;
import dev.voidcraft.domain.power.PowerAllocationSystem;
import dev.voidcraft.domain.power.PowerDiscoveryRules;
import dev.voidcraft.domain.power.PowerNetworkSystem;
import dev.voidcraft.domain.power.PowerTopologyBudgets;
import dev.voidcraft.domain.power.PowerTopologyScheduler;
import dev.voidcraft.domain.power.PowerTypes;
import dev.voidcraft.domain.power.SpanningForestEngine;
import dev.voidcraft.domain.transporter.TransportJournalPort;
import dev.voidcraft.domain.transporter.TransportOperations;
import dev.voidcraft.domain.transporter.TransportPassengerPort;
import dev.voidcraft.domain.transporter.TransporterDiscoveryRules;
import dev.voidcraft.domain.transporter.TransporterSystem;
import dev.voidcraft.domain.transporter.TransporterTypes;
import dev.voidcraft.model.block.BlockMutation;
import dev.voidcraft.model.block.BlockMutationPlan;
import dev.voidcraft.model.block.PlanId;
import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockFacing;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.transporter.TransportAnchor;
import dev.voidcraft.model.transporter.TransportJournalEntry;
import dev.voidcraft.model.transporter.TransportOperationId;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/**
 * What the transporter's own server work costs a tick (ADR-0152 Amendment 11, plan section 20.1), in process: eight
 * installations of sixteen pads on one ship, idle and with one transporting, P3 demand, P6 step, P7 resolve and P8
 * commit timed apart from the power solve. A regression guard with a generous bound, not the reference server's
 * measurement: it prints the numbers it saw.
 */
class TransporterTickCostTest {

    private static final int INSTALLATIONS = 8;
    private static final int TICKS = 400;

    @Test
    void eightInstallationsCostWellUnderTwoMillisecondsATick() {
        FakeShipWorld world = FakeShipWorld.withOnePlateShip();
        ShipKey ship = world.directory().activeShips().iterator().next().ship();
        ComponentTypeCatalog types = new ComponentTypeCatalog();
        PowerTypes.registerInto(types);
        TransporterTypes.registerInto(types);
        ComponentRegistry registry = new ComponentRegistry(types);
        PowerNetworkSystem power = new PowerNetworkSystem(registry,
                new PowerTopologyScheduler(PowerTopologyBudgets.tierS(), SpanningForestEngine::new));
        PowerAllocationSystem allocation = new PowerAllocationSystem(registry, power);
        registry.addListener(power);
        registry.addListener(allocation);
        world.lifecycle().addLifecycleListener(power);
        world.lifecycle().addLifecycleListener(allocation);
        ComponentDiscoveryCatalog rules = new ComponentDiscoveryCatalog();
        PowerDiscoveryRules.registerInto(rules);
        TransporterDiscoveryRules.registerInto(rules);
        IncrementalComponentDiscovery discovery = new IncrementalComponentDiscovery(registry, rules, world.blocks(),
                world.lifecycle());
        Map<UUID, ModelPoint> aboard = new LinkedHashMap<>();
        TransportOperations operations = new TransportOperations(new TransporterSystem(registry,
                TransporterSystem.PowerPort.ofAllocation(allocation)), new TransportOperations.Ports(world.state(),
                        world.blocks(), new TransportPassengerPort() {
                            @Override
                            public List<Passenger> standingOn(ShipHandle on, BlockCell pad) {
                                List<Passenger> found = new ArrayList<>();
                                aboard.forEach((actor, at) -> {
                                    if (TransportOperations.standingOn(pad, at)) {
                                        found.add(new Passenger(actor, at, 0.0));
                                    }
                                });
                                return found;
                            }

                            @Override
                            public Optional<Passenger> find(UUID actor, ShipHandle on) {
                                ModelPoint at = aboard.get(actor);
                                return at == null ? Optional.empty() : Optional.of(new Passenger(actor, at, 0.0));
                            }
                        }, move -> aboard.put(move.actor(), ((TransportAnchor.Ship) move.to()).feet()),
                        new TransportJournalPort() {
                            @Override
                            public void append(TransportJournalEntry entry) {
                            }

                            @Override
                            public boolean durable(TransportOperationId operation) {
                                return true;
                            }

                            @Override
                            public long serverEpoch() {
                                return 1;
                            }
                        }));
        world.suspend(ship);
        world.reload(ship);
        List<BlockMutation> blocks = new ArrayList<>();
        for (int i = 0; i < INSTALLATIONS; i++) {
            int z = i * 24;
            blocks.add(new BlockMutation.SetBlock(new BlockCell(0, 9, z), PowerTypes.REACTOR_CORE_BLOCK));
            blocks.add(new BlockMutation.SetBlock(new BlockCell(1, 9, z), PowerTypes.CONDUIT_BLOCK));
            blocks.add(BlockMutation.SetBlock.oriented(new BlockCell(2, 9, z), TransporterTypes.CORE_LIGHT_BLOCK,
                    BlockFacing.WEST));
            blocks.add(new BlockMutation.SetBlock(new BlockCell(4, 9, z + 2), TransporterTypes.PAD_BLOCK));
            blocks.add(new BlockMutation.SetBlock(new BlockCell(4, 9, z + 5), TransporterTypes.PAD_BLOCK));
        }
        world.blocks().commit(new BlockMutationPlan(world.handleOf(ship), new PlanId(9_000), blocks)).orElseThrow();
        int guard = 0;
        while (discovery.hasPendingDiscovery()) {
            discovery.processDiscovery(world.tick(), 256);
            assertTrue(++guard < 10_000);
        }
        UUID crew = UUID.randomUUID();
        aboard.put(crew, new ModelPoint(4.5, 10.0, 2.5));
        long[] idle = new long[TICKS];
        long[] busy = new long[TICKS];
        for (int tick = 0; tick < 2 * TICKS; tick++) {
            for (int attempts = 0; attempts < 1_000 && (power.published(ship).isEmpty() || power.dirty(ship));
                    attempts++) {
                power.pumpTopology();
            }
            if (tick == TICKS) {
                ComponentKey core = registry.byCapability(ship, TransporterTypes.CONTROL).get(0).key();
                List<ComponentKey> pads = registry.byCapability(ship, TransporterTypes.BINDABLE).stream()
                        .filter(record -> record.placement().cell().z() < 24).map(record -> record.key())
                        .sorted(java.util.Comparator.comparingLong(ComponentKey::value)).toList();
                operations.selectTarget(world.handleOf(ship), core, pads.get(0), pads.get(1));
                operations.lock(world.handleOf(ship), core);
                operations.energize(world.handleOf(ship), core, 0, Optional.empty(), world.tick().tick());
            }
            long now = world.tick().tick();
            ShipHandle handle = world.handleOf(ship);
            long start = System.nanoTime();
            operations.declareDemand(handle);
            long demand = System.nanoTime() - start;
            allocation.solve(handle, world.tick()).orElseThrow();
            start = System.nanoTime();
            operations.step(handle, now);
            operations.resolve(handle, now);
            operations.commit(handle, now);
            long cost = demand + System.nanoTime() - start;
            (tick < TICKS ? idle : busy)[tick % TICKS] = cost;
            world.advanceTick();
        }
        long idleP95 = percentile(idle, 0.95);
        long busyP95 = percentile(busy, 0.95);
        System.out.printf(java.util.Locale.ROOT, "TRANSPORTER_TICK_COST installations=%d idle p50=%d ns p95=%d ns"
                + " busy p50=%d ns p95=%d ns max=%d ns%n", INSTALLATIONS, percentile(idle, 0.5), idleP95,
                percentile(busy, 0.5), busyP95, percentile(busy, 1.0));
        assertTrue(operations.viewsOf(ship).size() == INSTALLATIONS, "eight installations bound");
        assertTrue(idleP95 < 2_000_000L, "idle p95 " + idleP95 + " ns");
        assertTrue(busyP95 < 2_000_000L, "busy p95 " + busyP95 + " ns");
    }

    private static long percentile(long[] samples, double share) {
        long[] sorted = samples.clone();
        java.util.Arrays.sort(sorted);
        int index = (int) Math.min(sorted.length - 1, Math.ceil(share * sorted.length) - 1);
        return sorted[Math.max(0, index)];
    }
}
