package dev.voidcraft.application.power;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.component.ComponentRegistry;
import dev.voidcraft.domain.power.PowerAllocationSystem;
import dev.voidcraft.domain.power.PowerLinkExtension;
import dev.voidcraft.domain.power.PowerNetworkSystem;
import dev.voidcraft.domain.power.PowerTickResult;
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
import dev.voidcraft.model.power.PowerAllocationView;
import dev.voidcraft.model.power.PowerNetworkAggregates;
import dev.voidcraft.model.power.PowerPublishedView;
import dev.voidcraft.model.power.ReactorThermalView;
import dev.voidcraft.model.power.ReactorTuning;
import dev.voidcraft.model.ship.LifecycleReason;
import dev.voidcraft.model.ship.ShipEpoch;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.ship.ShipLifecycleState;
import dev.voidcraft.model.ship.ShipLifecycleTransition;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.time.TickStamp;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** P4 publishes bounded topology work through the driver; an idle converged server pumps nothing. */
class PowerTickDriverTest {

    private static final ModelVector UP = new ModelVector(0, 1, 0);

    private ComponentRegistry registry;
    private PowerNetworkSystem system;
    private PowerAllocationSystem allocation;
    private ReactorThermalSystem thermal;
    private PowerTickDriver driver;
    private long tick = 1L;

    @BeforeEach
    void setUp() {
        registry = new ComponentRegistry(PowerTypes.catalog());
        PowerTopologyScheduler scheduler = new PowerTopologyScheduler(
                PowerTopologyBudgets.tierS(), SpanningForestEngine::new);
        system = new PowerNetworkSystem(registry, scheduler);
        allocation = new PowerAllocationSystem(registry, system);
        thermal = new ReactorThermalSystem(
                registry, system, allocation, ReactorTuning.defaults(), Optional.empty());
        allocation.governGeneration(thermal);
        registry.addListener(system);
        registry.addListener(allocation);
        registry.addListener(thermal);
        driver = new PowerTickDriver(system, allocation, thermal);
    }

    @Test
    @DisplayName("P4 pumps converge an admitted ship's view to one clean published network")
    void publishConvergesToOneNetwork() {
        ShipKey ship = admit(1);
        register(ship, PowerTypes.CONDUIT, new BlockCell(0, 0, 0));
        register(ship, PowerTypes.CONDUIT, new BlockCell(0, 0, 1));

        PowerPublishedView view = drain(ship);
        assertFalse(view.dirty());
        assertEquals(1, view.aggregates().size());
        PowerNetworkAggregates aggregates = view.aggregates().values().iterator().next();
        assertEquals(2, aggregates.nodeCount());
        assertEquals(2, aggregates.conduitCount());
    }

    @Test
    @DisplayName("the P5 read surface returns the published view for admitted ships only")
    void publishedReturnsTheView() {
        ShipKey ship = admit(2);
        register(ship, PowerTypes.CONDUIT, new BlockCell(0, 0, 0));
        PowerPublishedView view = drain(ship);
        assertEquals(Optional.of(view), driver.published(ship));
        assertTrue(driver.published(new ShipKey(99)).isEmpty(),
                "a ship never admitted has no view to read");
    }

    @Test
    @DisplayName("an idle pump after convergence examines nothing")
    void idlePumpExaminesNothing() {
        ShipKey ship = admit(3);
        register(ship, PowerTypes.CONDUIT, new BlockCell(0, 0, 0));
        register(ship, PowerTypes.CONDUIT, new BlockCell(1, 0, 0));
        drain(ship);

        PowerTickResult idle = driver.publishTopology();
        assertEquals(0, idle.examinedDirty());
        assertEquals(0, idle.syncVisits());
        assertEquals(0, idle.returnedObligations());
    }

    @Test
    @DisplayName("P5 allocates against the published view and a topology-only driver solves nothing")
    void solvePowerReadsPublishedView() {
        ShipKey ship = admit(4);
        register(ship, PowerTypes.GENERATOR, new BlockCell(0, 0, 0), 64);
        register(ship, PowerTypes.CONSUMER, new BlockCell(1, 0, 0), 8);
        drain(ship);

        PowerAllocationView view = driver.solvePower(handle(ship), stamp()).orElseThrow();
        assertTrue(view.conserves());
        assertEquals(64, view.flows().values().iterator().next().generation());
        assertEquals(8, view.flows().values().iterator().next().consumption());

        PowerTickDriver topologyOnly = new PowerTickDriver(system);
        assertTrue(topologyOnly.solvePower(handle(ship), stamp()).isEmpty());
    }

