package dev.voidcraft.bootstrap.survey;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.bootstrap.warp.WarpRuntime;
import dev.voidcraft.model.space.WorldPoint;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Plan 8.4 and 8.14: the operator's sensor switches, and the warp corridor every sensor is blind in. */
class SensorsConfigTest {

    @TempDir
    Path config;

    @Test
    @DisplayName("no file: every switch on, the plan's defaults")
    void defaults() {
        SensorsConfig loaded = SensorsConfig.load(config);
        assertTrue(loaded.spaceSensing());
        assertTrue(loaded.crossSystem());
        assertTrue(loaded.anomalyDetection());
        assertTrue(loaded.surveyFromAfar());
    }

    @Test
    @DisplayName("each switch is read by name")
    void switches() throws Exception {
        Files.writeString(config.resolve(SensorsConfig.FILE),
                "sensors.cross_system=false\nsensors.anomaly_detection=true\nsensors.survey_from_afar=false\n");
        SensorsConfig loaded = SensorsConfig.load(config);
        assertTrue(loaded.spaceSensing());
        assertFalse(loaded.crossSystem());
        assertTrue(loaded.anomalyDetection());
        assertFalse(loaded.surveyFromAfar());
    }

    @Test
    @DisplayName("a bad file leaves the feature off and says why")
    void badFileTurnsItOff() throws Exception {
        Files.writeString(config.resolve(SensorsConfig.FILE), "sensors.anomaly_detection=perhaps\n");
        SensorsConfig loaded = SensorsConfig.load(config);
        assertFalse(loaded.spaceSensing());
        assertFalse(loaded.anomalyDetection());
        assertTrue(loaded.origin().contains("sensors.anomaly_detection"), loaded.origin());
    }

    @Test
    @DisplayName("-Dvoidcraft.sensors.space=off turns the family off whatever the file says")
    void killSwitch() {
        System.setProperty("voidcraft.sensors.space", "off");
        try {
            assertFalse(SensorsConfig.load(config).spaceSensing());
        } finally {
            System.clearProperty("voidcraft.sensors.space");
        }
    }

    @Test
    @DisplayName("the corridor covers every warp slot and nothing a little way outside it")
    void corridor() {
        assertTrue(CorridorBlindness.contains(new WorldPoint(WarpRuntime.CORRIDOR_X, WarpRuntime.CORRIDOR_Y,
                WarpRuntime.CORRIDOR_Z)));
        double last = (WarpRuntime.SLOTS_PER_ROW - 1) * WarpRuntime.SLOT_SPACING;
        assertTrue(CorridorBlindness.contains(new WorldPoint(WarpRuntime.CORRIDOR_X + last, 900,
                WarpRuntime.CORRIDOR_Z + last)));
        assertFalse(CorridorBlindness.contains(new WorldPoint(WarpRuntime.CORRIDOR_X - 20_000, WarpRuntime.CORRIDOR_Y,
                WarpRuntime.CORRIDOR_Z)));
        assertFalse(CorridorBlindness.contains(new WorldPoint(0, 128, 0)));
    }
}
