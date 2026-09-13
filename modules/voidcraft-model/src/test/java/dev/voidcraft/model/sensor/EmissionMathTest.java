package dev.voidcraft.model.sensor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Issue #35: how loudly a ship advertises itself is a consequence of what it is doing, not a
 * property somebody assigns it. Every term is a real, already-simulated activity.
 */
class EmissionMathTest {

    @Test
    @DisplayName("a cold, dark, drifting hull is as quiet as a hull can be")
    void aDarkHullIsSilent() {
        assertEquals(0, EmissionMath.emissionPermille(
                new EmissionProfile(false, 0, 0, 0), EmissionTuning.DEFAULT));
    }

    @Test
    @DisplayName("raising shields is a decision that can be heard")
    void raisedShieldsAreLoud() {
        assertTrue(EmissionMath.emissionPermille(
                new EmissionProfile(true, 0, 0, 0), EmissionTuning.DEFAULT) > 0);
    }

    @Test
    @DisplayName("every term adds, so a ship fighting is louder than a ship coasting")
    void termsAccumulate() {
        int coasting = EmissionMath.emissionPermille(
                new EmissionProfile(false, 200, 100, 0), EmissionTuning.DEFAULT);
        int fighting = EmissionMath.emissionPermille(
                new EmissionProfile(true, 1000, 1000, 1000), EmissionTuning.DEFAULT);
        assertTrue(fighting > coasting, fighting + " should beat " + coasting);
    }

    @Test
    @DisplayName("a ship cannot be louder than the loudest a ship can be")
    void emissionSaturates() {
        assertEquals(1000, EmissionMath.emissionPermille(
                new EmissionProfile(true, 1000, 1000, 1000), EmissionTuning.DEFAULT));
    }

    @Test
    @DisplayName("running the sensors is itself an emission, which is what passive mode buys")
    void activeSensorsGiveTheScannerAway() {
        int silent = EmissionMath.emissionPermille(
                new EmissionProfile(false, 300, 0, 0), EmissionTuning.DEFAULT);
        int illuminating = EmissionMath.emissionPermille(
                new EmissionProfile(false, 300, 0, 1000), EmissionTuning.DEFAULT);
        assertTrue(illuminating > silent, illuminating + " should beat " + silent);
    }

    @Test
    @DisplayName("a profile outside its own units is refused rather than clamped")
    void impossibleProfilesAreRefused() {
        assertThrows(IllegalArgumentException.class, () -> new EmissionProfile(false, 1001, 0, 0));
        assertThrows(IllegalArgumentException.class, () -> new EmissionProfile(false, 0, -1, 0));
        assertThrows(IllegalArgumentException.class, () -> new EmissionProfile(false, 0, 0, 1001));
    }

    @Test
    @DisplayName("weights are a server setting, not a constant in the arithmetic")
    void tuningDrivesTheAnswer() {
        EmissionTuning loudShields = new EmissionTuning(900, 100, 100, 100);
        assertEquals(900, EmissionMath.emissionPermille(
                new EmissionProfile(true, 0, 0, 0), loudShields));
    }
}
