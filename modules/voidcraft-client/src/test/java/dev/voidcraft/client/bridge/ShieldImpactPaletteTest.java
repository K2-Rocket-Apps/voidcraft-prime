package dev.voidcraft.client.bridge;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.shield.ShieldImpactSeverity;
import java.util.HashSet;
import java.util.Set;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** The colour-accessibility path: distinct hues, a real luminance ramp, and no silent drop-outs. */
class ShieldImpactPaletteTest {

    private static final AccessibilityConfig DEFAULTS = AccessibilityConfig.defaults();
    private static final AccessibilityConfig SAFE =
            new AccessibilityConfig(false, false, false, 1.0, true, true);

    private static double relativeLuminance(int rgb) {
        // Rec. 601 luma: cheap, monotone, and enough to assert "these differ in lightness too",
        // which is the property that survives a colour-vision deficiency.
        return 0.299 * ((rgb >> 16) & 0xFF) + 0.587 * ((rgb >> 8) & 0xFF) + 0.114 * (rgb & 0xFF);
    }

    @Test
    @DisplayName("every severity has a distinct colour in both palettes")
    void everySeverityIsDistinct() {
        for (AccessibilityConfig config : new AccessibilityConfig[] {DEFAULTS, SAFE}) {
            Set<Integer> seen = new HashSet<>();
            for (ShieldImpactSeverity severity : ShieldImpactSeverity.values()) {
                assertTrue(seen.add(ShieldImpactPalette.rgb(severity, config)),
                        severity + " repeats a colour already used");
            }
        }
    }

    @Test
    @DisplayName("the colour-safe ramp is genuinely different, not the default renamed")
    void safeRampDiffersFromTheDefault() {
        for (ShieldImpactSeverity severity : ShieldImpactSeverity.values()) {
            assertNotEquals(
                    ShieldImpactPalette.rgb(severity, DEFAULTS),
                    ShieldImpactPalette.rgb(severity, SAFE),
                    severity + " must not reuse the default colour on the colour-safe path");
        }
    }

    @Test
    @DisplayName("the colour-safe ramp separates the three urgent steps by luminance, not hue alone")
    void safeRampSeparatesUrgentStepsByLuminance() {
        double heavy = relativeLuminance(ShieldImpactPalette.rgb(ShieldImpactSeverity.HEAVY, SAFE));
        double overload =
                relativeLuminance(ShieldImpactPalette.rgb(ShieldImpactSeverity.OVERLOAD, SAFE));
        double collapse =
                relativeLuminance(ShieldImpactPalette.rgb(ShieldImpactSeverity.COLLAPSE, SAFE));
        assertTrue(heavy - overload > 25.0, "HEAVY vs OVERLOAD luminance gap " + (heavy - overload));
        assertTrue(overload - collapse > 25.0,
                "OVERLOAD vs COLLAPSE luminance gap " + (overload - collapse));
    }

    @Test
    @DisplayName("alpha rises with opacity but never reaches zero for a drawn effect")
    void alphaHasAFloor() {
        int faint = ShieldImpactPalette.argb(ShieldImpactSeverity.WEAK, DEFAULTS, 0.0);
        int full = ShieldImpactPalette.argb(ShieldImpactSeverity.WEAK, DEFAULTS, 1.0);
        assertTrue(((faint >>> 24) & 0xFF) > 0, "a drawn effect never becomes invisible");
        assertEquals(0xFF, (full >>> 24) & 0xFF);
        assertTrue(((full >>> 24) & 0xFF) > ((faint >>> 24) & 0xFF));
    }

    @Test
    @DisplayName("an out-of-range opacity is refused rather than silently clamped")
    void opacityIsValidated() {
        assertThrows(IllegalArgumentException.class,
                () -> ShieldImpactPalette.argb(ShieldImpactSeverity.WEAK, DEFAULTS, 1.5));
        assertThrows(IllegalArgumentException.class,
                () -> ShieldImpactPalette.argb(ShieldImpactSeverity.WEAK, DEFAULTS, Double.NaN));
    }

    @Test
    @DisplayName("the bridge alert ramp also honours the colour-safe preference")
    void bridgeAlertRampIsAccessible() {
        for (int level = 0; level < 4; level++) {
            assertNotEquals(
                    AlertPalette.levelArgb(level, DEFAULTS),
                    AlertPalette.levelArgb(level, SAFE),
                    "alert level " + level);
        }
        assertEquals(AlertPalette.levelArgb(3, SAFE), AlertPalette.criticalArgb(SAFE));
        assertEquals(AlertPalette.levelArgb(3, SAFE), AlertPalette.levelArgb(99, SAFE),
                "an unknown future level degrades to the most severe colour, not an exception");
    }
}
