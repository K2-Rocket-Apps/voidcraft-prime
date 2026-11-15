package dev.voidcraft.adapter.fake;

import static org.junit.jupiter.api.Assertions.assertEquals;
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
import dev.voidcraft.domain.transporter.TransportFaultPoint;
import dev.voidcraft.domain.transporter.TransportJournalPort;
import dev.voidcraft.domain.transporter.TransportOperations;
import dev.voidcraft.domain.transporter.TransportPassengerPort;
import dev.voidcraft.domain.transporter.TransportRecovery;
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
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

/**
 * Plan section 19.6, in process: a stop at each fault point of an operation, then a boot that rebuilds the transporter
 * from the journal the stopped run left. Nobody is moved twice, nobody is in two places, recovery moves nobody, and
 * every intent ends settled.
 */
class TransportRecoveryTest {

    private static final BlockCell SUPPLY = new BlockCell(0, 9, 0);
    private static final BlockCell CONDUIT = new BlockCell(1, 9, 0);
    private static final BlockCell CORE = new BlockCell(2, 9, 0);
    private static final BlockCell PAD_A = new BlockCell(4, 9, 2);
    private static final BlockCell PAD_B = new BlockCell(4, 9, 5);

    /** The simulated stop. */
    private static final class Stop extends RuntimeException {
        private static final long serialVersionUID = 1L;

        Stop(TransportFaultPoint point) {
            super("stopped at " + point);
        }
    }

    @ParameterizedTest(name = "stop at {0}")
    @EnumSource(TransportFaultPoint.class)
    void stopAndBoot(TransportFaultPoint point) {
        Rig run = new Rig();
        UUID crew = UUID.randomUUID();
        run.feet.put(crew, slotOf(PAD_A));
        run.operations.useFaultHook(reached -> {
            if (reached == point) {
                throw new Stop(point);
            }
        });
        ComponentKey core = run.core();
        run.operations.selectTarget(run.handle(), core, run.padAt(PAD_A), run.padAt(PAD_B));
        run.operations.lock(run.handle(), core);
        run.operations.energize(run.handle(), core, 0, Optional.empty(), run.now());
        boolean stopped = false;
        for (int ticks = 0; ticks < 600 && !stopped; ticks++) {
            try {
                run.tick();
            } catch (Stop expected) {
                stopped = true;
            }
        }
        assertTrue(stopped, "the run reached " + point);
        int movedBeforeStop = run.moved.getOrDefault(crew, 0);
        assertTrue(movedBeforeStop <= 1, "moved at most once before the stop");
        ModelPoint where = run.feet.get(crew);
        assertTrue(where.equals(slotOf(PAD_A)) || where.equals(slotOf(PAD_B)), "in one place: " + where);

        // The boot: everything in memory is gone; only the journal and the player's saved position remain.
        List<TransportJournalEntry> journal = new ArrayList<>(run.journal);
        List<TransportJournalEntry.Settled> settlements = TransportRecovery.settle(journal, 0);
        journal.addAll(settlements);
        assertTrue(TransportRecovery.allSettled(journal), "every intent settled after the boot");
        boolean committed = run.journal.stream().anyMatch(TransportJournalEntry.Committed.class::isInstance);
        for (TransportJournalEntry.Settled settled : settlements) {
            assertEquals(committed ? TransportJournalEntry.Outcome.RECOVERED_COMMITTED
                    : TransportJournalEntry.Outcome.RECOVERED_UNCERTAIN, settled.outcome());
        }

        Rig boot = new Rig();
        boot.feet.put(crew, where);
        for (int ticks = 0; ticks < 200; ticks++) {
            boot.tick();
        }
        assertEquals(where, boot.feet.get(crew), "recovery moves nobody");
        assertTrue(boot.moved.isEmpty());
        assertTrue(boot.journal.isEmpty(), "and the new run starts nothing by itself");
    }

    private static ModelPoint slotOf(BlockCell pad) {
        return new ModelPoint(pad.x() + 0.5, pad.y() + 1.0, pad.z() + 0.5);
    }

    /** One server's worth of the transporter on a fake ship. */
    private static final class Rig {
        private final FakeShipWorld world = FakeShipWorld.withOnePlateShip();
        private final ShipKey ship = world.directory().activeShips().iterator().next().ship();
        private final ComponentRegistry registry;
        private final PowerNetworkSystem power;
        private final PowerAllocationSystem allocation;
        private final IncrementalComponentDiscovery discovery;
        private final TransportOperations operations;
        private final Map<UUID, ModelPoint> feet = new HashMap<>();
        private final Map<UUID, Integer> moved = new HashMap<>();
        private final List<TransportJournalEntry> journal = new ArrayList<>();
        private final Set<TransportOperationId> durable = new HashSet<>();
        private long nextPlan = 3_000L;

