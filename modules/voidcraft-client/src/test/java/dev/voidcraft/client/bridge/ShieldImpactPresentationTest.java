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

    // ---- Issue #151: overload, held-collapse, and recovery ----------------------------------

    @Test
    @DisplayName("the overload flicker varies over time but never reaches zero, for any tick count")
    void overloadFlickerNeverGoesFullyDark() {
        AccessibilityConfig defaults = AccessibilityConfig.defaults();
        boolean sawVariation = false;
        double first = ShieldImpactPresentation.overloadFlickerIntensity(0, defaults);
        for (long tick = 0; tick < 100; tick++) {
            double intensity = ShieldImpactPresentation.overloadFlickerIntensity(tick, defaults);
            assertTrue(intensity > 0.0, "tick " + tick + " must never be fully dark");
            assertTrue(intensity <= 1.0);
            if (Math.abs(intensity - first) > 1e-9) {
                sawVariation = true;
            }
        }
        assertTrue(sawVariation, "the flicker must actually vary, or it is not a flicker");
        assertThrows(IllegalArgumentException.class,
                () -> ShieldImpactPresentation.overloadFlickerIntensity(-1, defaults));
    }

    @Test
    @DisplayName("reduced motion or reduced flash holds the overload flicker at a steady mid value")
    void overloadFlickerIsSteadyForReducedMotionOrFlash() {
        AccessibilityConfig motionReduced = new AccessibilityConfig(
                true, false, false, 1.0, false, true);
        AccessibilityConfig flashReduced = new AccessibilityConfig(
                false, true, false, 1.0, false, true);
        double first = ShieldImpactPresentation.overloadFlickerIntensity(0, motionReduced);
        for (long tick = 1; tick < 30; tick++) {
            assertEquals(first, ShieldImpactPresentation.overloadFlickerIntensity(tick, motionReduced),
                    1e-12, "tick " + tick + ": reduced motion must not animate the flicker");
            assertEquals(first, ShieldImpactPresentation.overloadFlickerIntensity(tick, flashReduced),
                    1e-12, "tick " + tick + ": reduced flash must not animate the flicker either");
        }
    }

    @Test
    @DisplayName("overload desaturation is a channel distinct from intensity, and stays bounded")
    void overloadDesaturationIsBoundedAndVaries() {
        AccessibilityConfig defaults = AccessibilityConfig.defaults();
        boolean sawVariation = false;
        double first = ShieldImpactPresentation.overloadDesaturation(0, defaults);
        for (long tick = 0; tick < 100; tick++) {
            double desaturation = ShieldImpactPresentation.overloadDesaturation(tick, defaults);
            assertTrue(desaturation >= 0.0 && desaturation <= 1.0);
            if (Math.abs(desaturation - first) > 1e-9) {
                sawVariation = true;
            }
        }
        assertTrue(sawVariation);
        assertThrows(IllegalArgumentException.class,
                () -> ShieldImpactPresentation.overloadDesaturation(-1, defaults));
    }

    @Test
    @DisplayName("the held-collapse patch breathes but never goes fully dark, for any tick count")
    void collapseHoldNeverGoesFullyDark() {
        AccessibilityConfig defaults = AccessibilityConfig.defaults();
        boolean sawVariation = false;
        double first = ShieldImpactPresentation.collapseHoldIntensity(0, defaults);
        for (long tick = 0; tick < 200; tick++) {
            double intensity = ShieldImpactPresentation.collapseHoldIntensity(tick, defaults);
            assertTrue(intensity > 0.0, "tick " + tick + " must never be fully dark");
            assertTrue(intensity <= 1.0);
            if (Math.abs(intensity - first) > 1e-9) {
                sawVariation = true;
            }
        }
        assertTrue(sawVariation);
        assertThrows(IllegalArgumentException.class,
                () -> ShieldImpactPresentation.collapseHoldIntensity(-1, defaults));
    }

    @Test
    @DisplayName("a recovery fade-in climbs from a low floor toward its peak as age advances")
    void recoveryFadeClimbsWithAge() {
        AccessibilityConfig defaults = AccessibilityConfig.defaults();
        double start = ShieldImpactPresentation.recoveryFadeIntensity(0.0, defaults);
        double mid = ShieldImpactPresentation.recoveryFadeIntensity(0.5, defaults);
        double end = ShieldImpactPresentation.recoveryFadeIntensity(1.0, defaults);
        assertTrue(start > 0.0, "the very first frame must still draw something");
        assertTrue(start < mid);
        assertTrue(mid < end);
        assertThrows(IllegalArgumentException.class,
                () -> ShieldImpactPresentation.recoveryFadeIntensity(1.5, defaults));
        assertThrows(IllegalArgumentException.class,
                () -> ShieldImpactPresentation.recoveryFadeIntensity(-0.1, defaults));
    }

    @Test
    @DisplayName("reduced flash holds the recovery fade at a steady value; reduced motion shows the "
            + "fully-restored intensity from the first frame")
    void recoveryFadeRespectsAccessibility() {
        AccessibilityConfig flashReduced = new AccessibilityConfig(
                false, true, false, 1.0, false, true);
        AccessibilityConfig motionReduced = new AccessibilityConfig(
                true, false, false, 1.0, false, true);
        double flashAtStart = ShieldImpactPresentation.recoveryFadeIntensity(0.0, flashReduced);
        double flashAtEnd = ShieldImpactPresentation.recoveryFadeIntensity(1.0, flashReduced);
        assertEquals(flashAtStart, flashAtEnd, 1e-12, "reduced flash must not animate the fade");
        assertTrue(flashAtStart > 0.0);

        double motionAtStart = ShieldImpactPresentation.recoveryFadeIntensity(0.0, motionReduced);
        double motionAtEnd = ShieldImpactPresentation.recoveryFadeIntensity(1.0, motionReduced);
        assertEquals(motionAtStart, motionAtEnd, 1e-12,
                "reduced motion shows the final intensity throughout, not a climb");
    }

    @Test
    @DisplayName("recovery has its own stable status key, distinct from every severity's")
    void recoveryHasItsOwnStatusKey() {
        String key = ShieldImpactPresentation.recoveryStatusKey();
        assertEquals("voidcraft:shields.impact.recovery", key);
        for (ShieldImpactSeverity severity : ShieldImpactSeverity.values()) {
            assertTrue(!key.equals(ShieldImpactPresentation.statusKey(severity)));
        }
    }

    @Test
    @DisplayName("the overload, held-collapse, and recovery patches each hold a fixed, positive, "
            + "sub-unit radius fraction — none of them grow like the absorption band")
    void standingPatchesHaveFixedRadii() {
        assertTrue(ShieldImpactPresentation.overloadRadius() > 0.0
                && ShieldImpactPresentation.overloadRadius() < 1.0);
        assertTrue(ShieldImpactPresentation.collapseHoldRadius() > 0.0
                && ShieldImpactPresentation.collapseHoldRadius() < 1.0);
        assertTrue(ShieldImpactPresentation.recoveryRadius() > 0.0
                && ShieldImpactPresentation.recoveryRadius() < 1.0);
    }
}
