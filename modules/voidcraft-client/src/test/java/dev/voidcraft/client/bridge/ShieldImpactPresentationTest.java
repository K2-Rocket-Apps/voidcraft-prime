package dev.voidcraft.client.bridge;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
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
    @DisplayName("the band grows from a quarter of its final radius, and holds at full size for a "
            + "reduced-motion viewer")
    void rippleGrowthIsDecidedHere() {
        AccessibilityConfig defaults = AccessibilityConfig.defaults();
        AccessibilityConfig motionReduced = new AccessibilityConfig(
                true, false, false, 1.0, false, true);
        assertEquals(0.25, ShieldImpactPresentation.rippleGrowth(0.0, defaults), 1e-12);
        assertEquals(1.0, ShieldImpactPresentation.rippleGrowth(1.0, defaults), 1e-12);
        assertTrue(ShieldImpactPresentation.rippleGrowth(0.5, defaults) > 0.25);
        assertTrue(ShieldImpactPresentation.rippleGrowth(0.5, defaults) < 1.0);
        for (double age : new double[] {0.0, 0.3, 1.0}) {
            assertEquals(1.0, ShieldImpactPresentation.rippleGrowth(age, motionReduced),
                    "no growth animation for a reduced-motion viewer");
        }
        assertThrows(IllegalArgumentException.class,
                () -> ShieldImpactPresentation.rippleGrowth(1.5, defaults));
    }

    @Test
    @DisplayName("the impact core rides the flash channel: damped for reduced flash, silent for NONE")
    void coreIntensityFollowsTheFlashChannel() {
        AccessibilityConfig defaults = AccessibilityConfig.defaults();
        AccessibilityConfig flashReduced = new AccessibilityConfig(
                false, true, false, 1.0, false, true);
        for (ShieldImpactSeverity severity : ShieldImpactSeverity.values()) {
            assertEquals(ShieldImpactPresentation.flashIntensity(severity, defaults),
                    ShieldImpactPresentation.coreIntensity(severity, defaults), severity.name());
            assertEquals(ShieldImpactPresentation.flashIntensity(severity, flashReduced),
                    ShieldImpactPresentation.coreIntensity(severity, flashReduced),
                    severity.name());
        }
        assertEquals(0.0, ShieldImpactPresentation.coreIntensity(ShieldImpactSeverity.NONE, defaults));
        assertEquals(0.5,
                ShieldImpactPresentation.coreIntensity(ShieldImpactSeverity.COLLAPSE, flashReduced),
                "a reduced-flash viewer gets the steady mid value, not a full-strength core");
    }

    @Test
    @DisplayName("the core grows with severity and always sits inside the band's final extent")
    void coreRadiusGrowsWithSeverityInsideTheBand() {
        double previous = 0.0;
        for (ShieldImpactSeverity severity : ShieldImpactSeverity.values()) {
            double core = ShieldImpactPresentation.coreRadius(severity);
            double band = ShieldImpactPresentation.rippleRadius(severity);
            if (severity == ShieldImpactSeverity.NONE) {
                assertEquals(0.0, core);
                continue;
            }
            assertTrue(core > previous, severity + " core must be larger than the step below");
            assertTrue(core < band, severity + " core " + core + " must sit inside band " + band);
            assertTrue(core < 1.0);
            previous = core;
        }
    }

    @Test
    @DisplayName("the residual glow is a fraction of the flash, so it is damped exactly as the flash is")
    void residualGlowIsAFaintFractionOfTheFlash() {
        AccessibilityConfig defaults = AccessibilityConfig.defaults();
        AccessibilityConfig flashReduced = new AccessibilityConfig(
                false, true, false, 1.0, false, true);
        for (ShieldImpactSeverity severity : ShieldImpactSeverity.values()) {
            double glow = ShieldImpactPresentation.residualGlowIntensity(severity, defaults);
            double flash = ShieldImpactPresentation.flashIntensity(severity, defaults);
            if (severity == ShieldImpactSeverity.NONE) {
                assertEquals(0.0, glow);
                continue;
            }
            assertTrue(glow > 0.0, severity + " glow must draw");
            assertTrue(glow < flash, severity + " glow must be fainter than the flash");
            double reduced = ShieldImpactPresentation.residualGlowIntensity(severity, flashReduced);
            assertEquals(
                    ShieldImpactPresentation.flashIntensity(severity, flashReduced) / flash,
                    reduced / glow, 1e-9,
                    severity + " reduced flash must damp the glow by the same ratio as the flash");
        }
    }

    @Test
    @DisplayName("the residual glow outlives the band longer for a heavier hit, and not at all for NONE")
    void residualGlowLifetimeScalesWithSeverity() {
        int band = 30;
        assertEquals(0, ShieldImpactPresentation.residualGlowTicks(ShieldImpactSeverity.NONE, band));
        int weak = ShieldImpactPresentation.residualGlowTicks(ShieldImpactSeverity.WEAK, band);
        int heavy = ShieldImpactPresentation.residualGlowTicks(ShieldImpactSeverity.HEAVY, band);
        int overload =
                ShieldImpactPresentation.residualGlowTicks(ShieldImpactSeverity.OVERLOAD, band);
        int collapse =
                ShieldImpactPresentation.residualGlowTicks(ShieldImpactSeverity.COLLAPSE, band);
        assertTrue(weak > 0, "a drawable hit always leaves some glow");
        assertTrue(weak < heavy);
        assertTrue(heavy < overload);
        assertTrue(overload < collapse);
        assertTrue(collapse <= band, "the tail never exceeds one more band lifetime");
        assertThrows(IllegalArgumentException.class,
                () -> ShieldImpactPresentation.residualGlowTicks(ShieldImpactSeverity.HEAVY, 0));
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
