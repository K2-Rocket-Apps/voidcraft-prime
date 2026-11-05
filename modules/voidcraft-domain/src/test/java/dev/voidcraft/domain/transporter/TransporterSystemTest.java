package dev.voidcraft.domain.transporter;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.component.ComponentRegistry;
import dev.voidcraft.domain.component.ComponentTypeCatalog;
import dev.voidcraft.model.component.ComponentCause;
import dev.voidcraft.model.component.ComponentGrade;
import dev.voidcraft.model.component.ComponentHealth;
import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.component.ComponentOperatingState;
import dev.voidcraft.model.component.ComponentPlacement;
import dev.voidcraft.model.component.ComponentRecord;
import dev.voidcraft.model.component.ComponentTypeId;
import dev.voidcraft.model.power.ThermalAlarmLevel;
import dev.voidcraft.model.ship.ShipEpoch;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.time.TickStamp;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalDouble;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** Demand, service and state of {@link TransporterSystem} (ADR-0152), against a real component registry. */
class TransporterSystemTest {

    private static final ShipKey SHIP = new ShipKey(3);
    private static final ShipHandle HANDLE = new ShipHandle(SHIP, new ShipEpoch(1));
    private static final TickStamp TICK = new TickStamp(1L);

    private final ComponentRegistry registry;
    private final Map<ComponentKey, Integer> reserved = new HashMap<>();
    private final Map<ComponentKey, Double> served = new HashMap<>();
    private final TransporterSystem system;

    TransporterSystemTest() {
        ComponentTypeCatalog catalog = new ComponentTypeCatalog();
        TransporterTypes.registerInto(catalog);
        registry = new ComponentRegistry(catalog);
        system = new TransporterSystem(registry, new TransporterSystem.PowerPort() {
            @Override
            public void reserve(ShipHandle ship, ComponentKey component, int watts) {
                reserved.merge(component, watts, Integer::sum);
            }

            @Override
            public OptionalDouble served(ShipKey ship, ComponentKey component) {
                Double watts = served.get(component);
                return watts == null ? OptionalDouble.empty() : OptionalDouble.of(watts);
            }
        });
    }

    private ComponentRecord add(ComponentTypeId type, ComponentGrade grade, int x, int y, int z) {
        return registry.registerGraded(SHIP, type, grade,
                new ComponentPlacement(new BlockCell(x, y, z), new ModelVector(-1, 0, 0)),
                grade.freshHealth(), ComponentOperatingState.OPERATIONAL, Optional.empty(),
                ComponentCause.EXPLICIT_MUTATION, TICK).orElseThrow();
    }

    @Test
    @DisplayName("a ship with no core reserves nothing and has no installations")
    void noCore() {
        add(TransporterTypes.PAD, ComponentGrade.STANDARD, 0, 0, 0);
        system.declareDemand(HANDLE);
        system.step(SHIP);
        assertTrue(reserved.isEmpty());
        assertTrue(system.installationsOf(SHIP).isEmpty());
    }

    @Test
    @DisplayName("a core and buffer reserve their idle watts in P3; served in P5, the installation is IDLE in P6")
    void servedIsIdle() {
        ComponentRecord core = add(TransporterTypes.CORE, ComponentGrade.LIGHT, 6, 2, 6);
        ComponentRecord buffer = add(TransporterTypes.PATTERN_BUFFER, ComponentGrade.STANDARD, 6, 2, 7);
        add(TransporterTypes.PAD, ComponentGrade.STANDARD, 4, 1, 6);
        system.declareDemand(HANDLE);
        assertEquals(20, reserved.get(core.key()));
        assertEquals(30, reserved.get(buffer.key()));
        served.put(core.key(), 20.0);
        system.step(SHIP);
        var view = system.installationsOf(SHIP).get(0);
        assertEquals(TransporterSystem.InstallationState.IDLE, view.state());
        assertEquals(20, view.coreDemand());
        assertEquals(ThermalAlarmLevel.NOMINAL, view.alarm());
        assertEquals(1, view.installation().pads().size());
    }

