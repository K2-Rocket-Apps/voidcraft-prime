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
import dev.voidcraft.domain.propulsion.ThrusterExtension;
import dev.voidcraft.domain.propulsion.ThrusterTypes;
import dev.voidcraft.model.block.BlockMutation;
import dev.voidcraft.model.block.BlockMutationPlan;
import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.block.PlanId;
import dev.voidcraft.model.component.ComponentCause;
import dev.voidcraft.model.component.ComponentHealth;
import dev.voidcraft.model.component.ComponentOperatingState;
import dev.voidcraft.model.component.ComponentPlacement;
import dev.voidcraft.model.component.ComponentRecord;
import dev.voidcraft.model.power.PowerAllocationView;
import dev.voidcraft.model.power.PowerPublishedView;
import dev.voidcraft.model.power.PowerShedReason;
import dev.voidcraft.model.propulsion.ActuatorControlState;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.ModelVector;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Issue #16 end to end through the fake Ship API: a generator feeds a face-adjacent thruster and
 * a gapped thruster stays starved. The suite composes only module edges adapter-fake may use:
 * domain systems and model values, no application driver and no projector.
 */
class PowerAllocationIntegrationTest {

    private static final ModelVector PLUS_Z = new ModelVector(0, 0, 1);

    private FakeShipWorld world;
    private ShipKey key;
    private ComponentRegistry registry;
    private PowerNetworkSystem power;
    private PowerAllocationSystem allocation;
    private IncrementalComponentDiscovery discovery;
    private long plan = 200L;

    @BeforeEach
    void setUp() {
        world = FakeShipWorld.withOnePlateShip();
        key = world.directory().activeShips().iterator().next().ship();
        ComponentTypeCatalog catalog = new ComponentTypeCatalog();
        PowerTypes.registerInto(catalog);
        ThrusterTypes.registerInto(catalog);
        dev.voidcraft.domain.weapon.WeaponTypes.registerInto(catalog);
        registry = new ComponentRegistry(catalog);
        PowerTopologyScheduler scheduler = new PowerTopologyScheduler(
                PowerTopologyBudgets.tierS(), SpanningForestEngine::new);
        power = new PowerNetworkSystem(registry, scheduler);
        allocation = new PowerAllocationSystem(registry, power);
        registry.addListener(power);
        registry.addListener(allocation);
        world.lifecycle().addLifecycleListener(power);
        world.lifecycle().addLifecycleListener(allocation);
        ComponentDiscoveryCatalog discoveryCatalog = new ComponentDiscoveryCatalog();
        PowerDiscoveryRules.registerInto(discoveryCatalog);
        dev.voidcraft.domain.weapon.WeaponDiscoveryRules.registerInto(discoveryCatalog);
        discovery = new IncrementalComponentDiscovery(
                registry, discoveryCatalog, world.blocks(), world.lifecycle());
        world.suspend(key);
        world.reload(key);
        drainDiscovery();
    }

