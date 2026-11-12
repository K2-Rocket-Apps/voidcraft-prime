package dev.voidcraft.client.bridge;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.voidcraft.client.bridge.EngineeringReactorReadout.HeatBalance;
import dev.voidcraft.model.power.ReactorAlarmCause;
import dev.voidcraft.model.power.ReactorMode;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.util.Set;
import java.util.TreeSet;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * What Engineering's console concludes from one reactor's words, with no game running. The headline
 * case is a healthy reactor delivering full power and cooling every unit of heat it makes: its stored
 * heat reads 0% and the console must still say it is working.
 */
class EngineeringReactorReadoutTest {

    /** A healthy light core at full output: 384 W drawn, 194 heat made and removed, 240 removable. */
    private static EngineeringReactorReadout healthyLight() {
        return new EngineeringReactorReadout(ReactorMode.RUNNING.ordinal(), 384, 384, 384, -1, 0, 1_000,
                194, 194, 240, 0, 500, 700, 0, ReactorAlarmCause.NONE.ordinal());
    }

    @Test
    @DisplayName("full power with zero stored heat reads as heat cooled as it is made, with spare cooling")
    void healthyReactorAtZeroStoredHeat() {
        EngineeringReactorReadout reading = healthyLight();
        assertTrue(reading.producingWithNoStoredHeat());
        assertEquals(HeatBalance.COOLED_AS_MADE, reading.heatBalance());
        assertEquals(46, reading.coolingMargin());
        assertFalse(reading.coolingDeficit());
        assertFalse(reading.offline());
        assertEquals(0, reading.spareWatts());
        assertEquals(ConsoleState.NORMAL, reading.heatState());
        assertEquals(ConsoleState.NORMAL, reading.balanceState());
        assertEquals(ConsoleState.NORMAL, reading.marginState());
        assertFalse(reading.hasAlarmCause());
    }

    @Test
    @DisplayName("actual output and the permitted ceiling are different figures")
    void drawIsNotTheCeiling() {
        EngineeringReactorReadout reading = new EngineeringReactorReadout(ReactorMode.RUNNING.ordinal(),
                100, 132, 384, -1, 0, 1_000, 52, 52, 240, 0, 500, 700, 0, ReactorAlarmCause.NONE.ordinal());
        assertEquals(100, reading.utilizedWatts());
        assertEquals(132, reading.ceilingWatts());
        assertEquals(32, reading.spareWatts());
        assertTrue(reading.declaredWatts() > reading.ceilingWatts());
    }

    @Test
    @DisplayName("a parked reactor with nothing stored makes no heat, and is offline rather than faulty")
    void parkedReactor() {
        EngineeringReactorReadout reading = new EngineeringReactorReadout(ReactorMode.SHUTDOWN.ordinal(),
                0, 0, 384, -1, 0, 1_000, 0, 0, 240, 0, 500, 700, 0, ReactorAlarmCause.NONE.ordinal());
        assertEquals(HeatBalance.NO_HEAT, reading.heatBalance());
        assertTrue(reading.offline());
        assertFalse(reading.producingWithNoStoredHeat());
        for (ReactorMode mode : new ReactorMode[] {ReactorMode.SCRAMMED, ReactorMode.RESTARTING}) {
            assertTrue(new EngineeringReactorReadout(mode.ordinal(), 0, 0, 384, -1, 0, 1_000, 0, 0, 240, 0, 500,
                    700, 0, ReactorAlarmCause.NONE.ordinal()).offline(), mode.toString());
        }
        assertFalse(healthyLight().offline());
    }

    @Test
    @DisplayName("heat made faster than cooling can remove it is a deficit, a warning, and stored heat rising")
    void coolingDeficit() {
        EngineeringReactorReadout reading = new EngineeringReactorReadout(ReactorMode.RUNNING.ordinal(),
                384, 384, 384, -1, 80, 900, 194, 120, 120, 500, 500, 700, 0,
                ReactorAlarmCause.COOLING_DEGRADED.ordinal());
        assertEquals(HeatBalance.STORING, reading.heatBalance());
        assertEquals(-74, reading.coolingMargin());
        assertTrue(reading.coolingDeficit());
        assertTrue(reading.coolingImpaired());
        assertEquals(ConsoleState.WARNING, reading.balanceState());
        assertEquals(ConsoleState.WARNING, reading.marginState());
        assertTrue(reading.hasAlarmCause());
    }

    @Test
    @DisplayName("an empty coolant loop is impaired cooling even before any damage")
    void emptyLoopIsImpaired() {
        EngineeringReactorReadout reading = new EngineeringReactorReadout(ReactorMode.RUNNING.ordinal(),
                384, 384, 384, -1, 0, 0, 194, 20, 20, 0, 500, 700, 0,
                ReactorAlarmCause.COOLANT_EXHAUSTED.ordinal());
        assertTrue(reading.coolingImpaired());
        assertEquals(ConsoleState.WARNING, reading.marginState());
    }

