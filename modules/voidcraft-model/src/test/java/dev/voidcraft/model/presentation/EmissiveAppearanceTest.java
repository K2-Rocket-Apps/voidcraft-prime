package dev.voidcraft.model.presentation;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.bridge.AlertLevel;
import dev.voidcraft.model.power.ThermalAlarmLevel;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Issue #139: emissive appearance is a function of committed heat, load, and alert severity.
 * A client does not get a parameter with which to choose the glow.
 */
class EmissiveAppearanceTest {

    @Test
    @DisplayName("a cold reactor is dark and each committed alarm step is brighter")
    void reactorLightFollowsCommittedHeat() {
        assertEquals(0, EmissiveAppearance.reactorBand(ThermalAlarmLevel.NOMINAL, 0));
        assertEquals(1, EmissiveAppearance.reactorBand(ThermalAlarmLevel.NOMINAL, 40));
        assertEquals(2, EmissiveAppearance.reactorBand(ThermalAlarmLevel.WARNING, 0));
        assertEquals(2, EmissiveAppearance.reactorBand(ThermalAlarmLevel.WARNING, 200));
        assertEquals(3, EmissiveAppearance.reactorBand(ThermalAlarmLevel.CRITICAL, 0));
        assertEquals(3, EmissiveAppearance.reactorBand(ThermalAlarmLevel.CRITICAL, 800));
        assertEquals(3, EmissiveAppearance.reactorBand(ThermalAlarmLevel.DAMAGING, 1200));
        assertTrue(EmissiveAppearance.lightForBand(3) > EmissiveAppearance.lightForBand(1));
        assertEquals(0, EmissiveAppearance.lightForBand(0));
        assertEquals(15, EmissiveAppearance.lightForBand(3));
    }

    @Test
    @DisplayName("conduit light follows committed watts against the link rating")
    void conduitLightFollowsCommittedLoad() {
        assertEquals(0, EmissiveAppearance.conduitBand(0, 1000));
        assertEquals(0, EmissiveAppearance.conduitBand(40, 0));
        assertEquals(1, EmissiveAppearance.conduitBand(100, 1000));
        assertEquals(1, EmissiveAppearance.conduitBand(249, 1000));
        assertEquals(2, EmissiveAppearance.conduitBand(250, 1000));
        assertEquals(2, EmissiveAppearance.conduitBand(749, 1000));
        assertEquals(3, EmissiveAppearance.conduitBand(750, 1000));
        assertEquals(3, EmissiveAppearance.conduitBand(900, 1000));
        assertEquals(3, EmissiveAppearance.conduitBand(1000, 1000));
    }

    @Test
    @DisplayName("alert light is the console's existing committed severity ramp")
    void alertLightFollowsCommittedSeverity() {
        assertEquals(0, EmissiveAppearance.alertLight(AlertLevel.NOMINAL));
        assertEquals(5, EmissiveAppearance.alertLight(AlertLevel.CAUTION));
        assertEquals(10, EmissiveAppearance.alertLight(AlertLevel.WARNING));
        assertEquals(15, EmissiveAppearance.alertLight(AlertLevel.CRITICAL));
        assertEquals(15, EmissiveAppearance.alertLight(3));
        assertEquals(0, EmissiveAppearance.alertLight(-4));
    }

    @Test
    @DisplayName("the same committed input always yields the same light")
    void appearanceIsDeterminedByCommittedInput() {
        assertEquals(
                EmissiveAppearance.reactorBand(ThermalAlarmLevel.WARNING, 200),
                EmissiveAppearance.reactorBand(ThermalAlarmLevel.WARNING, 200));
        assertEquals(EmissiveAppearance.conduitBand(500, 1000), EmissiveAppearance.conduitBand(500, 1000));
    }

    @Test
    @DisplayName("no public appearance method accepts a client-chosen override")
    void clientCannotDriveAppearance() {
        for (Method method : EmissiveAppearance.class.getDeclaredMethods()) {
            if (!Modifier.isPublic(method.getModifiers()) || method.isSynthetic()) {
                continue;
            }
            for (Class<?> parameter : method.getParameterTypes()) {
                String name = parameter.getName();
                assertFalse(name.contains("client") || name.contains("Client"), method.toString());
                assertFalse(parameter == Boolean.class || parameter == boolean.class, method.toString());
            }
        }
    }
}
