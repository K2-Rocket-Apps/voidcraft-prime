package dev.voidcraft.client.space;

import dev.voidcraft.model.space.WorldVector;

/**
 * The faint light behind the stars (ADR-0126 D3): a band of galaxy with a brighter core and a dark
 * dust lane, and a few coloured nebulae, painted once into an equirectangular picture that the sky
 * draws first, additively.
 *
 * <p>Space with nothing but points of light reads as an empty black room. A soft band gives the sky a
 * direction and a depth, and the star field is denser along it ({@link #starDensity}), so the stars and
 * the glow agree. Everything is seeded and fixed: every client sees the same galaxy and nothing is sent.
 *
 * <p>Pure: the picture is an array of {@code 0xAARRGGBB} pixels, and row 0 is the top (+Y). A pixel at
 * {@code (u, v)} is the direction with longitude {@code 2πu} about +Y from +X toward +Z, and latitude
 * {@code π/2 - πv}.
 */
public final class GalaxyBackdrop {

    /** The galactic plane's normal: tilted so the band crosses the sky at an angle, never along the horizon. */
    public static final WorldVector BAND_NORMAL = unit(0.38, 0.81, -0.45);

    /** Where the galactic core lies, in the plane. */
    public static final WorldVector CORE = unit(-0.71, 0.48, 0.26);

    private static final long SEED = 0x6A1A0BACD20FL;

    /** A nebula: where, how big, what colour. */
    private record Nebula(WorldVector centre, double radius, int rgb, double strength) {
    }

    private static final Nebula[] NEBULAE = {
        new Nebula(unit(0.55, 0.20, 0.81), 0.30, 0xC24A72, 0.55),
        new Nebula(unit(-0.30, -0.62, 0.72), 0.24, 0x3FA7A0, 0.45),
        new Nebula(unit(-0.82, 0.05, -0.57), 0.36, 0x6A4CC8, 0.50),
    };

    private GalaxyBackdrop() {
    }

    /**
     * @param width the picture's width; twice its height suits an equirectangular sky
     * @param height the picture's height
     * @param colorSafe whether to paint the nebulae in a neutral, lightness-only palette
     * @return the pixels, row by row from the top
     */
    public static int[] paint(int width, int height, boolean colorSafe) {
        if (width < 2 || height < 2) {
            throw new IllegalArgumentException("the backdrop needs at least 2 x 2 pixels");
        }
        int[] pixels = new int[width * height];
        for (int row = 0; row < height; row++) {
            double latitude = Math.PI / 2.0 - Math.PI * (row + 0.5) / height;
            double ring = Math.cos(latitude);
            double y = Math.sin(latitude);
            for (int column = 0; column < width; column++) {
                double longitude = 2.0 * Math.PI * (column + 0.5) / width;
                WorldVector direction = new WorldVector(ring * Math.cos(longitude), y, ring * Math.sin(longitude));
                pixels[row * width + column] = shade(direction, colorSafe);
            }
        }
        return pixels;
    }

    /**
     * How much denser the star field is in one direction than on average: about 1 away from the band and
     * up to about 3.5 in the core.
     *
     * @param direction a unit direction
     * @return the relative density
     */
    public static double starDensity(WorldVector direction) {
        double b = direction.dot(BAND_NORMAL);
        double band = Math.exp(-(b * b) / (2.0 * 0.16 * 0.16));
        double core = Math.max(0.0, direction.dot(CORE));
        return 1.0 + 1.6 * band + 0.9 * band * Math.pow(core, 4.0);
    }

    /** One direction's colour, {@code 0xFFRRGGBB}, already scaled for additive drawing. */
    static int shade(WorldVector direction, boolean colorSafe) {
        double x = direction.x();
        double y = direction.y();
        double z = direction.z();
        // Warp the band's latitude with noise first, so its edges and its lane wander rather than run straight.
        double warp = SkyNoise.fbm(SEED + 5, x * 2.0 + 3.0, y * 2.0 + 1.0, z * 2.0 + 7.0, 4) - 0.5;
        double b = direction.dot(BAND_NORMAL) + warp * 0.07;
        double toCore = Math.max(0.0, direction.dot(CORE));
        // Star clouds: mottled light along the band, at two scales.
        double clouds = SkyNoise.fbm(SEED, x * 5.0 + 7.0, y * 5.0 + 11.0, z * 5.0 + 13.0, 5);
        double grain = SkyNoise.fbm(SEED + 17, x * 16.0, y * 16.0, z * 16.0, 4);
        double mottle = Math.pow(Math.max(0.0, clouds - 0.28) / 0.72, 1.6) * (0.65 + 0.7 * grain);
        double width = 0.10 + 0.08 * clouds;
        double band = Math.exp(-(b * b) / (2.0 * width * width));
        double halo = Math.exp(-(b * b) / (2.0 * 0.32 * 0.32)) * 0.10;
        double bulge = Math.pow(toCore, 5.0) * Math.exp(-(b * b) / (2.0 * 0.20 * 0.20));
        double light = band * (0.25 + 1.35 * mottle) + halo + 1.5 * bulge * (0.7 + 0.5 * grain);
        // The dust lane: dark filaments near the plane, broken into patches by their own noise.
        double laneNoise = SkyNoise.fbm(SEED + 23, x * 7.0, y * 7.0, z * 7.0, 4);
        double laneWidth = 0.018 + 0.03 * laneNoise;
        double lane = Math.exp(-((b - 0.01) * (b - 0.01)) / (2.0 * laneWidth * laneWidth));
        double patches = Math.max(0.0, Math.min(1.0, (laneNoise - 0.32) * 2.4));
        light *= 1.0 - 0.85 * lane * patches;

        double warm = Math.min(1.0, bulge * 2.2 + 0.12);
        double r = light * (0.60 + 0.34 * warm);
        double g = light * (0.62 + 0.22 * warm);
        double bl = light * (0.82 - 0.16 * warm);

        for (Nebula nebula : NEBULAE) {
            double angle = Math.acos(Math.max(-1.0, Math.min(1.0, direction.dot(nebula.centre()))));
            if (angle > nebula.radius() * 2.5) {
                continue;
            }
            double falloff = Math.exp(-(angle * angle) / (2.0 * nebula.radius() * nebula.radius() * 0.4));
            double wisps = SkyNoise.fbm(SEED + 101, x * 7.0 + nebula.radius() * 13.0, y * 7.0, z * 7.0, 6);
            double filaments = 1.0 - Math.abs(SkyNoise.fbm(SEED + 131, x * 11.0, y * 11.0, z * 11.0, 4) - 0.5) * 2.0;
            double cloud = falloff * Math.max(0.0, wisps - 0.30) * (1.2 + 1.6 * Math.pow(filaments, 3.0))
                    * nebula.strength() * 2.4;
            int rgb = colorSafe ? 0x9C9C9C : nebula.rgb();
            r += cloud * ((rgb >> 16) & 0xFF) / 255.0;
            g += cloud * ((rgb >> 8) & 0xFF) / 255.0;
            bl += cloud * (rgb & 0xFF) / 255.0;
        }
        // The whole backdrop stays faint: it is light behind the stars, not a painted ceiling.
        double scale = 0.30;
        return 0xFF000000 | channel(r * scale) << 16 | channel(g * scale) << 8 | channel(bl * scale);
    }

    private static int channel(double value) {
        return (int) Math.round(Math.max(0.0, Math.min(1.0, value)) * 255.0);
    }

    private static WorldVector unit(double x, double y, double z) {
        double length = Math.sqrt(x * x + y * y + z * z);
        return new WorldVector(x / length, y / length, z / length);
    }
}
