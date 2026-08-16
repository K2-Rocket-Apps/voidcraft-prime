package dev.voidcraft.client.bridge;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.shield.ShieldImpactSeverity;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class ShieldImpactPresentationTest {

    @Test
    @DisplayName("severity NONE never produces a visible or audible effect")
    void noneSeverityIsSilent() {
        AccessibilityConfig defaults = AccessibilityConfig.defaults();
        assertEquals(0.0, ShieldImpactPresentation.shakeMagnitude(ShieldImpactSeverity.NONE, defaults));
        assertEquals(0.0, ShieldImpactPresentation.flashIntensity(ShieldImpactSeverity.NONE, defaults));
        assertEquals(0.0, ShieldImpactPresentation.audioVolume(ShieldImpactSeverity.NONE, defaults));
        assertEquals(0.0, ShieldImpactPresentation.rippleRadius(ShieldImpactSeverity.NONE));
    }

    @Test
    @DisplayName("intensity increases monotonically from WEAK through COLLAPSE")
    void intensityIncreasesWithSeverity() {
        AccessibilityConfig defaults = AccessibilityConfig.defaults();
        double weak = ShieldImpactPresentation.shakeMagnitude(ShieldImpactSeverity.WEAK, defaults);
        double heavy = ShieldImpactPresentation.shakeMagnitude(ShieldImpactSeverity.HEAVY, defaults);
        double overload = ShieldImpactPresentation.shakeMagnitude(ShieldImpactSeverity.OVERLOAD, defaults);
        double collapse = ShieldImpactPresentation.shakeMagnitude(ShieldImpactSeverity.COLLAPSE, defaults);
        assertTrue(weak < heavy);
        assertTrue(heavy < overload);
        assertTrue(overload < collapse);
        assertEquals(1.0, collapse);
    }

    @Test
    @DisplayName("motion or shake reduction silences shake but not flash or audio")
    void shakeReductionOnlyAffectsShake() {
        AccessibilityConfig shakeReduced = new AccessibilityConfig(
                false, false, true, 1.0, false, true);
        assertEquals(0.0,
                ShieldImpactPresentation.shakeMagnitude(ShieldImpactSeverity.COLLAPSE, shakeReduced));
        assertTrue(
                ShieldImpactPresentation.flashIntensity(ShieldImpactSeverity.COLLAPSE, shakeReduced) > 0.0);
        assertTrue(
                ShieldImpactPresentation.audioVolume(ShieldImpactSeverity.COLLAPSE, shakeReduced) > 0.0);
    }

    @Test
    @DisplayName("motion reduction also silences shake, matching the camera-shake family")
    void motionReductionSilencesShake() {
        AccessibilityConfig motionReduced = new AccessibilityConfig(
                true, false, false, 1.0, false, true);
        assertEquals(0.0,
                ShieldImpactPresentation.shakeMagnitude(ShieldImpactSeverity.COLLAPSE, motionReduced));
    }

    @Test
    @DisplayName("flash reduction dampens a real signal to a steady value, never to zero")
    void flashReductionDampensRatherThanSilences() {
        AccessibilityConfig flashReduced = new AccessibilityConfig(
                false, true, false, 1.0, false, true);
        AccessibilityConfig defaults = AccessibilityConfig.defaults();
        double reduced = ShieldImpactPresentation.flashIntensity(ShieldImpactSeverity.HEAVY, flashReduced);
        double normal = ShieldImpactPresentation.flashIntensity(ShieldImpactSeverity.HEAVY, defaults);
        assertTrue(reduced > 0.0, "flash reduction must dampen, not silence, a real alert");
        assertTrue(reduced < normal);
        assertEquals(0.0,
                ShieldImpactPresentation.flashIntensity(ShieldImpactSeverity.NONE, flashReduced),
                "a NONE outcome still produces no flash even with flash reduction");
    }

    @Test
    @DisplayName("audio volume scales exactly with the configured volume")
    void audioVolumeScalesWithConfiguredVolume() {
        AccessibilityConfig half = new AccessibilityConfig(false, false, false, 0.5, false, true);
        AccessibilityConfig full = AccessibilityConfig.defaults();
        double atHalf = ShieldImpactPresentation.audioVolume(ShieldImpactSeverity.HEAVY, half);
        double atFull = ShieldImpactPresentation.audioVolume(ShieldImpactSeverity.HEAVY, full);
        assertEquals(atFull * 0.5, atHalf, 1e-9);
    }

    @Test
    @DisplayName("a text status key exists for every severity, matching the never-color-alone rule")
    void statusKeyExistsForEverySeverity() {
        for (ShieldImpactSeverity severity : ShieldImpactSeverity.values()) {
            String key = ShieldImpactPresentation.statusKey(severity);
            assertTrue(key.startsWith("voidcraft:shields.impact."));
        }
    }

    @Test
    @DisplayName("only COLLAPSE renders the collapse-specific exterior effect")
    void onlyCollapseRendersCollapseEffect() {
        assertTrue(ShieldImpactPresentation.rendersCollapse(ShieldImpactSeverity.COLLAPSE));
        for (ShieldImpactSeverity severity : ShieldImpactSeverity.values()) {
            if (severity != ShieldImpactSeverity.COLLAPSE) {
                assertEquals(false, ShieldImpactPresentation.rendersCollapse(severity));
            }
        }
    }
}