    @Test
    @DisplayName("a core served less than its idle watts is OFFLINE")
    void underServedIsOffline() {
        ComponentRecord core = add(TransporterTypes.CORE, ComponentGrade.CAPITAL, 0, 0, 0);
        system.declareDemand(HANDLE);
        served.put(core.key(), 40.0);
        system.step(SHIP);
        assertEquals(TransporterSystem.InstallationState.OFFLINE, system.installationsOf(SHIP).get(0).state());
    }

    @Test
    @DisplayName("an inoperative core asks for nothing and is OFFLINE; a placed part rebinds on the next declare")
    void inoperativeAndRebind() {
        ComponentRecord core = add(TransporterTypes.CORE, ComponentGrade.STANDARD, 0, 0, 0);
        system.declareDemand(HANDLE);
        assertEquals(0, system.installationsOf(SHIP).get(0).installation().pads().size());
        add(TransporterTypes.PAD, ComponentGrade.STANDARD, 1, 0, 0);
        system.declareDemand(HANDLE);
        assertEquals(1, system.installationsOf(SHIP).get(0).installation().pads().size());
        ComponentRecord live = registry.get(core.key()).orElseThrow();
        registry.update(core.key(), SHIP, live.revision(), live.health(), ComponentOperatingState.INOPERATIVE,
                live.extension(), ComponentCause.EXPLICIT_MUTATION, TICK).orElseThrow();
        reserved.clear();
        system.declareDemand(HANDLE);
        system.step(SHIP);
        assertTrue(!reserved.containsKey(core.key()));
        assertEquals(TransporterSystem.InstallationState.OFFLINE, system.installationsOf(SHIP).get(0).state());
    }

    @Test
    @DisplayName("bound parts glow only while IDLE; a DEGRADED part shows its fault; an unbound part is dark")
    void appearance() {
        ComponentRecord core = add(TransporterTypes.CORE, ComponentGrade.LIGHT, 6, 2, 6);
        ComponentRecord buffer = add(TransporterTypes.PATTERN_BUFFER, ComponentGrade.STANDARD, 6, 2, 7);
        ComponentRecord pad = add(TransporterTypes.PAD, ComponentGrade.STANDARD, 4, 1, 6);
        ComponentRecord far = add(TransporterTypes.PAD, ComponentGrade.STANDARD, 60, 1, 6);
        system.declareDemand(HANDLE);
        system.step(SHIP);
        var dark = system.appearanceOf(SHIP);
        assertEquals(TransporterSystem.PartCondition.OFFLINE, dark.get(core.placement().cell()), "unserved");
        assertEquals(TransporterSystem.PartCondition.OFFLINE, dark.get(pad.placement().cell()));

        served.put(core.key(), 20.0);
        system.declareDemand(HANDLE);
        system.step(SHIP);
        var lit = system.appearanceOf(SHIP);
        assertEquals(TransporterSystem.PartCondition.ACTIVE, lit.get(core.placement().cell()));
        assertEquals(TransporterSystem.PartCondition.ACTIVE, lit.get(pad.placement().cell()));
        assertEquals(TransporterSystem.PartCondition.OFFLINE, lit.get(buffer.placement().cell()),
                "a buffer the solve did not serve stays dark");
        assertEquals(TransporterSystem.PartCondition.OFFLINE, lit.get(far.placement().cell()), "no core reaches it");

        served.put(buffer.key(), 30.0);
        ComponentRecord live = registry.get(pad.key()).orElseThrow();
        registry.update(pad.key(), SHIP, live.revision(), new ComponentHealth(40, live.health().maximum()),
                ComponentOperatingState.DEGRADED, live.extension(), ComponentCause.EXPLICIT_MUTATION, TICK)
                .orElseThrow();
        system.declareDemand(HANDLE);
        system.step(SHIP);
        var mixed = system.appearanceOf(SHIP);
        assertEquals(TransporterSystem.PartCondition.ACTIVE, mixed.get(buffer.placement().cell()));
        assertEquals(TransporterSystem.PartCondition.DAMAGED, mixed.get(pad.placement().cell()));
        assertEquals(List.of(buffer.key()), system.installationsOf(SHIP).get(0).servedBuffers());
    }
}
