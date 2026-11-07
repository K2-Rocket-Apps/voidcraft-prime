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
import dev.voidcraft.domain.transporter.TransporterDiscoveryRules;
import dev.voidcraft.domain.transporter.TransporterSystem;
import dev.voidcraft.domain.transporter.TransporterTypes;
import dev.voidcraft.model.block.BlockMutation;
import dev.voidcraft.model.block.BlockMutationPlan;
import dev.voidcraft.model.block.PlanId;
import dev.voidcraft.model.component.ComponentCause;
import dev.voidcraft.model.component.ComponentHealth;
import dev.voidcraft.model.component.ComponentOperatingState;
import dev.voidcraft.model.component.ComponentRecord;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockFacing;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * ADR-0152 through the real discovery, power topology and allocation: a placed core and buffer become loads only by
 * what {@link TransporterSystem} reserved in P3, the core is IDLE only while P5 serves it, and a cut conduit or a
 * destroyed core takes the installation OFFLINE.
 */
class TransporterPowerIntegrationTest {

    private static final BlockCell SUPPLY = new BlockCell(0, 9, 0);
    private static final BlockCell CONDUIT = new BlockCell(1, 9, 0);
    private static final BlockCell CORE = new BlockCell(2, 9, 0);
    private static final BlockCell BUFFER = new BlockCell(2, 9, 1);
    private static final BlockCell PAD = new BlockCell(4, 8, 0);

    private FakeShipWorld world;
    private ShipKey ship;
    private ComponentRegistry registry;
    private PowerNetworkSystem power;
    private PowerAllocationSystem allocation;
    private IncrementalComponentDiscovery discovery;
    private TransporterSystem transporters;
    private long nextPlan = 1_500L;

    @BeforeEach
    void setUp() {
        world = FakeShipWorld.withOnePlateShip();
        ship = world.directory().activeShips().iterator().next().ship();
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
        transporters = new TransporterSystem(registry, TransporterSystem.PowerPort.ofAllocation(allocation));
        world.suspend(ship);
        world.reload(ship);
        drainDiscovery();
    }

    @Test
    @DisplayName("an unwired core is OFFLINE; wired, it and its buffer are served their idle watts and it is IDLE")
    void servedOnlyWhenWired() {
        commit(BlockMutation.SetBlock.oriented(CORE, TransporterTypes.CORE_BLOCK, BlockFacing.WEST),
                BlockMutation.SetBlock.oriented(BUFFER, TransporterTypes.BUFFER_BLOCK, BlockFacing.WEST),
                new BlockMutation.SetBlock(PAD, TransporterTypes.PAD_BLOCK));
        drainDiscovery();
        tick();
        assertEquals(TransporterSystem.InstallationState.OFFLINE, view().state(), "nothing feeds it yet");
        assertEquals(1, view().installation().pads().size());

        commit(new BlockMutation.SetBlock(SUPPLY, PowerTypes.GENERATOR_BLOCK),
                new BlockMutation.SetBlock(CONDUIT, PowerTypes.CONDUIT_BLOCK));
        drainDiscovery();
        tick();
        TransporterSystem.InstallationView fed = view();
        assertEquals(TransporterSystem.InstallationState.IDLE, fed.state());
        assertEquals(40, fed.coreDemand());
        assertEquals(40.0, fed.coreServed(), 1e-9);
        var shares = allocation.last(ship).orElseThrow().attached();
        assertEquals(40, shares.get(core().key()).demand());
        assertEquals(30, shares.get(buffer().key()).demand(), "the buffer's idle watts reach the solve too");

        commit(new BlockMutation.RemoveBlock(CONDUIT));
        drainDiscovery();
        tick();
        assertEquals(TransporterSystem.InstallationState.OFFLINE, view().state(), "cut off, she goes OFFLINE");
    }

