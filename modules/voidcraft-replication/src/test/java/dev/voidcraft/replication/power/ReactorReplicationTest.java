package dev.voidcraft.replication.power;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.contract.component.ObserverRelation;
import dev.voidcraft.contract.power.ReactorShipProjection;
import dev.voidcraft.domain.component.ComponentRegistry;
import dev.voidcraft.domain.power.PowerAllocationSystem;
import dev.voidcraft.domain.power.PowerLinkExtension;
import dev.voidcraft.domain.power.PowerNetworkSystem;
import dev.voidcraft.domain.power.PowerTopologyBudgets;
import dev.voidcraft.domain.power.PowerTopologyScheduler;
import dev.voidcraft.domain.power.PowerTypes;
import dev.voidcraft.domain.power.ReactorThermalSystem;
import dev.voidcraft.domain.power.SpanningForestEngine;
import dev.voidcraft.model.component.ComponentCause;
import dev.voidcraft.model.component.ComponentHealth;
import dev.voidcraft.model.component.ComponentOperatingState;
import dev.voidcraft.model.component.ComponentPlacement;
import dev.voidcraft.model.component.ComponentTypeId;
import dev.voidcraft.model.power.PowerPublishedView;
import dev.voidcraft.model.power.ReactorTuning;
import dev.voidcraft.model.power.ThermalAlarmLevel;
import dev.voidcraft.model.ship.LifecycleReason;
import dev.voidcraft.model.ship.ShipEpoch;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.ship.ShipLifecycleState;
import dev.voidcraft.model.ship.ShipLifecycleTransition;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.time.TickStamp;
import java.lang.reflect.RecordComponent;
import java.util.Optional;
import java.util.stream.Stream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Issue #17: owners and allies receive ship-level reactor aggregates; an unauthorized observer
 * receives an omitted projection, and no projection field ever names a node, cell, or route.
 */
class ReactorReplicationTest {

    private static final ModelVector UP = new ModelVector(0, 1, 0);

    private final ReactorProjector projector = new ReactorProjector();
    private ComponentRegistry registry;
    private PowerNetworkSystem system;
    private PowerAllocationSystem allocation;
    private ReactorThermalSystem thermal;
    private long tick = 1L;

    @BeforeEach
    void setUp() {
        registry = new ComponentRegistry(PowerTypes.catalog());
        system = new PowerNetworkSystem(registry, new PowerTopologyScheduler(
                PowerTopologyBudgets.tierS(), SpanningForestEngine::new));
        allocation = new PowerAllocationSystem(registry, system);
        thermal = new ReactorThermalSystem(
                registry, system, allocation, ReactorTuning.defaults(), Optional.empty());
        allocation.governGeneration(thermal);
        registry.addListener(system);
        registry.addListener(allocation);
        registry.addListener(thermal);
    }

    @Test
    @DisplayName("an unauthorized observer gets an omitted projection with no fields at all")
    void unauthorizedObserverIsOmitted() {
        ShipKey ship = admitWithReactor(1);
        assertEquals(ReactorShipProjection.omitted(),
                projector.project(thermal, ship, ObserverRelation.UNAUTHORIZED));
    }

    @Test
    @DisplayName("an owner receives ship aggregates: counts, watts, worst alarm, extremes")
    void ownerReceivesAggregates() {
        ShipKey ship = admitWithReactor(2);
        ReactorShipProjection owner =
                projector.project(thermal, ship, ObserverRelation.OWNER);
        assertTrue(owner.available());
        assertEquals(1, owner.reactorCount());
        assertEquals(48, owner.outputWatts(),
                "one auto-following tick ramps the 64W ceiling down by 16");
        assertEquals(64, owner.declaredWatts());
        assertEquals(ThermalAlarmLevel.NOMINAL.ordinal(), owner.worstAlarmOrdinal());
        assertEquals(1_000, owner.lowestCoolantPermille());
        assertEquals(0, owner.overloadedNetworkCount());
    }

    @Test
    @DisplayName("no projection field names a node, cell, member, or route")
    void projectionCarriesNoRouteData() {
        for (RecordComponent component : ReactorShipProjection.class.getRecordComponents()) {
            String name = component.getName().toLowerCase(java.util.Locale.ROOT);
            assertFalse(
                    Stream.of("node", "cell", "member", "route", "edge", "position")
                            .anyMatch(name::contains),
                    "projection field " + name + " leaks structure");
            assertTrue(component.getType().isPrimitive(),
                    "projection field " + name + " must be a primitive aggregate");
        }
    }

    @Test
    @DisplayName("a never-stepped ship projects as omitted rather than inventing zeros")
    void neverSteppedShipIsOmitted() {
        ShipKey ship = new ShipKey(99L);
        assertEquals(ReactorShipProjection.omitted(),
                projector.project(thermal, ship, ObserverRelation.OWNER));
    }

    private ShipKey admitWithReactor(long key) {
        ShipKey ship = admit(key);
        register(ship, PowerTypes.GENERATOR, new BlockCell(0, 0, 0), 64, 16);
        register(ship, PowerTypes.CONSUMER, new BlockCell(1, 0, 0), 8, 16);
        drain(ship);
        TickStamp stamp = stamp();
        allocation.solve(handle(ship), stamp);
        thermal.step(handle(ship), stamp);
        return ship;
    }

    private ShipKey admit(long key) {
        ShipKey ship = new ShipKey(key);
        ShipHandle untracked = new ShipHandle(ship, ShipEpoch.INITIAL);
        ShipHandle discovered = new ShipHandle(ship, untracked.epoch().next());
        ShipHandle active = new ShipHandle(ship, discovered.epoch().next());
        ShipLifecycleTransition appear = new ShipLifecycleTransition(
                untracked, discovered, ShipLifecycleState.UNTRACKED, ShipLifecycleState.DISCOVERED,
                LifecycleReason.APPEARED_IN_LOADED_SET, stamp());
        ShipLifecycleTransition activate = new ShipLifecycleTransition(
                discovered, active, ShipLifecycleState.DISCOVERED, ShipLifecycleState.ACTIVE,
                LifecycleReason.INDEX_BUILD_PUBLISHED, stamp());
        system.onLifecycleTransition(appear);
        system.onLifecycleTransition(activate);
        allocation.onLifecycleTransition(appear);
        allocation.onLifecycleTransition(activate);
        thermal.onLifecycleTransition(appear);
        thermal.onLifecycleTransition(activate);
        return ship;
    }

    private void register(
            ShipKey ship, ComponentTypeId type, BlockCell cell, int declared, int link) {
        registry.register(
                ship, type, new ComponentPlacement(cell, UP),
                new ComponentHealth(100, 100), ComponentOperatingState.OPERATIONAL,
                Optional.of(new PowerLinkExtension(type, declared, link, true)),
                ComponentCause.FIXTURE, stamp()).orElseThrow();
    }

    private void drain(ShipKey ship) {
        for (int i = 0; i < 1_000; i++) {
            PowerPublishedView view = system.published(ship).orElse(null);
            if (view != null && !view.dirty() && !system.dirty(ship)) {
                return;
            }
            system.pumpTopology();
        }
        throw new AssertionError("published view did not converge for " + ship);
    }

    private ShipHandle handle(ShipKey ship) {
        return new ShipHandle(ship, system.scheduler().epoch(ship));
    }

    private TickStamp stamp() {
        return new TickStamp(tick++);
    }
}