        private Rig() {
            ComponentTypeCatalog types = new ComponentTypeCatalog();
            PowerTypes.registerInto(types);
            TransporterTypes.registerInto(types);
            registry = new ComponentRegistry(types);
            power = new PowerNetworkSystem(registry,
                    new PowerTopologyScheduler(PowerTopologyBudgets.tierS(), SpanningForestEngine::new));
            allocation = new PowerAllocationSystem(registry, power);
            registry.addListener(power);
            registry.addListener(allocation);
            world.lifecycle().addLifecycleListener(power);
            world.lifecycle().addLifecycleListener(allocation);
            ComponentDiscoveryCatalog rules = new ComponentDiscoveryCatalog();
            PowerDiscoveryRules.registerInto(rules);
            TransporterDiscoveryRules.registerInto(rules);
            discovery = new IncrementalComponentDiscovery(registry, rules, world.blocks(), world.lifecycle());
            operations = new TransportOperations(new TransporterSystem(registry,
                    TransporterSystem.PowerPort.ofAllocation(allocation)), new TransportOperations.Ports(
                            world.state(), world.blocks(), new Passengers(), move -> {
                                feet.put(move.actor(), ((TransportAnchor.Ship) move.to()).feet());
                                moved.merge(move.actor(), 1, Integer::sum);
                            }, new Journal()));
            world.suspend(ship);
            world.reload(ship);
            drain();
            world.blocks().commit(new BlockMutationPlan(world.handleOf(ship), new PlanId(nextPlan++), List.of(
                    new BlockMutation.SetBlock(SUPPLY, PowerTypes.REACTOR_CORE_BLOCK),
                    new BlockMutation.SetBlock(CONDUIT, PowerTypes.CONDUIT_BLOCK),
                    BlockMutation.SetBlock.oriented(CORE, TransporterTypes.CORE_LIGHT_BLOCK, BlockFacing.WEST),
                    new BlockMutation.SetBlock(PAD_A, TransporterTypes.PAD_BLOCK),
                    new BlockMutation.SetBlock(PAD_B, TransporterTypes.PAD_BLOCK)))).orElseThrow();
            drain();
            tick();
        }

        private ShipHandle handle() {
            return world.handleOf(ship);
        }

        private long now() {
            return world.tick().tick();
        }

        private ComponentKey core() {
            return registry.byCapability(ship, TransporterTypes.CONTROL).get(0).key();
        }

        private ComponentKey padAt(BlockCell cell) {
            return registry.byCapability(ship, TransporterTypes.BINDABLE).stream()
                    .filter(record -> record.placement().cell().equals(cell)).findFirst().orElseThrow().key();
        }

        private void tick() {
            for (int attempts = 0; attempts < 1_000 && (power.published(ship).isEmpty() || power.dirty(ship));
                    attempts++) {
                power.pumpTopology();
            }
            long now = now();
            try {
                operations.declareDemand(handle());
                allocation.solve(handle(), world.tick()).orElseThrow();
                operations.step(handle(), now);
                operations.resolve(handle(), now);
                operations.commit(handle(), now);
            } finally {
                world.advanceTick();
            }
        }

        private void drain() {
            int guard = 0;
            while (discovery.hasPendingDiscovery()) {
                discovery.processDiscovery(world.tick(), 64);
                assertTrue(++guard < 10_000, "discovery did not converge");
            }
        }

        private final class Passengers implements TransportPassengerPort {
            @Override
            public List<Passenger> standingOn(ShipHandle on, BlockCell pad) {
                List<Passenger> found = new ArrayList<>();
                feet.forEach((actor, at) -> {
                    if (Math.abs(at.x() - (pad.x() + 0.5)) < 0.7 && Math.abs(at.z() - (pad.z() + 0.5)) < 0.7
                            && Math.abs(at.y() - (pad.y() + 1.0)) < 0.7) {
                        found.add(new Passenger(actor, at, 0.0));
                    }
                });
                return found;
            }

            @Override
            public Optional<Passenger> find(UUID actor, ShipHandle on) {
                ModelPoint at = feet.get(actor);
                return at == null ? Optional.empty() : Optional.of(new Passenger(actor, at, 0.0));
            }
        }

        private final class Journal implements TransportJournalPort {
            @Override
            public void append(TransportJournalEntry entry) {
                journal.add(entry);
                if (entry instanceof TransportJournalEntry.Intent intent) {
                    durable.add(intent.operation());
                }
            }

            @Override
            public boolean durable(TransportOperationId operation) {
                return durable.contains(operation);
            }

            @Override
            public long serverEpoch() {
                return 1;
            }
        }
    }
}