    @Test
    @DisplayName("P5 thermal steps after the solve and a reactor-less driver steps nothing")
    void solveThermalStepsAfterTheSolve() {
        ShipKey ship = admit(5);
        register(ship, PowerTypes.GENERATOR, new BlockCell(0, 0, 0), 64);
        register(ship, PowerTypes.CONSUMER, new BlockCell(1, 0, 0), 8);
        drain(ship);

        TickStamp stamp = stamp();
        driver.solvePower(handle(ship), stamp).orElseThrow();
        ReactorThermalView view = driver.solveThermal(handle(ship), stamp).orElseThrow();
        assertEquals(1, view.reactors().size());
        assertEquals(0, driver.commitThermal(handle(ship), stamp),
                "a healthy ship commits no trips or damage");

        PowerTickDriver withoutReactors = new PowerTickDriver(system, allocation);
        assertTrue(withoutReactors.solveThermal(handle(ship), stamp).isEmpty());
        assertEquals(0, withoutReactors.commitThermal(handle(ship), stamp));
    }

    private ShipKey admit(long key) {
        ShipKey ship = new ShipKey(key);
        ShipHandle untracked = new ShipHandle(ship, ShipEpoch.INITIAL);
        ShipHandle discovered = new ShipHandle(ship, untracked.epoch().next());
        ShipHandle active = new ShipHandle(ship, discovered.epoch().next());
        system.onLifecycleTransition(new ShipLifecycleTransition(
                untracked, discovered, ShipLifecycleState.UNTRACKED, ShipLifecycleState.DISCOVERED,
                LifecycleReason.APPEARED_IN_LOADED_SET, stamp()));
        system.onLifecycleTransition(new ShipLifecycleTransition(
                discovered, active, ShipLifecycleState.DISCOVERED, ShipLifecycleState.ACTIVE,
                LifecycleReason.INDEX_BUILD_PUBLISHED, stamp()));
        allocation.onLifecycleTransition(new ShipLifecycleTransition(
                untracked, discovered, ShipLifecycleState.UNTRACKED, ShipLifecycleState.DISCOVERED,
                LifecycleReason.APPEARED_IN_LOADED_SET, stamp()));
        allocation.onLifecycleTransition(new ShipLifecycleTransition(
                discovered, active, ShipLifecycleState.DISCOVERED, ShipLifecycleState.ACTIVE,
                LifecycleReason.INDEX_BUILD_PUBLISHED, stamp()));
        thermal.onLifecycleTransition(new ShipLifecycleTransition(
                untracked, discovered, ShipLifecycleState.UNTRACKED, ShipLifecycleState.DISCOVERED,
                LifecycleReason.APPEARED_IN_LOADED_SET, stamp()));
        thermal.onLifecycleTransition(new ShipLifecycleTransition(
                discovered, active, ShipLifecycleState.DISCOVERED, ShipLifecycleState.ACTIVE,
                LifecycleReason.INDEX_BUILD_PUBLISHED, stamp()));
        return ship;
    }

    private void register(ShipKey ship, ComponentTypeId type, BlockCell cell) {
        register(ship, type, cell, 0);
    }

    private void register(ShipKey ship, ComponentTypeId type, BlockCell cell, int declared) {
        registry.register(
                ship,
                type,
                new ComponentPlacement(cell, UP),
                new ComponentHealth(100, 100),
                ComponentOperatingState.OPERATIONAL,
                Optional.of(new PowerLinkExtension(type, declared, 16, true)),
                ComponentCause.FIXTURE,
                stamp()).orElseThrow();
    }

    private PowerPublishedView drain(ShipKey ship) {
        for (int i = 0; i < 1_000; i++) {
            PowerPublishedView view = driver.published(ship).orElse(null);
            if (view != null && !view.dirty()) {
                return view;
            }
            driver.publishTopology();
        }
        throw new AssertionError("published view did not converge for " + ship);
    }

    private TickStamp stamp() {
        return new TickStamp(tick++);
    }

    private ShipHandle handle(ShipKey ship) {
        return new ShipHandle(ship, system.scheduler().epoch(ship));
    }
}