    @Test
    @DisplayName("stored heat is banded at this reactor's own alarm lines, which differ by class")
    void heatBandsFollowTheReactorsOwnThresholds() {
        // The same 600 per mille is nominal for one reactor and a warning for another.
        EngineeringReactorReadout lenient = withHeat(600, 700, 900);
        EngineeringReactorReadout strict = withHeat(600, 500, 800);
        assertEquals(ConsoleState.NORMAL, lenient.heatState());
        assertEquals(ConsoleState.WARNING, strict.heatState());
        assertEquals(ConsoleState.CRITICAL, withHeat(800, 500, 800).heatState());
        assertEquals(ConsoleState.NORMAL, withHeat(0, 500, 800).heatState());
    }

    @Test
    @DisplayName("missing thresholds fall back to the server's alarm level, never to a threshold of zero")
    void missingThresholdsFallBackToTheAlarm() {
        assertEquals(ConsoleState.NORMAL, withHeat(0, 0, 0).heatState(), "a cold reactor is not critical");
        EngineeringReactorReadout warning = new EngineeringReactorReadout(ReactorMode.RUNNING.ordinal(),
                0, 0, 0, -1, 400, 1_000, 0, 0, 0, 0, 0, 0, 1, ReactorAlarmCause.THERMAL_WARNING.ordinal());
        assertEquals(ConsoleState.WARNING, warning.heatState());
        assertEquals(ConsoleState.WARNING, warning.alarmState());
        assertEquals(ConsoleState.CRITICAL, alarm(2).alarmState());
        assertEquals(ConsoleState.CRITICAL, alarm(3).alarmState());
        assertEquals(ConsoleState.NORMAL, alarm(0).alarmState());
    }

    @Test
    @DisplayName("heat made equal to heat removed with heat held in store is steady, not cooled-as-made")
    void balanceCases() {
        assertEquals(HeatBalance.HOLDING, balance(100, 100, 300));
        assertEquals(HeatBalance.DRAINING, balance(0, 100, 300));
        assertEquals(HeatBalance.STORING, balance(100, 0, 0));
        assertEquals(HeatBalance.NO_HEAT, balance(0, 0, 0));
        assertEquals(HeatBalance.COOLED_AS_MADE, balance(100, 100, 0));
    }

    @Test
    @DisplayName("every string the Engineering readout can ask for resolves in en_us.json")
    void everyKeyResolves() throws IOException {
        JsonObject lang;
        try (InputStream stream = EngineeringReactorReadoutTest.class
                .getResourceAsStream("/assets/voidcraft/lang/en_us.json")) {
            assertNotNull(stream);
            try (Reader reader = new InputStreamReader(stream, StandardCharsets.UTF_8)) {
                lang = JsonParser.parseReader(reader).getAsJsonObject();
            }
        }
        Set<String> missing = new TreeSet<>();
        for (ReactorAlarmCause cause : ReactorAlarmCause.values()) {
            String key = "voidcraft.engineering.alarm.cause." + cause.name().toLowerCase(java.util.Locale.ROOT);
            if (!lang.has(key)) {
                missing.add(key);
            }
        }
        for (HeatBalance balance : HeatBalance.values()) {
            String key = "voidcraft.engineering.balance." + balance.name().toLowerCase(java.util.Locale.ROOT);
            if (!lang.has(key)) {
                missing.add(key);
            }
        }
        for (String key : new String[] {
            "voidcraft.engineering.ceiling", "voidcraft.engineering.declared", "voidcraft.engineering.heat_flow",
            "voidcraft.engineering.cooling_margin", "voidcraft.engineering.margin.spare",
            "voidcraft.engineering.margin.short", "voidcraft.engineering.alarm_with_cause",
            "voidcraft.engineering.tooltip.output", "voidcraft.engineering.tooltip.ceiling",
            "voidcraft.engineering.tooltip.declared", "voidcraft.engineering.tooltip.heat.stored",
            "voidcraft.engineering.tooltip.heat.thresholds", "voidcraft.engineering.tooltip.heat.flow",
            "voidcraft.engineering.tooltip.heat.zero", "voidcraft.engineering.tooltip.cooling.capacity",
            "voidcraft.engineering.tooltip.cooling.damage", "voidcraft.engineering.tooltip.cooling.deficit",
            "voidcraft.engineering.tooltip.coolant",
        }) {
            if (!lang.has(key)) {
                missing.add(key);
            }
        }
        assertTrue(missing.isEmpty(), "keys with no string: " + missing);
    }

    private static EngineeringReactorReadout withHeat(int heat, int warning, int critical) {
        return new EngineeringReactorReadout(ReactorMode.RUNNING.ordinal(), 0, 0, 0, -1, heat, 1_000, 0, 0, 0,
                0, warning, critical, 0, ReactorAlarmCause.NONE.ordinal());
    }

    private static EngineeringReactorReadout alarm(int level) {
        return new EngineeringReactorReadout(ReactorMode.RUNNING.ordinal(), 0, 0, 0, -1, 0, 1_000, 0, 0, 0, 0, 0,
                0, level, ReactorAlarmCause.NONE.ordinal());
    }

    private static HeatBalance balance(int in, int removed, int heatPermille) {
        return new EngineeringReactorReadout(ReactorMode.RUNNING.ordinal(), 0, 0, 0, -1, heatPermille, 1_000, in,
                removed, 240, 0, 500, 700, 0, ReactorAlarmCause.NONE.ordinal()).heatBalance();
    }
}
