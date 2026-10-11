package dev.voidcraft.client.space;

import dev.voidcraft.model.celestial.SkyAppearance;
import dev.voidcraft.model.content.ContentRandom;

/**
 * Every colour the sky uses, in one place (ADR-0060 D10: colour literals go through one palette).
 *
 * <p>There are two palettes. The default is a natural one; the colour-safe palette is built from the
 * Okabe-Ito set and chosen so that the colours a deuteranope or protanope would confuse (a red rock, a
 * yellow star, a blue sea) differ in <i>lightness</i> as well as in hue, which is the property that
 * survives the confusion.
 */
public final class SkyPalette {

    private static final int[] DEFAULT = new int[SkyAppearance.values().length];
    private static final int[] SAFE = new int[SkyAppearance.values().length];
    private static final int[] DEFAULT_TINTS = {0xFFFFFF, 0xCAD8FF, 0xFFF4D6, 0xFFD2A1};
    private static final int[] SAFE_TINTS = {0xF5F5F5, 0xB7D4F5, 0xF7EEC8, 0xFFC890};

    static {
        set(SkyAppearance.DEFAULT, 0xB0B0B0, 0xC8C8C8);
        set(SkyAppearance.STAR_YELLOW, 0xFFF1C2, 0xF0E442);
        set(SkyAppearance.ROCKY_GREY, 0x9A9A9A, 0xBBBBBB);
        set(SkyAppearance.ROCKY_RED, 0xC1553A, 0xD55E00);
        set(SkyAppearance.CLOUDY_PALE, 0xE8DFC0, 0xF7F2DC);
        set(SkyAppearance.OCEAN_BLUE, 0x3A6FD8, 0x0058A0);
        set(SkyAppearance.GAS_TAN, 0xD2B07A, 0xE69F00);
        set(SkyAppearance.ICE_PALE, 0xCFE8F2, 0x56B4E9);
        set(SkyAppearance.ROCK_DARK, 0x6B625A, 0x7A7064);
        set(SkyAppearance.DUST_GREY, 0x8A8A86, 0x9C9C98);
        set(SkyAppearance.STATION_STEEL, 0x9FB4C8, 0xA6C2DB);
        set(SkyAppearance.DERELICT_RUST, 0x8A5A44, 0x9A7B5C);
        set(SkyAppearance.ION_CURRENT, 0x7C6CFF, 0xCC79A7);
        set(SkyAppearance.VESSEL_HULL, 0xC9D3DE, 0xD7E3EE);
    }

    private SkyPalette() {
    }

    private static void set(SkyAppearance appearance, int normal, int safe) {
        DEFAULT[appearance.ordinal()] = normal;
        SAFE[appearance.ordinal()] = safe;
    }

    /**
     * @param appearance which look
     * @param colorSafe whether the colour-blind-safe palette is wanted
     * @return its colour, {@code 0xRRGGBB}
     */
    public static int rgbOf(SkyAppearance appearance, boolean colorSafe) {
        return (colorSafe ? SAFE : DEFAULT)[appearance.ordinal()];
    }

    /**
     * A star's tint, chosen from a hash: mostly white, then blue-white, yellow-white and orange-white.
     *
     * @param hash any 64-bit value
     * @param colorSafe whether the colour-blind-safe palette is wanted
     * @return the tint, {@code 0xRRGGBB}
     */
    public static int starTint(long hash, boolean colorSafe) {
        double u = ContentRandom.unit(ContentRandom.mix(hash));
        int index = u < 0.45 ? 0 : u < 0.70 ? 1 : u < 0.90 ? 2 : 3;
        return (colorSafe ? SAFE_TINTS : DEFAULT_TINTS)[index];
    }
}
