package dev.voidcraft.client.warp;

/**
 * What {@link WarpConductor} and {@link WarpOutsideConductor} share: the warp effect's curves and its four palettes, as
 * the Boreshot prototype has them ({@code verification/warp-visuals/boreshot/conductor.js}). Colours are linear RGB.
 */
final class WarpScript {

    /** Bands of a palette: the light ahead, the light in the grooves, the walls abeam, and astern. */
    static final int AHEAD = 0;
    static final int GROOVES = 1;
    static final int ABEAM = 2;
    static final int ASTERN = 3;

    static final Palette NORMAL = new Palette(
            colours("#FFE6BE", "#8FE3E6", "#0C1B2B", "#0D0B1E"), colours("#FFC27E", "#8FB8FF", "#1C1C4C", "#120A2C"),
            new double[] {0, .16, .32, .58, .80, 1},
            colours("#FFC98A", "#93BEFF", "#1D2150", "#150D30"), colours("#FFD396", "#86DCF2", "#16375A", "#171338"),
            colours("#FFDDA6", "#6FE6E4", "#0F4C60", "#141542"), colours("#F4F0FF", "#86A8FF", "#1C2C78", "#240F42"),
            colours("#FFE9CC", "#A9C8FF", "#2A3C72", "#2A1646"), colours("#FFD694", "#C4D2FF", "#2C3670", "#2C1A4A"));
    static final Palette EMERGENCY = new Palette(
            colours("#FFE6D0", "#FF6A3A", "#2A0C0C", "#12060A"), colours("#FFD2B0", "#FF4A1E", "#5E0E08", "#24040A"),
            new double[] {0, .5, 1},
            colours("#FFC79A", "#FF4A1C", "#0E0D1C", "#0B0714"), colours("#FFB488", "#FF3A20", "#0E0A1C", "#0A0616"),
            colours("#FFD0A4", "#FF5A24", "#150D1C", "#0D0714"));
    static final Palette SAFE = new Palette(
            colours("#FFFBE8", "#9CCBFF", "#0B1A3A", "#070C22"), colours("#FFF4CE", "#CFE4FF", "#1C3A78", "#0A1238"),
            new double[] {0, .45, 1},
            colours("#FFF1C4", "#BBD8FF", "#17336E", "#0A1238"), colours("#FFF6DA", "#7FB6FF", "#123A8C", "#0A1048"),
            colours("#FFEFB8", "#D6E6FF", "#2A4C94", "#101A4C"));
    static final Palette SAFE_EMERGENCY = new Palette(
            colours("#FFF3C4", "#FFC02E", "#2A2004", "#0C0A04"), colours("#FFF3C4", "#FFB400", "#5A3E00", "#181000"),
            new double[] {0, 1},
            colours("#FFEFB4", "#FFB000", "#1E1604", "#0A0803"), colours("#FFF3C4", "#FFC02E", "#241B06", "#0C0A04"));

    private WarpScript() {
    }

    /** The palette for a warp's kind and the viewer's setting: the colour-safe pair has no red and no green. */
    static Palette palette(boolean emergency, boolean colorSafe) {
        return colorSafe ? emergency ? SAFE_EMERGENCY : SAFE : emergency ? EMERGENCY : NORMAL;
    }

    /** One palette: the colours while the bore is built, the colours of the shot, and the trip's, by its progress. */
    static final class Palette {

        final double[][] load;
        final double[][] fire;
        private final double[] at;
        private final double[][][] trip;

        private Palette(double[][] load, double[][] fire, double[] at, double[][]... trip) {
            this.load = load;
            this.fire = fire;
            this.at = at;
            this.trip = trip;
        }

        /** One channel of one band, {@code progress} of the way along the trip. */
        double trip(double progress, int band, int channel) {
            int i = 0;
            while (i < at.length - 2 && progress > at[i + 1]) {
                i++;
            }
            return lerp(trip[i][band][channel], trip[i + 1][band][channel], smooth(at[i], at[i + 1], progress));
        }
    }

    private static double[][] colours(String... hex) {
        double[][] out = new double[hex.length][];
        for (int i = 0; i < hex.length; i++) {
            out[i] = colour(hex[i]);
        }
        return out;
    }

    /** {@code #RRGGBB} as linear RGB. */
    static double[] colour(String hex) {
        double[] out = new double[3];
        for (int i = 0; i < 3; i++) {
            out[i] = Math.pow(Integer.parseInt(hex.substring(1 + 2 * i, 3 + 2 * i), 16) / 255.0, 2.2);
        }
        return out;
    }

    static double clamp(double x) {
        return Math.min(1, Math.max(0, x));
    }

    static double lerp(double a, double b, double t) {
        return a + (b - a) * t;
    }

    /** Smoothstep: 0 up to {@code a}, 1 from {@code b}. */
    static double smooth(double a, double b, double x) {
        double t = clamp((x - a) / (b - a));
        return t * t * (3 - 2 * t);
    }

    static double easeOut(double t, double power) {
        return 1 - Math.pow(1 - clamp(t), power);
    }

    static double easeIn(double t, double power) {
        return Math.pow(clamp(t), power);
    }

    static double bell(double x, double width) {
        return Math.exp(-(x / width) * (x / width));
    }

    static void set(float[] out, double x, double y, double z) {
        out[0] = (float) x;
        out[1] = (float) y;
        out[2] = (float) z;
    }

    /** {@code out = lerp(a, b, t) * scale}. */
    static void mix(float[] out, double[] a, double[] b, double t, double scale) {
        for (int c = 0; c < 3; c++) {
            out[c] = (float) (lerp(a[c], b[c], t) * scale);
        }
    }
}
