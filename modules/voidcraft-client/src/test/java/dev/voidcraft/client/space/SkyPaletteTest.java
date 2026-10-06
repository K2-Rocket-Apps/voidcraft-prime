package dev.voidcraft.client.space;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.celestial.SkyAppearance;
import java.util.HashSet;
import java.util.Set;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class SkyPaletteTest {

    @Test
    @DisplayName("every appearance has a 24-bit colour in each palette, and no two share one")
    void everyAppearanceHasADistinctColour() {
        for (boolean safe : new boolean[] {false, true}) {
            Set<Integer> seen = new HashSet<>();
            for (SkyAppearance appearance : SkyAppearance.values()) {
                int rgb = SkyPalette.rgbOf(appearance, safe);
                assertTrue(rgb >= 0 && rgb <= 0xFFFFFF, appearance + " " + Integer.toHexString(rgb));
                assertTrue(seen.add(rgb), appearance + " shares a colour in the " + (safe ? "safe" : "default")
                        + " palette");
            }
        }
    }

    @Test
    @DisplayName("the colour-safe palette differs from the default for every appearance")
    void safePaletteDiffers() {
        for (SkyAppearance appearance : SkyAppearance.values()) {
            assertNotEquals(SkyPalette.rgbOf(appearance, false), SkyPalette.rgbOf(appearance, true),
                    appearance.toString());
        }
    }

    @Test
    @DisplayName("the colour-safe palette keeps red and green apart by lightness, not by hue alone")
    void safePaletteSeparatesByLightness() {
        double red = lightness(SkyPalette.rgbOf(SkyAppearance.ROCKY_RED, true));
        double ocean = lightness(SkyPalette.rgbOf(SkyAppearance.OCEAN_BLUE, true));
        double yellow = lightness(SkyPalette.rgbOf(SkyAppearance.STAR_YELLOW, true));
        assertTrue(Math.abs(red - ocean) > 0.1, "red and blue are too close in lightness");
        assertTrue(Math.abs(red - yellow) > 0.1, "red and yellow are too close in lightness");
    }

    @Test
    @DisplayName("star tints are valid, deterministic, and not all the same")
    void starTints() {
        Set<Integer> tints = new HashSet<>();
        for (long hash = 0; hash < 1_000; hash++) {
            int tint = SkyPalette.starTint(hash * 0x9E3779B97F4A7C15L, false);
            assertTrue(tint >= 0 && tint <= 0xFFFFFF);
            assertEquals(tint, SkyPalette.starTint(hash * 0x9E3779B97F4A7C15L, false));
            tints.add(tint);
        }
        assertTrue(tints.size() >= 3 && tints.size() <= 6, "tints: " + tints.size());
        assertNotEquals(SkyPalette.starTint(12_345L, false) == SkyPalette.starTint(12_345L, true)
                && SkyPalette.starTint(54_321L, false) == SkyPalette.starTint(54_321L, true), true);
    }

    private static double lightness(int rgb) {
        double r = ((rgb >> 16) & 0xFF) / 255.0;
        double g = ((rgb >> 8) & 0xFF) / 255.0;
        double b = (rgb & 0xFF) / 255.0;
        return 0.2126 * r + 0.7152 * g + 0.0722 * b;
    }
}
