package dev.voidcraft.client.environment;

/**
 * Issue #1055: how the environment's committed state is drawn, as pure arithmetic the renderers only apply.
 *
 * <p>Plating glows as hot metal does: nothing below a dull red heat, red, then orange, yellow and white as it climbs.
 * Haze shimmers off plating hot enough to warn. Scorch is a dark, uneven burn on cells an environmental strike damaged.
 * The radiation screen effect follows the dose rate reaching the viewer on a logarithmic scale between the rate at
 * which a body stops healing and the acute rate. Nothing here flashes faster than {@link #MAX_PULSE_HERTZ}, and with
 * reduced flashing every pulse is held steady.
 */
public final class EnvironmentLooks {

    /** Plating cooler than this does not glow. */
    public static final double GLOW_FROM_CELSIUS = 400.0;

    /** Plating at or above this glows white. */
    public static final double WHITE_CELSIUS = 1_800.0;

    /** Plating cooler than this does not shimmer. */
    public static final double HAZE_FROM_CELSIUS = 120.0;

    /** Haze at full strength from here. */
    public static final double HAZE_FULL_CELSIUS = 800.0;

    /** The rate below which the screen shows nothing: a body heals there. */
    public static final double GRAIN_FROM_NANOGRAY = 100.0;

    /** The rate at which the screen effect is full: the acute line. */
    public static final double GRAIN_FULL_NANOGRAY = 2_000.0;

    /** The fastest any of these effects pulses. Photosensitive guidance keeps flashes under three a second. */
    public static final double MAX_PULSE_HERTZ = 2.0;

    private static final double[][] RAMP = {
            {400.0, 0x3a, 0x04, 0x00},
            {600.0, 0x9a, 0x10, 0x02},
            {800.0, 0xe0, 0x30, 0x06},
            {1_000.0, 0xff, 0x6a, 0x10},
            {1_250.0, 0xff, 0xa8, 0x3c},
            {1_500.0, 0xff, 0xdc, 0x96},
            {1_800.0, 0xff, 0xf6, 0xe8}};

    private EnvironmentLooks() {
    }

    /**
     * The colour hot plating glows.
     *
     * @param celsius the plating's temperature
     * @return {@code 0xAARRGGBB}; zero alpha below {@link #GLOW_FROM_CELSIUS}
     */
    public static int heatArgb(double celsius) {
        if (!Double.isFinite(celsius) || celsius < GLOW_FROM_CELSIUS) {
            return 0;
        }
        double t = Math.min(celsius, WHITE_CELSIUS);
        int r = 0;
        int g = 0;
        int b = 0;
        for (int i = 1; i < RAMP.length; i++) {
            if (t <= RAMP[i][0]) {
                double f = (t - RAMP[i - 1][0]) / (RAMP[i][0] - RAMP[i - 1][0]);
                r = (int) Math.round(RAMP[i - 1][1] + (RAMP[i][1] - RAMP[i - 1][1]) * f);
                g = (int) Math.round(RAMP[i - 1][2] + (RAMP[i][2] - RAMP[i - 1][2]) * f);
                b = (int) Math.round(RAMP[i - 1][3] + (RAMP[i][3] - RAMP[i - 1][3]) * f);
                break;
            }
            r = (int) RAMP[i][1];
            g = (int) RAMP[i][2];
            b = (int) RAMP[i][3];
        }
        double alpha = 0.25 + 0.6 * (t - GLOW_FROM_CELSIUS) / (WHITE_CELSIUS - GLOW_FROM_CELSIUS);
        return argb(alpha, r, g, b);
    }

    /**
     * How strongly hot plating shimmers.
     *
     * @param celsius the plating's temperature
     * @return 0 to 1
     */
    public static double haze(double celsius) {
        if (!Double.isFinite(celsius) || celsius <= HAZE_FROM_CELSIUS) {
            return 0.0;
        }
        return Math.min(1.0, (celsius - HAZE_FROM_CELSIUS) / (HAZE_FULL_CELSIUS - HAZE_FROM_CELSIUS));
    }

    /**
     * The burn on one scorched cell: dark, uneven from cell to cell, never pure black.
     *
     * @param x the cell
     * @param y the cell
     * @param z the cell
     * @return {@code 0xAARRGGBB}
     */
    public static int scorchArgb(int x, int y, int z) {
        long hash = (x * 73_856_093L) ^ (y * 19_349_663L) ^ (z * 83_492_791L);
        double shade = ((hash >>> 8) & 0xff) / 255.0;
        int r = (int) Math.round(0x1c + 0x16 * shade);
        int g = (int) Math.round(0x12 + 0x0c * shade);
        int b = (int) Math.round(0x0a + 0x06 * shade);
        return argb(0.55 + 0.25 * shade, r, g, b);
    }

    /**
     * How strong the radiation effect on the viewer's screen is.
     *
     * @param doseRateNanoGrayPerSecond the rate reaching the viewer
     * @return 0 to 1, on a logarithmic scale between the healing line and the acute line
     */
    public static double grain(double doseRateNanoGrayPerSecond) {
        if (!Double.isFinite(doseRateNanoGrayPerSecond) || doseRateNanoGrayPerSecond < GRAIN_FROM_NANOGRAY) {
            return 0.0;
        }
        double span = Math.log(GRAIN_FULL_NANOGRAY / GRAIN_FROM_NANOGRAY);
        return Math.min(1.0, 0.15 + 0.85 * Math.log(doseRateNanoGrayPerSecond / GRAIN_FROM_NANOGRAY) / span);
    }

    /**
     * The flare's glare toward the star: nothing while it is only warned, its strength while it erupts, swelling and
     * easing gently rather than flashing.
     *
     * @param stage 0 quiet, 1 warned, 2 erupting
     * @param peakPermille the eruption's strength
     * @param seconds a clock, seconds
     * @param flashReduced whether the viewer asked for no pulsing
     * @return 0 to 1
     */
    public static double glare(int stage, int peakPermille, double seconds, boolean flashReduced) {
        if (stage != 2 || peakPermille <= 0) {
            return 0.0;
        }
        double base = Math.min(1.0, 0.35 + 0.65 * peakPermille / 1_000.0);
        if (flashReduced) {
            return base;
        }
        return base * (0.85 + 0.15 * Math.sin(seconds * Math.PI * 2.0 * 0.25));
    }

    /**
     * The re-entry sheath's colour: a pink-orange glow that whitens as it strengthens, with a slow flicker.
     *
     * @param permille the sheath's strength
     * @param seconds a clock, seconds
     * @param flashReduced whether the viewer asked for no pulsing
     * @return {@code 0xAARRGGBB}; zero alpha with no sheath
     */
    public static int plasmaArgb(int permille, double seconds, boolean flashReduced) {
        if (permille <= 0) {
            return 0;
        }
        double s = Math.min(1.0, permille / 1_000.0);
        double flicker = flashReduced ? 1.0 : 0.85 + 0.15 * Math.sin(seconds * Math.PI * 2.0 * MAX_PULSE_HERTZ);
        int r = 0xff;
        int g = (int) Math.round(0x70 + 0x80 * s);
        int b = (int) Math.round(0x60 + 0x90 * s * s);
        return argb((0.2 + 0.6 * s) * flicker, r, g, b);
    }

    private static int argb(double alpha, int r, int g, int b) {
        int a = (int) Math.round(Math.max(0.0, Math.min(1.0, alpha)) * 255.0);
        return a << 24 | (r & 0xff) << 16 | (g & 0xff) << 8 | (b & 0xff);
    }
}