    @Test
    @DisplayName("a destroyed core reserves nothing, is no load in the solve, and is OFFLINE")
    void destroyedCore() {
        commit(new BlockMutation.SetBlock(SUPPLY, PowerTypes.GENERATOR_BLOCK),
                new BlockMutation.SetBlock(CONDUIT, PowerTypes.CONDUIT_BLOCK),
                BlockMutation.SetBlock.oriented(CORE, TransporterTypes.CORE_BLOCK, BlockFacing.WEST));
        drainDiscovery();
        tick();
        assertEquals(TransporterSystem.InstallationState.IDLE, view().state());

        ComponentRecord core = core();
        registry.update(core.key(), ship, core.revision(), new ComponentHealth(0, core.health().maximum()),
                ComponentOperatingState.DESTROYED, core.extension(), ComponentCause.DAMAGE, world.tick())
                .orElseThrow();
        tick();
        assertEquals(TransporterSystem.InstallationState.OFFLINE, view().state());
        assertTrue(allocation.last(ship).orElseThrow().attached().get(core.key()) == null,
                "a destroyed core is not a load");
    }

    @Test
    @DisplayName("a projector table asks for its 40 W only while a console is bound to it, and is served when wired")
    void projectorTable() {
        BlockCell table = new BlockCell(1, 9, 1);
        commit(new BlockMutation.SetBlock(SUPPLY, PowerTypes.GENERATOR_BLOCK),
                new BlockMutation.SetBlock(CONDUIT, PowerTypes.CONDUIT_BLOCK),
                BlockMutation.SetBlock.oriented(table, TransporterTypes.PROJECTOR_BLOCK, BlockFacing.SOUTH));
        drainDiscovery();
        boolean[] bound = {false};
        transporters.useProjectors((onShip, key) -> bound[0]);
        tick();
        List<ComponentRecord> tables = transporters.projectorsOf(ship);
        assertEquals(1, tables.size(), "discovered from its block");
        ComponentRecord record = tables.get(0);
        assertEquals(TransporterTypes.PROJECTOR, record.typeId());
        assertTrue(allocation.last(ship).orElseThrow().attached().get(record.key()) == null,
                "no console, no load");
        assertTrue(!transporters.projectorServed(ship, record.key()));

        bound[0] = true;
        tick();
        assertEquals(40, allocation.last(ship).orElseThrow().attached().get(record.key()).demand());
        assertTrue(transporters.projectorServed(ship, record.key()), "wired and bound: it draws the hologram");

        commit(new BlockMutation.RemoveBlock(CONDUIT));
        drainDiscovery();
        tick();
        assertTrue(!transporters.projectorServed(ship, record.key()), "cut off: the console draws it again");
    }

    private TransporterSystem.InstallationView view() {
        List<TransporterSystem.InstallationView> views = transporters.installationsOf(ship);
        assertEquals(1, views.size());
        return views.get(0);
    }

    private ComponentRecord core() {
        return registry.byCapability(ship, TransporterTypes.CONTROL).get(0);
    }

    private ComponentRecord buffer() {
        return registry.byCapability(ship, TransporterTypes.POWERED).stream()
                .filter(record -> record.typeId().equals(TransporterTypes.PATTERN_BUFFER)).findFirst().orElseThrow();
    }

    /** P3, P5 and P6 of one tick, in the server's order. */
    private void tick() {
        for (int attempts = 0; attempts < 1_000 && (power.published(ship).isEmpty() || power.dirty(ship));
                attempts++) {
            power.pumpTopology();
        }
        transporters.declareDemand(world.handleOf(ship));
        allocation.solve(world.handleOf(ship), world.tick()).orElseThrow();
        transporters.step(ship);
    }

    private void commit(BlockMutation... mutations) {
        world.blocks().commit(new BlockMutationPlan(
                world.handleOf(ship), new PlanId(nextPlan++), List.of(mutations))).orElseThrow();
    }

    private void drainDiscovery() {
        int guard = 0;
        while (discovery.hasPendingDiscovery()) {
            discovery.processDiscovery(world.tick(), 64);
            assertTrue(++guard < 10_000, "transporter discovery did not converge");
        }
    }
}
