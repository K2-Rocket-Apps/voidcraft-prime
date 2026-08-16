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
import dev.voidcraft.domain.shield.ShieldCommandOrigin;
import dev.voidcraft.domain.shield.ShieldEmitterTypes;
import dev.voidcraft.domain.shield.ShieldPowerSystem;
import dev.voidcraft.domain.shield.ShieldSystem;
import dev.voidcraft.model.block.BlockMutation;
import dev.voidcraft.model.block.BlockMutationPlan;
import dev.voidcraft.model.block.PlanId;
import dev.voidcraft.model.component.ComponentCause;
import dev.voidcraft.model.component.ComponentHealth;
import dev.voidcraft.model.component.ComponentOperatingState;
import dev.voidcraft.model.component.ComponentPlacement;
import dev.voidcraft.model.component.ComponentRecord;
import dev.voidcraft.model.power.PowerPublishedView;
import dev.voidcraft.model.power.PowerShedReason;
import dev.voidcraft.model.shield.ShieldFaultCode;
import dev.voidcraft.model.shield.ShieldFrequencyTuning;
import dev.voidcraft.model.shield.ShieldPowerView;
import dev.voidcraft.model.shield.ShieldQuadrantStatus;
import dev.voidcraft.model.shield.ShieldRegion;
import dev.voidcraft.model.shield.ShieldTuning;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.ModelVector;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Issue #21 end to end through the fake Ship API: discovered generator and conduit blocks feed a
 * shield emitter by adjacency, mining the conduit starves the quadrant, an alternate route
 * restores it, and a spoofing client's origin is refused. The suite composes only module edges
 * adapter-fake may use: domain systems and model values, no application driver and no projector.
 */
class ShieldPowerIntegrationTest {

    private static final ModelVector UP = new ModelVector(0, 1, 0);

    private FakeShipWorld world;
    private ShipKey key;
    private ComponentRegistry registry;
    private PowerNetworkSystem power;
    private PowerAllocationSystem allocation;
    private ShieldSystem shields;
    private ShieldPowerSystem shieldPower;
    private IncrementalComponentDiscovery discovery;
    private long plan = 400L;

    @BeforeEach
    void setUp() {
        world = FakeShipWorld.withOnePlateShip();
        key = world.directory().activeShips().iterator().next().ship();
        ComponentTypeCatalog catalog = new ComponentTypeCatalog();
        PowerTypes.registerInto(catalog);
        catalog.register(ShieldEmitterTypes.emitterDescriptor());
        registry = new ComponentRegistry(catalog);
        PowerTopologyScheduler scheduler = new PowerTopologyScheduler(
                PowerTopologyBudgets.tierS(), SpanningForestEngine::new);
        power = new PowerNetworkSystem(registry, scheduler);
        allocation = new PowerAllocationSystem(registry, power);
        shields = new ShieldSystem(registry);
        shieldPower = new ShieldPowerSystem(
                registry, shields, allocation, power,
                new ShieldTuning(32, 8, 1500, 25, 100, 2, 1, 20, 40, 60, true,
                        100, 5, 10, 60, 120, 5, 8, 4, 2, 10, 6, 8),
                ShieldFrequencyTuning.defaults(),
                Optional.empty(), Optional.empty());
        registry.addListener(power);
        registry.addListener(allocation);
        world.lifecycle().addLifecycleListener(power);
        world.lifecycle().addLifecycleListener(allocation);
        world.lifecycle().addLifecycleListener(shields);
        world.lifecycle().addLifecycleListener(shieldPower);
        ComponentDiscoveryCatalog discoveryCatalog = new ComponentDiscoveryCatalog();
        PowerDiscoveryRules.registerInto(discoveryCatalog);
        discovery = new IncrementalComponentDiscovery(
                registry, discoveryCatalog, world.blocks(), world.lifecycle());
        world.suspend(key);
        world.reload(key);
        drainDiscovery();
    }

