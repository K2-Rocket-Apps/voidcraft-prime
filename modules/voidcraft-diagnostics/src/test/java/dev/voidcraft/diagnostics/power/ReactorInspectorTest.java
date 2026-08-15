package dev.voidcraft.diagnostics.power;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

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
import dev.voidcraft.model.ship.LifecycleReason;
import dev.voidcraft.model.ship.ShipEpoch;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.ship.ShipLifecycleState;
import dev.voidcraft.model.ship.ShipLifecycleTransition;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.time.TickStamp;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Issue #17: the inspector explains reactor mode, output, heat flows, coolant, alarms, and
 * network load against rating from retained state, bounded by the line limit.
 */
class ReactorInspectorTest {

    private static final ModelVector UP = new ModelVector(0, 1, 0);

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
    @DisplayName("inspection names mode, watts, heat flows, coolant, alarm, and network load")
    void inspectionExplainsReactorAndNetworkState() {
        ShipKey ship = admit(1);
        register(ship, PowerTypes.GENERATOR, new BlockCell(0, 0, 0), 64, 16);
        register(ship, PowerTypes.CONDUIT, new BlockCell(1, 0, 0), 0, 16);
        register(ship, PowerTypes.CONSUMER, new BlockCell(2, 0, 0), 8, 16);
        drain(ship);
        TickStamp stamp = stamp();
        allocation.solve(handle(ship), stamp);
        thermal.step(handle(ship), stamp);

        ReactorInspector inspector = new ReactorInspector(thermal);
        List<String> lines = inspector.inspect(ship);
        assertEquals(3, lines.size(), "summary, one reactor, one network: " + lines);
        assertTrue(lines.get(0).contains("reactors=1"));
        assertTrue(lines.get(1).contains("mode=RUNNING"));
        assertTrue(lines.get(1).contains("utilized=8W"));
        assertTrue(lines.get(1).contains("alarm=NOMINAL"));
        assertTrue(lines.get(2).contains("load=8W"));
        assertTrue(lines.get(2).contains("rating=32W"));
        assertTrue(lines.get(2).contains("ok"));
    }

    @Test
    @DisplayName("a never-stepped ship yields no lines and the line limit bounds output")
    void neverSteppedShipIsEmptyAndLimitHolds() {
        assertTrue(new ReactorInspector(thermal).inspect(new ShipKey(9L)).isEmpty());

        ShipKey ship = admit(2);
        register(ship, PowerTypes.GENERATOR, new BlockCell(0, 0, 0), 64, 16);
        register(ship, PowerTypes.CONSUMER, new BlockCell(1, 0, 0), 8, 16);
        drain(ship);
        TickStamp stamp = stamp();
        allocation.solve(handle(ship), stamp);
        thermal.step(handle(ship), stamp);
        assertEquals(1, new ReactorInspector(thermal, 1).inspect(ship).size());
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