    @Test
    void fullyChargedIdleMountHasReadinessWithoutInventingAnAllocatedLoad() throws Exception {
        commit(set(cell(0), PowerTypes.GENERATOR_BLOCK), set(cell(1), PowerTypes.CONDUIT_BLOCK),
                BlockMutation.SetBlock.oriented(cell(2), dev.voidcraft.domain.weapon.WeaponTypes.BEAM_MOUNT_BLOCK,
                        dev.voidcraft.model.space.BlockFacing.NORTH));
        drainDiscovery();
        ComponentRecord weapon = registry.recordsOf(key).stream()
                .filter(record -> record.placement().cell().equals(cell(2))).findFirst().orElseThrow();
        var extension = (dev.voidcraft.model.weapon.WeaponExtension) weapon.extension().orElseThrow();
        weapon = registry.update(weapon.key(), key, weapon.revision(), weapon.health(), weapon.operatingState(),
                Optional.of(extension.withState(new dev.voidcraft.model.weapon.WeaponState(10000, 0, 0,
                        dev.voidcraft.model.power.ThermalAlarmLevel.NOMINAL))),
                ComponentCause.EXPLICIT_MUTATION, world.tick()).orElseThrow();
        PowerPublishedView published = drainTopology();
        PowerAllocationView view = allocation.solve(world.handleOf(key), world.tick()).orElseThrow();
        assertTrue(view.attached().isEmpty(), "an idle mount must author no transient power demand");
        var readiness = PowerAllocationSystem.class.getMethod("idleAvailable", ComponentRecord.class,
                PowerPublishedView.class, PowerAllocationView.class);
        assertEquals(true, readiness.invoke(allocation, weapon, published, view));
        assertEquals(dev.voidcraft.model.presentation.MachineryCondition.ACTIVE,
                dev.voidcraft.domain.component.MachineryAvailability.condition(weapon, registry,
                        published, view, null, null, (boolean) readiness.invoke(allocation, weapon, published, view)),
                "a healthy charged mount stays visibly ready after transient charging demand ends");
        assertEquals(false, readiness.invoke(allocation, weapon, null, view));
        assertEquals(false, readiness.invoke(allocation, weapon, published, null));
        PowerPublishedView dirty = new PowerPublishedView(key, published.topologyVersion(), true, true,
                published.networkOf(), published.members(), published.aggregates(), published.isolated(),
                published.contributions(), published.delivery());
        assertEquals(false, readiness.invoke(allocation, weapon, dirty, view));
        allocation.reserveTransient(world.handleOf(key), weapon.key(), 1000000).orElseThrow();
        PowerAllocationView shedding = allocation.solve(world.handleOf(key), world.tick()).orElseThrow();
        assertTrue(shedding.attached().containsKey(weapon.key()));
        assertEquals(false, readiness.invoke(allocation, weapon, published, shedding),
                "the idle fallback must never override an explicit allocated or shed load");

        commit(new BlockMutation.RemoveBlock(cell(0)));
        drainDiscovery();
        PowerPublishedView changed = drainTopology();
        assertEquals(false, readiness.invoke(allocation, weapon, changed, shedding), "old allocation is stale");
        PowerAllocationView sourceLost = allocation.solve(world.handleOf(key), world.tick()).orElseThrow();
        assertEquals(false, readiness.invoke(allocation, weapon, changed, sourceLost),
                "a charged capacitor is not evidence of a usable ship power source");
    }

    @Test
    @DisplayName("an adjacent thruster is powered and a gapped thruster is isolated")
    void adjacentThrusterIsPoweredAndGappedThrusterIsStarved() {
        commit(
                set(cell(0), PowerTypes.GENERATOR_BLOCK),
                set(cell(1), PowerTypes.CONDUIT_BLOCK),
                set(cell(2), PowerTypes.CONSUMER_BLOCK));
        drainDiscovery();
        ComponentRecord powered = addThruster(cell(3), 1.0);
        ComponentRecord starved = addThruster(new BlockCell(10, 9, 0), 1.0);
        PowerPublishedView published = drainTopology();
        assertEquals(1, published.aggregates().size());

        PowerAllocationView view = allocation.solve(world.handleOf(key), world.tick()).orElseThrow();
        assertTrue(view.conserves());
        assertEquals(
                PowerDiscoveryRules.DEFAULT_GENERATION_CAPACITY,
                view.flows().values().iterator().next().generation());
        assertEquals(
                PowerDiscoveryRules.DEFAULT_CONSUMER_DEMAND
                        + PowerAllocationSystem.DEFAULT_ACTUATOR_DEMAND_WATTS,
                view.flows().values().iterator().next().consumption());
        assertEquals(
                PowerAllocationSystem.DEFAULT_ACTUATOR_DEMAND_WATTS, view.isolatedDemand());
        assertEquals(1.0, view.attachedFraction(powered.key()).orElseThrow());
        assertEquals(0.0, view.attachedFraction(starved.key()).orElseThrow());
        assertEquals(PowerShedReason.ISOLATED, view.attached().get(starved.key()).reason());

        ThrusterExtension live = (ThrusterExtension)
                registry.get(powered.key(), key).orElseThrow().extension().orElseThrow();
        ThrusterExtension dead = (ThrusterExtension)
                registry.get(starved.key(), key).orElseThrow().extension().orElseThrow();
        assertEquals(1.0, live.powerFraction());
        assertEquals(0.0, dead.powerFraction());
    }

    private ComponentRecord addThruster(BlockCell cell, double powerFraction) {
        return registry.register(
                key,
                ThrusterTypes.MANEUVERING_THRUSTER,
                new ComponentPlacement(cell, PLUS_Z),
                new ComponentHealth(100, 100),
                ComponentOperatingState.OPERATIONAL,
                Optional.of(new ThrusterExtension(
                        ThrusterTypes.MANEUVERING_THRUSTER,
                        100.0,
                        ActuatorControlState.ENABLED,
                        powerFraction,
                        0.0,
                        Optional.empty())),
                ComponentCause.FIXTURE,
                world.tick()).orElseThrow();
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
