package dev.voidcraft.client.bridge;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.shield.ShieldColour;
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
    @DisplayName("the impact core is the severity's own hue pulled toward white, in both palettes")
    void coreIsAWhitenedSeverityColour() {
        for (AccessibilityConfig config : new AccessibilityConfig[] {DEFAULTS, SAFE}) {
            for (ShieldImpactSeverity severity : ShieldImpactSeverity.values()) {
                int band = ShieldImpactPalette.rgb(severity, config);
                int core = ShieldImpactPalette.coreArgb(severity, config, 1.0) & 0x00FFFFFF;
                assertTrue(relativeLuminance(core) > relativeLuminance(band),
                        severity + " core must be lighter than its band");
                assertTrue(core != 0xFFFFFF, severity + " core must keep some of its hue");
                for (int shift : new int[] {16, 8, 0}) {
                    assertTrue(((core >> shift) & 0xFF) >= ((band >> shift) & 0xFF),
                            severity + " whitening never darkens a channel");
                }
            }
        }
    }

    @Test
    @DisplayName("the colour-safe preference changes the core exactly as it changes the band")
    void coreHonoursTheColourSafeRamp() {
        for (ShieldImpactSeverity severity : ShieldImpactSeverity.values()) {
            assertNotEquals(
                    ShieldImpactPalette.coreArgb(severity, DEFAULTS, 1.0),
                    ShieldImpactPalette.coreArgb(severity, SAFE, 1.0),
                    severity + " core must follow the palette the viewer chose");
        }
        assertEquals(
                ShieldImpactPalette.argb(ShieldImpactSeverity.HEAVY, SAFE, 0.25) >>> 24,
                ShieldImpactPalette.coreArgb(ShieldImpactSeverity.HEAVY, SAFE, 0.25) >>> 24,
                "the core uses the band's own alpha rule, floor included");
        assertThrows(IllegalArgumentException.class,
                () -> ShieldImpactPalette.coreArgb(ShieldImpactSeverity.WEAK, DEFAULTS, -0.1));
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

    // ---- Issue #151: recovery's own colour, and overload's desaturation ---------------------

    @Test
    @DisplayName("recovery's colour is outside the severity ramp entirely, in both palettes")
    void recoveryColourIsOutsideTheSeverityRamp() {
        for (AccessibilityConfig config : new AccessibilityConfig[] {DEFAULTS, SAFE}) {
            int recovery = ShieldImpactPalette.recoveryRgb(config);
            for (ShieldImpactSeverity severity : ShieldImpactSeverity.values()) {
                assertNotEquals(ShieldImpactPalette.rgb(severity, config), recovery,
                        "recovery must never read as any severity's colour, got " + severity);
            }
        }
        assertNotEquals(ShieldImpactPalette.recoveryRgb(DEFAULTS), ShieldImpactPalette.recoveryRgb(SAFE),
                "the colour-safe preference must change recovery's colour too");
    }

    @Test
    @DisplayName("recovery's core is its own colour pulled toward white, following the same rule "
            + "as a severity's core")
    void recoveryCoreIsAWhitenedRecoveryColour() {
        for (AccessibilityConfig config : new AccessibilityConfig[] {DEFAULTS, SAFE}) {
            int band = ShieldImpactPalette.recoveryRgb(config);
            int core = ShieldImpactPalette.recoveryCoreArgb(config, 1.0) & 0x00FFFFFF;
            assertTrue(relativeLuminance(core) > relativeLuminance(band),
                    "recovery core must be lighter than its band");
            for (int shift : new int[] {16, 8, 0}) {
                assertTrue(((core >> shift) & 0xFF) >= ((band >> shift) & 0xFF),
                        "whitening never darkens a channel");
            }
        }
        assertThrows(IllegalArgumentException.class,
                () -> ShieldImpactPalette.recoveryCoreArgb(DEFAULTS, 1.5));
    }

    @Test
    @DisplayName("desaturating toward grey never changes a colour's own luminance")
    void desaturationPreservesLuminance() {
        for (ShieldImpactSeverity severity : ShieldImpactSeverity.values()) {
            double base = relativeLuminance(ShieldImpactPalette.rgb(severity, DEFAULTS));
            for (double amount : new double[] {0.0, 0.25, 0.6, 1.0}) {
                int desaturated =
                        ShieldImpactPalette.desaturatedArgb(severity, DEFAULTS, 1.0, amount)
                                & 0x00FFFFFF;
                assertEquals(base, relativeLuminance(desaturated), 1.5,
                        severity + " at desaturation " + amount);
            }
        }
    }

    @Test
    @DisplayName("full desaturation removes hue: red, green, and blue converge")
    void fullDesaturationConvergesTheChannels() {
        int fullyDesaturated =
                ShieldImpactPalette.desaturatedArgb(
                        ShieldImpactSeverity.OVERLOAD, DEFAULTS, 1.0, 1.0) & 0x00FFFFFF;
        int red = (fullyDesaturated >> 16) & 0xFF;
        int green = (fullyDesaturated >> 8) & 0xFF;
        int blue = fullyDesaturated & 0xFF;
        assertEquals(red, green, 1);
        assertEquals(green, blue, 1);
    }

    @Test
    @DisplayName("zero desaturation is the colour's own hue, unchanged")
    void zeroDesaturationIsUnchanged() {
        for (ShieldImpactSeverity severity : ShieldImpactSeverity.values()) {
            int plain = ShieldImpactPalette.argb(severity, DEFAULTS, 1.0);
            int notDesaturated =
                    ShieldImpactPalette.desaturatedArgb(severity, DEFAULTS, 1.0, 0.0);
            assertEquals(plain, notDesaturated, severity.name());
        }
    }

    @Test
    @DisplayName("an out-of-range desaturation is refused rather than silently clamped")
    void desaturationIsValidated() {
        assertThrows(IllegalArgumentException.class,
                () -> ShieldImpactPalette.desaturatedArgb(
                        ShieldImpactSeverity.OVERLOAD, DEFAULTS, 1.0, 1.5));
        assertThrows(IllegalArgumentException.class,
                () -> ShieldImpactPalette.desaturatedArgb(
                        ShieldImpactSeverity.OVERLOAD, DEFAULTS, 1.0, Double.NaN));
    }

    @Test
    @DisplayName("ADR-0063 D13: each crew colour draws the bubble in its own default-palette colour, blue first")
    void bubbleColoursInTheDefaultPalette() {
        assertEquals(0x4DA6FF, ShieldImpactPalette.bubbleRgb(DEFAULTS, ShieldColour.BLUE));
        assertEquals(0x5CF08A, ShieldImpactPalette.bubbleRgb(DEFAULTS, ShieldColour.GREEN),
                "green is the reference art's green, the bubble's colour before D13");
        assertEquals(0xFFB347, ShieldImpactPalette.bubbleRgb(DEFAULTS, ShieldColour.AMBER));
        assertEquals(0xB57CFF, ShieldImpactPalette.bubbleRgb(DEFAULTS, ShieldColour.VIOLET));
        int blue = ShieldImpactPalette.bubbleRgb(DEFAULTS, ShieldColour.DEFAULT);
        assertTrue((blue & 0xFF) > ((blue >> 16) & 0xFF) && (blue & 0xFF) > ((blue >> 8) & 0xFF),
                "a ship's shields start blue");
    }

    @Test
    @DisplayName("colour-safe viewers see the bubble in the Okabe-Ito set, four distinct colours")
    void bubbleColoursInTheColourSafePalette() {
        assertEquals(0x56B4E9, ShieldImpactPalette.bubbleRgb(SAFE, ShieldColour.BLUE));
        assertEquals(0x009E73, ShieldImpactPalette.bubbleRgb(SAFE, ShieldColour.GREEN));
        assertEquals(0xE69F00, ShieldImpactPalette.bubbleRgb(SAFE, ShieldColour.AMBER));
        assertEquals(0xCC79A7, ShieldImpactPalette.bubbleRgb(SAFE, ShieldColour.VIOLET));
        for (AccessibilityConfig config : new AccessibilityConfig[] {DEFAULTS, SAFE}) {
            Set<Integer> seen = new HashSet<>();
            for (ShieldColour colour : ShieldColour.values()) {
                assertTrue(seen.add(ShieldImpactPalette.bubbleRgb(config, colour)), colour + " repeats a colour");
                assertEquals(0xFF000000 | ShieldImpactPalette.bubbleRgb(config, colour),
                        ShieldImpactPalette.bubbleArgb(config, colour), "the renderer sets the brightness");
            }
        }
    }
}
