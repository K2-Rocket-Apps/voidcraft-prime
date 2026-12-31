package dev.voidcraft.client.space;

import dev.voidcraft.contract.space.SkyProjection;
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

    /**
     * Which galaxy the viewer stands in, so what its sky looks like.
     *
     * <p>{@link #ANDROMEDA} is meant to be told from home at a glance: the band stands steeply where home's lies
     * across, its core is a wide golden glow twice the size, the arms' star clouds are blue beside it with rose knots
     * of new stars along them, two thin dust lanes cross it instead of one ragged one, its nebulae are other colours
     * in other places, and home itself hangs away from the band as a small tilted spiral.
     */
    public enum Sky {
        /** Home. */
        MILKY_WAY(BAND_NORMAL, CORE, SEED, new Nebula[] {
            new Nebula(unit(0.55, 0.20, 0.81), 0.30, 0xC24A72, 0.55),
            new Nebula(unit(-0.30, -0.62, 0.72), 0.24, 0x3FA7A0, 0.45),
            new Nebula(unit(-0.82, 0.05, -0.57), 0.36, 0x6A4CC8, 0.50),
        }),
        /** The second galaxy, which only Transwarp reaches. */
        ANDROMEDA(unit(0.86, 0.34, 0.38), unit(-0.55, 0.55, 0.75), 0x3A11D0A3E1DAL, new Nebula[] {
            new Nebula(unit(-0.20, -0.42, 0.88), 0.34, 0xE08A3C, 0.50),
            new Nebula(unit(0.10, -0.80, -0.59), 0.30, 0x3C7BE0, 0.60),
            new Nebula(unit(-0.52, -0.10, -0.85), 0.20, 0x58C46A, 0.38),
        });

        private final WorldVector normal;
        private final WorldVector core;
        private final long seed;
        private final Nebula[] nebulae;

        Sky(WorldVector normal, WorldVector core, long seed, Nebula[] nebulae) {
            this.normal = normal;
            // In the plane exactly, whatever the numbers above were rounded to; home's stays as it always was.
            double off = seed == SEED ? 0 : core.dot(normal);
            this.core = off == 0 ? core : unit(core.x() - off * normal.x(), core.y() - off * normal.y(),
                    core.z() - off * normal.z());
            this.seed = seed;
            this.nebulae = nebulae;
        }

        /**
         * ADR-0194: the server names the galaxy, and one this class has no picture of looks like home.
         *
         * @param sky what the server last sent, possibly omitted or null
         * @return the picture of the galaxy the viewer stands in
         */
        public static Sky of(SkyProjection sky) {
            return ViewerGalaxy.inAndromeda(sky) ? ANDROMEDA : MILKY_WAY;
        }

        /** @return the normal of the plane its band of light lies in */
        public WorldVector normal() {
            return normal;
        }

        /** @return where its core lies, in that plane */
        public WorldVector core() {
            return core;
        }
    }

    /** Home as it is seen from Andromeda: where it hangs, its axis, and its radius there, radians. */
    static final WorldVector HOME_SEEN = unit(-49, -1, -3);
    private static final WorldVector HOME_AXIS = unit(0.62, 0.55, -0.56);
    static final double HOME_RADIUS = 0.14;

    private GalaxyBackdrop() {
    }

    /**
     * @param width the picture's width; twice its height suits an equirectangular sky
     * @param height the picture's height
     * @param colorSafe whether to paint the nebulae in a neutral, lightness-only palette
     * @return the pixels of home's sky, row by row from the top
     */
    public static int[] paint(int width, int height, boolean colorSafe) {
        return paint(Sky.MILKY_WAY, width, height, colorSafe);
    }

    /**
     * @param sky which galaxy the viewer is in
     * @param width the picture's width; twice its height suits an equirectangular sky
     * @param height the picture's height
     * @param colorSafe whether to paint the nebulae in a neutral, lightness-only palette
     * @return the pixels, row by row from the top
     */
    public static int[] paint(Sky sky, int width, int height, boolean colorSafe) {
        if (width < 2 || height < 2) {
            throw new IllegalArgumentException("the backdrop needs at least 2 x 2 pixels");
        }
        int[] pixels = new int[width * height];
        paintStrip(sky, width, height, colorSafe, 0, 1, pixels);
        return pixels;
    }

    /**
     * Paints one of several strips of the picture, which may be painted at the same time.
     *
     * @param sky which galaxy the viewer is in
     * @param width the whole picture's width
     * @param height the whole picture's height
     * @param colorSafe whether to paint the nebulae in a neutral, lightness-only palette
     * @param part which strip, from 0
     * @param parts how many strips there are
     * @param pixels the whole picture, of which only this strip is written
     */
    public static void paintStrip(Sky sky, int width, int height, boolean colorSafe, int part, int parts,
            int[] pixels) {
        for (int row = height * part / parts; row < height * (part + 1) / parts; row++) {
            double latitude = Math.PI / 2.0 - Math.PI * (row + 0.5) / height;
            double ring = Math.cos(latitude);
            double y = Math.sin(latitude);
            for (int column = 0; column < width; column++) {
                double longitude = 2.0 * Math.PI * (column + 0.5) / width;
                WorldVector direction = new WorldVector(ring * Math.cos(longitude), y, ring * Math.sin(longitude));
                pixels[row * width + column] = shade(sky, direction, colorSafe);
            }
        }
    }

    /**
     * How much denser the star field is in one direction than on average: about 1 away from the band and
     * up to about 3.5 in the core.
     *
     * @param direction a unit direction
     * @return the relative density
     */
    public static double starDensity(WorldVector direction) {
        return starDensity(Sky.MILKY_WAY, direction);
    }

    /**
     * @param sky which galaxy the viewer is in
     * @param direction a unit direction
     * @return the relative density of its stars that way, as {@link #starDensity(WorldVector)} has it for home
     */
    public static double starDensity(Sky sky, WorldVector direction) {
        double b = direction.dot(sky.normal());
        double band = Math.exp(-(b * b) / (2.0 * 0.16 * 0.16));
        double core = Math.max(0.0, direction.dot(sky.core()));
        return 1.0 + 1.6 * band + 0.9 * band * Math.pow(core, 4.0);
    }

    /** One direction's colour, {@code 0xFFRRGGBB}, already scaled for additive drawing. */
    static int shade(Sky sky, WorldVector direction, boolean colorSafe) {
        double[] light = sky == Sky.ANDROMEDA ? andromeda(direction, colorSafe) : home(direction);
        double x = direction.x();
        double y = direction.y();
        double z = direction.z();
        double r = light[0];
        double g = light[1];
        double bl = light[2];

        for (Nebula nebula : sky.nebulae) {
            double angle = Math.acos(Math.max(-1.0, Math.min(1.0, direction.dot(nebula.centre()))));
            if (angle > nebula.radius() * 2.5) {
                continue;
            }
            double falloff = Math.exp(-(angle * angle) / (2.0 * nebula.radius() * nebula.radius() * 0.4));
            double wisps = SkyNoise.fbm(sky.seed + 101, x * 7.0 + nebula.radius() * 13.0, y * 7.0, z * 7.0, 6);
            double filaments = 1.0
                    - Math.abs(SkyNoise.fbm(sky.seed + 131, x * 11.0, y * 11.0, z * 11.0, 4) - 0.5) * 2.0;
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

    /** Home's band, core and dust lane. */
    private static double[] home(WorldVector direction) {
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
        return new double[] {r, g, bl};
    }

    /** Andromeda's: a steep band, a wide golden core, blue arms with rose knots, two lanes of dust, home far off. */
    private static double[] andromeda(WorldVector direction, boolean colorSafe) {
        double x = direction.x();
        double y = direction.y();
        double z = direction.z();
        long seed = Sky.ANDROMEDA.seed;
        double warp = SkyNoise.fbm(seed + 5, x * 1.6 + 3.0, y * 1.6 + 1.0, z * 1.6 + 7.0, 4) - 0.5;
        double b = direction.dot(Sky.ANDROMEDA.normal()) + warp * 0.09;
        double toCore = Math.max(0.0, direction.dot(Sky.ANDROMEDA.core()));
        double clouds = SkyNoise.fbm(seed, x * 4.0 + 7.0, y * 4.0 + 11.0, z * 4.0 + 13.0, 5);
        double grain = SkyNoise.fbm(seed + 17, x * 18.0, y * 18.0, z * 18.0, 4);
        double mottle = Math.pow(Math.max(0.0, clouds - 0.28) / 0.72, 1.5) * (0.55 + 0.9 * grain);
        double width = 0.085 + 0.09 * clouds;
        double band = Math.exp(-(b * b) / (2.0 * width * width));
        double arms = band * (0.18 + 1.45 * mottle) + Math.exp(-(b * b) / (2.0 * 0.34 * 0.34)) * 0.08;
        // The core: a wide glow, round rather than flat, with a hard bright heart.
        double off = Math.acos(Math.min(1.0, toCore));
        double tall = Math.sqrt(off * off + 1.6 * b * b);
        double core = 1.25 * Math.exp(-(tall * tall) / (2.0 * 0.30 * 0.30)) * (0.75 + 0.5 * grain)
                + 1.5 * Math.exp(-tall / 0.055);
        // Two lanes of dust, one on either side of the plane; they part round the core.
        double ragged = SkyNoise.fbm(seed + 23, x * 8.0, y * 8.0, z * 8.0, 4);
        double apart = 0.030 + 0.045 * Math.exp(-(off * off) / (2.0 * 0.35 * 0.35));
        double thin = 0.010 + 0.022 * ragged;
        double lanes = Math.exp(-(b - apart) * (b - apart) / (2.0 * thin * thin))
                + 0.8 * Math.exp(-(b + apart) * (b + apart) / (2.0 * thin * thin));
        double dust = 1.0 - 0.80 * Math.min(1.0, lanes) * clamp((ragged - 0.30) * 2.6);
        arms *= dust;
        core *= 0.35 + 0.65 * dust;
        // Knots of new stars along the arms.
        double knots = band * Math.pow(clamp((SkyNoise.fbm(seed + 41, x * 13.0, y * 13.0, z * 13.0, 4) - 0.56) * 5.0),
                1.5) * dust * (1.0 - clamp(core));
        double[] out = {arms * 0.50 + core * 1.00, arms * 0.66 + core * 0.74, arms * 1.00 + core * 0.42};
        out[0] += knots * (colorSafe ? 0.62 : 1.05);
        out[1] += knots * (colorSafe ? 0.62 : 0.34);
        out[2] += knots * (colorSafe ? 0.62 : 0.55);
        double far = homeSeen(direction);
        out[0] += far * 0.92;
        out[1] += far * 0.90;
        out[2] += far * 1.00;
        return out;
    }

    /** Home from two and a half million light-years off: a small spiral of two arms round a bar, tilted from us. */
    static double homeSeen(WorldVector direction) {
        double facing = direction.dot(HOME_SEEN);
        if (facing < Math.cos(HOME_RADIUS * 1.6)) {
            return 0.0;
        }
        // Where the line of sight meets the plane of its disc, in its own radii.
        double tilt = direction.dot(HOME_AXIS);
        double reach = HOME_SEEN.dot(HOME_AXIS) / tilt;
        double px = direction.x() * reach - HOME_SEEN.x();
        double py = direction.y() * reach - HOME_SEEN.y();
        double pz = direction.z() * reach - HOME_SEEN.z();
        WorldVector side = unit(HOME_AXIS.y(), -HOME_AXIS.x(), 0);
        WorldVector up = new WorldVector(HOME_AXIS.y() * side.z() - HOME_AXIS.z() * side.y(),
                HOME_AXIS.z() * side.x() - HOME_AXIS.x() * side.z(),
                HOME_AXIS.x() * side.y() - HOME_AXIS.y() * side.x());
        double u = (px * side.x() + py * side.y() + pz * side.z()) / HOME_RADIUS;
        double v = (px * up.x() + py * up.y() + pz * up.z()) / HOME_RADIUS;
        double r = Math.sqrt(u * u + v * v);
        double turn = Math.atan2(v, u);
        // Two arms wound as a logarithmic spiral, from the ends of the bar outward.
        double arm = Math.pow(0.5 + 0.5 * Math.cos(2.0 * (turn - 2.6 * Math.log(Math.max(r, 0.05)))), 2.2);
        double disc = Math.exp(-r / 0.34) * (0.28 + 1.25 * arm * clamp((r - 0.12) * 6.0));
        double bar = 0.8 * Math.exp(-(u * u) / 0.022 - (v * v) / 0.006);
        double heart = 1.5 * Math.exp(-(r * r) / 0.006);
        return (disc * 1.7 + bar + heart) * clamp((1.5 - r) * 2.0);
    }

    private static double clamp(double value) {
        return Math.max(0.0, Math.min(1.0, value));
    }

    private static int channel(double value) {
        return (int) Math.round(Math.max(0.0, Math.min(1.0, value)) * 255.0);
    }

    private static WorldVector unit(double x, double y, double z) {
        double length = Math.sqrt(x * x + y * y + z * z);
        return new WorldVector(x / length, y / length, z / length);
    }
}