    @Test
    @DisplayName("a discovered power run recharges the quadrant, starves on a cut, and reroutes")
    void quadrantFollowsPhysicalTopology() {
        commit(
                new BlockMutation.SetBlock(cell(0), PowerTypes.GENERATOR_BLOCK),
                new BlockMutation.SetBlock(cell(1), PowerTypes.CONDUIT_BLOCK));
        drainDiscovery();
        drainTopology();
        ComponentRecord emitter = registry.register(
                key,
                ShieldEmitterTypes.EMITTER,
                new ComponentPlacement(cell(2), UP),
                new ComponentHealth(100, 100),
                ComponentOperatingState.OPERATIONAL,
                Optional.empty(),
                ComponentCause.EXPLICIT_MUTATION,
                world.tick()).orElseThrow();
        long revision = shields.snapshot(key).orElseThrow().revision();
        shields.setEmitters(key, revision, ShieldRegion.FORWARD, List.of(emitter.key()))
                .orElseThrow();

        ShieldQuadrantStatus charged = tickOnce().region(ShieldRegion.FORWARD).orElseThrow();
        assertEquals(8, charged.deliveredWatts(), "the discovered run must carry the demand");
        assertTrue(shields.snapshot(key).orElseThrow()
                .region(ShieldRegion.FORWARD).charge() > 1.0);

        // Mining the conduit cuts the only path; the quadrant starves through real topology.
        commit(new BlockMutation.RemoveBlock(cell(1)));
        drainDiscovery();
        drainTopology();
        ShieldQuadrantStatus starved = tickOnce().region(ShieldRegion.FORWARD).orElseThrow();
        assertEquals(0, starved.deliveredWatts());
        assertEquals(PowerShedReason.ISOLATED, starved.worstShed());

        // A rebuilt route over fresh conduits restores the recharge.
        commit(
                new BlockMutation.SetBlock(new BlockCell(0, 10, 0), PowerTypes.CONDUIT_BLOCK),
                new BlockMutation.SetBlock(new BlockCell(1, 10, 0), PowerTypes.CONDUIT_BLOCK),
                new BlockMutation.SetBlock(new BlockCell(2, 10, 0), PowerTypes.CONDUIT_BLOCK));
        drainDiscovery();
        drainTopology();
        ShieldQuadrantStatus rerouted = tickOnce().region(ShieldRegion.FORWARD).orElseThrow();
        assertEquals(8, rerouted.deliveredWatts(), "the rebuilt route must carry the demand");
    }

    @Test
    @DisplayName("a client-origin overcharge is refused and changes no authoritative state")
    void clientOriginIsRefused() {
        commit(new BlockMutation.SetBlock(cell(0), PowerTypes.GENERATOR_BLOCK));
        drainDiscovery();
        drainTopology();
        ComponentRecord emitter = registry.register(
                key,
                ShieldEmitterTypes.EMITTER,
                new ComponentPlacement(cell(1), UP),
                new ComponentHealth(100, 100),
                ComponentOperatingState.OPERATIONAL,
                Optional.empty(),
                ComponentCause.EXPLICIT_MUTATION,
                world.tick()).orElseThrow();
        long revision = shields.snapshot(key).orElseThrow().revision();
        shields.setEmitters(key, revision, ShieldRegion.FORWARD, List.of(emitter.key()))
                .orElseThrow();
        tickOnce();

        assertEquals(ShieldFaultCode.UNAUTHORIZED_ORIGIN, shieldPower.setOverchargeTarget(
                ShieldCommandOrigin.CLIENT, world.handleOf(key), ShieldRegion.FORWARD, 1500,
                Optional.empty()).fault().orElseThrow().code());
        assertEquals(1000, shields.snapshot(key).orElseThrow()
                .region(ShieldRegion.FORWARD).overchargeTargetPermille());
    }

    private ShieldPowerView tickOnce() {
        // The server tick always advances between simulated ticks, as production's does; the
        // step's same-tick guard would otherwise correctly treat a repeat as the same tick.
        world.advanceTick();
        shieldPower.declareDemand(world.handleOf(key), world.tick());
        power.pumpTopology();
        allocation.solve(world.handleOf(key), world.tick());
        ShieldPowerView view = shieldPower.step(world.handleOf(key), world.tick()).orElseThrow();
        shieldPower.commitQueued(world.handleOf(key), world.tick());
        return view;
    }

    private static BlockCell cell(int x) {
        return new BlockCell(x, 9, 0);
    }

    private void commit(BlockMutation... mutations) {
        world.blocks().commit(new BlockMutationPlan(
                world.handleOf(key), new PlanId(plan++), List.of(mutations)))
                .orElseThrow();
    }

    private void drainDiscovery() {
        int guard = 0;
        while (discovery.hasPendingDiscovery()) {
            discovery.processDiscovery(world.tick(), 64);
            if (++guard > 10_000) {
                throw new AssertionError("discovery did not converge");
            }
        }
    }

    private PowerPublishedView drainTopology() {
        for (int i = 0; i < 1_000; i++) {
            PowerPublishedView view = power.published(key).orElse(null);
            if (view != null && !view.dirty() && !power.dirty(key)) {
                return view;
            }
            power.pumpTopology();
        }
        throw new AssertionError("published view did not converge");
    }
}
