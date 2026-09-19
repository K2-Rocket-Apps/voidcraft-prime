package dev.voidcraft.client.lock;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.client.bridge.AccessibilityConfig;
import dev.voidcraft.client.lock.LockIndicatorPresentation.QualityBand;
import dev.voidcraft.client.lock.LockIndicatorPresentation.Tone;
import java.util.HashSet;
import java.util.Set;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Issue #163: lock colours, and the guarantee that colour is never the only thing telling a low
 * lock from a high one.
 */
class LockPaletteTest {

    private static final AccessibilityConfig DEFAULT = AccessibilityConfig.defaults();
    private static final AccessibilityConfig SAFE =
            new AccessibilityConfig(false, false, false, 1.0, true, true);

    /** WCAG relative luminance of an opaque {@code 0xAARRGGBB}. */
    private static double luminance(int argb) {
        return 0.2126 * linear((argb >> 16) & 0xFF)
                + 0.7152 * linear((argb >> 8) & 0xFF)
                + 0.0722 * linear(argb & 0xFF);
    }

    private static double linear(int channel) {
        double c = channel / 255.0;
        return c <= 0.03928 ? c / 12.92 : Math.pow((c + 0.055) / 1.055, 2.4);
    }

    @Test
    @DisplayName("every tone has an opaque colour in both palettes")
    void everyToneHasAnOpaqueColour() {
        for (AccessibilityConfig config : new AccessibilityConfig[] {DEFAULT, SAFE}) {
            for (Tone tone : Tone.values()) {
                assertEquals(0xFF, LockPalette.toneArgb(tone, config) >>> 24, tone.name());
            }
        }
    }

    @Test
    @DisplayName("the tones that carry meaning are distinct from one another")
    void meaningfulTonesAreDistinct() {
        for (AccessibilityConfig config : new AccessibilityConfig[] {DEFAULT, SAFE}) {
            Set<Integer> colours = new HashSet<>();
            for (Tone tone : Tone.values()) {
                colours.add(LockPalette.toneArgb(tone, config));
            }
            assertEquals(Tone.values().length, colours.size());
        }
    }

    @Test
    @DisplayName("the colour-safe palette swaps the hues that red-green vision flattens")
    void theSafePaletteDiffersWhereItMatters() {
        assertNotEquals(LockPalette.toneArgb(Tone.GOOD, DEFAULT), LockPalette.toneArgb(Tone.GOOD, SAFE));
        assertNotEquals(LockPalette.toneArgb(Tone.CRITICAL, DEFAULT),
                LockPalette.toneArgb(Tone.CRITICAL, SAFE));
    }

    @Test
    @DisplayName("low, medium, and high quality are three different colours in either palette")
    void qualityBandsAreDistinctColours() {
        for (AccessibilityConfig config : new AccessibilityConfig[] {DEFAULT, SAFE}) {
            Set<Integer> colours = new HashSet<>();
            for (QualityBand band : QualityBand.values()) {
                colours.add(LockPalette.qualityArgb(band, config));
            }
            assertEquals(QualityBand.values().length, colours.size());
        }
    }

    @Test
    @DisplayName("low and high quality differ in brightness too, so the ramp survives losing hue")
    void lowAndHighQualityDifferInLuminance() {
        for (AccessibilityConfig config : new AccessibilityConfig[] {DEFAULT, SAFE}) {
            double low = luminance(LockPalette.qualityArgb(QualityBand.LOW, config));
            double high = luminance(LockPalette.qualityArgb(QualityBand.HIGH, config));
            assertTrue(Math.abs(high - low) >= 0.15,
                    "luminance gap " + Math.abs(high - low) + " is too small to survive colour blindness");
        }
    }

    @Test
    @DisplayName("scaling alpha keeps the colour and only changes how strongly it draws")
    void scaleAlphaKeepsTheHue() {
        int scaled = LockPalette.scaleAlpha(0xFF60E080, 0.5);
        assertEquals(0x60E080, scaled & 0xFFFFFF);
        assertEquals(0x80, scaled >>> 24, 1.0);
        assertEquals(0xFF60E080, LockPalette.scaleAlpha(0xFF60E080, 1.0));
        assertEquals(0x00, LockPalette.scaleAlpha(0xFF60E080, 0.0) >>> 24);
    }

    @Test
    @DisplayName("mixing two colours is opaque, and returns each end at its own extreme")
    void mixIsOpaqueAndHitsItsEnds() {
        int from = 0xFF102030;
        int to = 0xFFE0C040;
        assertEquals(from, LockPalette.mix(from, to, 0.0));
        assertEquals(to, LockPalette.mix(from, to, 1.0));
        assertEquals(0xFF, LockPalette.mix(0x80102030, 0x40E0C040, 0.5) >>> 24,
                "a ring square drawn twice must not blend twice, so the mix ignores the inputs' alpha");
    }

    @Test
    @DisplayName("mixing halfway lands halfway in every channel")
    void mixHalfway() {
        // 0xE0 / 2 = 0x70, 0xFF / 2 = 127.5 rounds to 0x80, 0x20 / 2 = 0x10.
        assertEquals(0xFF708010, LockPalette.mix(0xFF000000, 0xFFE0FF20, 0.5));
    }

    @Test
    @DisplayName("mixing clamps its blend rather than extrapolating past either colour")
    void mixClamps() {
        int from = 0xFF102030;
        int to = 0xFFE0C040;
        assertEquals(to, LockPalette.mix(from, to, 7.0));
        assertEquals(from, LockPalette.mix(from, to, -7.0));
        assertEquals(from, LockPalette.mix(from, to, Double.NaN));
    }

    @Test
    @DisplayName("scaling alpha clamps rather than wrapping")
    void scaleAlphaClamps() {
        assertEquals(0xFF, LockPalette.scaleAlpha(0xFF60E080, 7.0) >>> 24);
        assertEquals(0x00, LockPalette.scaleAlpha(0xFF60E080, -3.0) >>> 24);
        assertEquals(0x00, LockPalette.scaleAlpha(0xFF60E080, Double.NaN) >>> 24);
    }
}
