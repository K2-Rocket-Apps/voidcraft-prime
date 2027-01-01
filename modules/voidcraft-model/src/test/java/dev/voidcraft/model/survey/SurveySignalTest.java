package dev.voidcraft.model.survey;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.sensor.ScanThresholds;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Plan 8.2: a space object's return follows the scan's range and arc falloff, with its apparent size standing in for
 * a hull's emission gain.
 */
class SurveySignalTest {

    private static final ScanThresholds T = ScanThresholds.DEFAULT;

    @Test
    @DisplayName("nothing returns from beyond the range or outside the arc")
    void envelope() {
        assertEquals(0, SurveySignal.signalPermille(1201, 1200, 0, 240, 50, T));
        assertEquals(0, SurveySignal.signalPermille(100, 1200, 121, 240, 50, T));
        assertTrue(SurveySignal.signalPermille(100, 1200, 119, 240, 50, T) > 0);
    }

    @Test
    @DisplayName("a return weakens with range and strengthens with size")
    void falloffAndSize() {
        int near = SurveySignal.signalPermille(300, 3200, 0, 70, 10, T);
        int far = SurveySignal.signalPermille(2800, 3200, 0, 70, 10, T);
        assertTrue(near > far, near + " > " + far);
        int big = SurveySignal.signalPermille(2800, 3200, 0, 70, 200, T);
        assertTrue(big > far, big + " > " + far);
        assertTrue(big <= 1000);
    }

    @Test
    @DisplayName("apparent size is capped and never negative")
    void apparentSize() {
        assertEquals(1000, SurveySignal.apparentSizePermille(500, 10));
        assertEquals(0, SurveySignal.apparentSizePermille(0, 10));
        assertEquals(200, SurveySignal.apparentSizePermille(10, 1000));
    }

    @Test
    @DisplayName("an omnidirectional instrument has no arc loss")
    void omni() {
        assertEquals(SurveySignal.signalPermille(100, 1000, 0, 360, 0, T),
                SurveySignal.signalPermille(100, 1000, 179, 360, 0, T));
    }
}
