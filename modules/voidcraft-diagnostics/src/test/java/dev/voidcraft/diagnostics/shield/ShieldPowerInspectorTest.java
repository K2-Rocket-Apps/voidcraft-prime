package dev.voidcraft.diagnostics.shield;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.component.ComponentRegistry;
import dev.voidcraft.domain.component.ComponentTypeCatalog;
import dev.voidcraft.domain.power.PowerAllocationSystem;
import dev.voidcraft.domain.power.PowerNetworkSystem;
import dev.voidcraft.domain.power.PowerTopologyBudgets;
import dev.voidcraft.domain.power.PowerTopologyScheduler;
import dev.voidcraft.domain.power.PowerTypes;
import dev.voidcraft.domain.power.SpanningForestEngine;
import dev.voidcraft.domain.shield.ShieldEmitterTypes;
import dev.voidcraft.domain.shield.ShieldPowerSystem;
import dev.voidcraft.domain.shield.ShieldSystem;
import dev.voidcraft.model.component.ComponentCause;
import dev.voidcraft.model.component.ComponentHealth;
import dev.voidcraft.model.component.ComponentOperatingState;
import dev.voidcraft.model.component.ComponentPlacement;
import dev.voidcraft.model.shield.ShieldFrequencyTuning;
import dev.voidcraft.model.shield.ShieldRegion;
import dev.voidcraft.model.shield.ShieldTuning;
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
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class ShieldPowerInspectorTest {

    private long tick = 1L;

    @Test
    @DisplayName("the inspector explains each quadrant's power picture, bounded to six lines")
    void inspectorExplainsQuadrants() {
        ComponentTypeCatalog catalog = new ComponentTypeCatalog();
        PowerTypes.registerInto(catalog);
        catalog.register(ShieldEmitterTypes.emitterDescriptor());
        ComponentRegistry registry = new ComponentRegistry(catalog);
        PowerNetworkSystem topology = new PowerNetworkSystem(
                registry, new PowerTopologyScheduler(
                        PowerTopologyBudgets.tierS(), SpanningForestEngine::new));
        PowerAllocationSystem allocation = new PowerAllocationSystem(registry, topology);
        ShieldSystem shields = new ShieldSystem(registry);
        ShieldPowerSystem shieldPower = new ShieldPowerSystem(
                registry, shields, allocation, topology,
                new ShieldTuning(32, 8, 1500, 25, 100, 2, 1, 20, 40, 60, true,
                        100, 5, 10, 60, 120, 5, 8, 4, 2, 10, 6, 8),
                ShieldFrequencyTuning.defaults(),
                Optional.empty(), Optional.empty());
        registry.addListener(topology);
        registry.addListener(allocation);
        ShipKey ship = admit(topology, allocation, shields, shieldPower);
        var emitter = registry.register(
                ship, ShieldEmitterTypes.EMITTER,
                new ComponentPlacement(new BlockCell(1, 0, 0), new ModelVector(0, 1, 0)),
                new ComponentHealth(100, 100), ComponentOperatingState.OPERATIONAL,
                Optional.empty(), ComponentCause.FIXTURE, stamp()).orElseThrow();
        long revision = shields.snapshot(ship).orElseThrow().revision();
        shields.setEmitters(ship, revision, ShieldRegion.FORWARD, List.of(emitter.key()))
                .orElseThrow();
        ShieldPowerInspector inspector = new ShieldPowerInspector(shieldPower);
        assertTrue(inspector.inspect(ship).isEmpty(), "an unstepped ship has no picture");

        TickStamp now = stamp();
        ShipHandle handle = new ShipHandle(ship, topology.scheduler().epoch(ship));
        shieldPower.declareDemand(handle, now);
        topology.pumpTopology();
        allocation.solve(handle, now);
        shieldPower.step(handle, now);
        shieldPower.commitQueued(handle, now);

        ShieldPowerInspector.PowerInspection inspection = inspector.inspect(ship).orElseThrow();
        assertEquals(6, inspection.regionSummaries().size());
        String forward = inspection.regionSummaries().get(0);
        assertTrue(forward.startsWith("FORWARD:"), forward);
        assertTrue(forward.contains("emitters=1"), forward);
        assertTrue(forward.contains("shed=ISOLATED"), forward);
    }

    private ShipKey admit(
            PowerNetworkSystem topology,
            PowerAllocationSystem allocation,
            ShieldSystem shields,
            ShieldPowerSystem shieldPower) {
        ShipKey key = new ShipKey(1L);
        ShipHandle untracked = new ShipHandle(key, ShipEpoch.INITIAL);
        ShipHandle discovered = new ShipHandle(key, untracked.epoch().next());
        ShipHandle active = new ShipHandle(key, discovered.epoch().next());
        ShipLifecycleTransition appear = new ShipLifecycleTransition(
                untracked, discovered, ShipLifecycleState.UNTRACKED, ShipLifecycleState.DISCOVERED,
                LifecycleReason.APPEARED_IN_LOADED_SET, stamp());
        ShipLifecycleTransition activate = new ShipLifecycleTransition(
                discovered, active, ShipLifecycleState.DISCOVERED, ShipLifecycleState.ACTIVE,
                LifecycleReason.INDEX_BUILD_PUBLISHED, stamp());
        topology.onLifecycleTransition(appear);
        topology.onLifecycleTransition(activate);
        allocation.onLifecycleTransition(appear);
        allocation.onLifecycleTransition(activate);
        shields.onLifecycleTransition(appear);
        shields.onLifecycleTransition(activate);
        shieldPower.onLifecycleTransition(appear);
        shieldPower.onLifecycleTransition(activate);
        return key;
    }

    private TickStamp stamp() {
        return new TickStamp(tick++);
    }
}
