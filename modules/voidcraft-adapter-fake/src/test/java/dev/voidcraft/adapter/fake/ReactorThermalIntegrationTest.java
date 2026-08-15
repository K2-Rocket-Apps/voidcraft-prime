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
import dev.voidcraft.domain.power.ReactorThermalSystem;
import dev.voidcraft.domain.power.SpanningForestEngine;
import dev.voidcraft.model.block.BlockMutation;
import dev.voidcraft.model.block.BlockMutationPlan;
import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.block.PlanId;
import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.power.PowerAllocationView;
import dev.voidcraft.model.power.PowerNodeId;
import dev.voidcraft.model.power.PowerPublishedView;
import dev.voidcraft.model.power.ReactorMode;
import dev.voidcraft.model.power.ReactorProfile;
import dev.voidcraft.model.power.ReactorStatus;
import dev.voidcraft.model.power.ReactorThermalView;
import dev.voidcraft.model.power.ReactorTuning;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Issue #17 end to end through the fake Ship API: a discovered generator block becomes a ramping
 * reactor, a scram starves the discovered consumer through the allocation, and a restart brings
 * the watts back. The suite composes only module edges adapter-fake may use: domain systems and
 * model values, no application driver and no projector.
 */
class ReactorThermalIntegrationTest {

    private FakeShipWorld world;
    private ShipKey key;
    private ComponentRegistry registry;
    private PowerNetworkSystem power;
    private PowerAllocationSystem allocation;
    private ReactorThermalSystem thermal;
    private IncrementalComponentDiscovery discovery;
    private long plan = 300L;

    @BeforeEach
    void setUp() {
        world = FakeShipWorld.withOnePlateShip();
        key = world.directory().activeShips().iterator().next().ship();
        ComponentTypeCatalog catalog = new ComponentTypeCatalog();
        PowerTypes.registerInto(catalog);
        registry = new ComponentRegistry(catalog);
        PowerTopologyScheduler scheduler = new PowerTopologyScheduler(
                PowerTopologyBudgets.tierS(), SpanningForestEngine::new);
        power = new PowerNetworkSystem(registry, scheduler);
        allocation = new PowerAllocationSystem(registry, power);
        thermal = new ReactorThermalSystem(
                registry, power, allocation, quickRestartTuning(), Optional.empty());
        allocation.governGeneration(thermal);
        registry.addListener(power);
        registry.addListener(allocation);
        registry.addListener(thermal);
        world.lifecycle().addLifecycleListener(power);
        world.lifecycle().addLifecycleListener(allocation);
        world.lifecycle().addLifecycleListener(thermal);
        ComponentDiscoveryCatalog discoveryCatalog = new ComponentDiscoveryCatalog();
        PowerDiscoveryRules.registerInto(discoveryCatalog);
        discovery = new IncrementalComponentDiscovery(
                registry, discoveryCatalog, world.blocks(), world.lifecycle());
        world.suspend(key);
        world.reload(key);
        drainDiscovery();
    }

    /** Default balance with a three-tick restart so recovery converges quickly. */
    private static ReactorTuning quickRestartTuning() {
        ReactorTuning defaults = ReactorTuning.defaults();
        ReactorProfile aux = defaults.auxiliary();
        ReactorProfile quick = new ReactorProfile(
                aux.rampUpWattsPerTick(), aux.rampDownWattsPerTick(),
                aux.heatPerHundredWatts(), aux.idleHeatPerTick(), aux.decayHeatPermille(),
                aux.decayHeatDeclinePerTick(), aux.coolingRemovalPerTick(),
                aux.passiveRemovalPerTick(), aux.coolantMax(), aux.coolantRegenPerTick(),
                aux.coolantBoilPerTickAboveWarning(), aux.flushHeatRemoval(),
                aux.flushCoolantCost(), aux.warningHeat(), aux.criticalHeat(),
                aux.damageHeat(), aux.autoScramEnabled(), 3, aux.autoHeadroomWatts(),
                aux.healthDamagePerDamagingTick());
        return new ReactorTuning(
                quick, defaults.warpCore(), defaults.warpCoreThresholdWatts(),
                defaults.conduitRatingWatts(), defaults.breakerRatingWatts(),
                defaults.stressDecayPerTick(), defaults.breakerTripStress(),
                defaults.cascadeTripBudgetPerTick(),
                defaults.unprotectedOverloadTicksToDamage(), defaults.overloadHealthDamage());
    }

    @Test
    @DisplayName("a discovered generator ramps, scrams dark, and restarts back to serving watts")
    void discoveredReactorScramsAndRecovers() {
        commit(
                set(cell(0), PowerTypes.GENERATOR_BLOCK),
                set(cell(1), PowerTypes.CONDUIT_BLOCK),
                set(cell(2), PowerTypes.CONSUMER_BLOCK));
        drainDiscovery();
        drainTopology();

        ReactorThermalView first = tickOnce();
        assertEquals(1, first.reactors().size());
        ReactorStatus status = first.reactors().values().iterator().next();
        assertEquals(ReactorMode.RUNNING, status.state().mode());
        assertEquals(PowerDiscoveryRules.DEFAULT_CONSUMER_DEMAND, status.utilizedWatts());
        assertEquals(PowerDiscoveryRules.DEFAULT_CONSUMER_DEMAND, lastFlowConsumption());

        ComponentKey reactorKey = new ComponentKey(
                status.node().value());
        assertEquals(ReactorMode.SCRAMMED,
                thermal.scram(world.handleOf(key), reactorKey).orElseThrow());
        tickOnce();
        assertEquals(0, allocation.last(key).orElseThrow()
                .flows().values().iterator().next().generation());
        assertEquals(0, lastFlowConsumption());

        assertEquals(ReactorMode.RESTARTING,
                thermal.restart(world.handleOf(key), reactorKey).orElseThrow());
        for (int i = 0; i < 8; i++) {
            tickOnce();
        }
        assertEquals(ReactorMode.RUNNING, thermal.last(key).orElseThrow()
                .reactor(PowerNodeId.ofComponent(reactorKey)).orElseThrow().state().mode());
        assertEquals(PowerDiscoveryRules.DEFAULT_CONSUMER_DEMAND, lastFlowConsumption());
        PowerAllocationView view = allocation.last(key).orElseThrow();
        assertTrue(view.conserves());
    }

    private ReactorThermalView tickOnce() {
        power.pumpTopology();
        allocation.solve(world.handleOf(key), world.tick());
        ReactorThermalView view = thermal.step(world.handleOf(key), world.tick()).orElseThrow();
        thermal.commitQueued(world.handleOf(key), world.tick());
        return view;
    }

    private int lastFlowConsumption() {
        return allocation.last(key).orElseThrow()
                .flows().values().iterator().next().consumption();
    }

    private static BlockCell cell(int x) {
        return new BlockCell(x, 9, 0);
    }

    private BlockMutation set(BlockCell cell, BlockTypeId block) {
        return new BlockMutation.SetBlock(cell, block);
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
