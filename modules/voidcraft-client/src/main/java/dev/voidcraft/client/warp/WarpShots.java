package dev.voidcraft.client.warp;

/**
 * Where the Warp camera stands: the bridge demo Movie's own camera direction for a normal warp ({@code movie.js},
 * {@code shotTrip}), as pure functions of the warp's clocks. Every place is in metres on her own axes from her middle:
 * across to her model {@code +x}, up, and toward her bow.
 */
public final class WarpShots {

    /** The angles a viewer may hold instead of the Movie's own cutting, in order. */
    public enum Angle {
        /** The Movie's direction: it cuts from shot to shot. */
        MOVIE(null),
        FRONT(new double[] {0.42, 0.16, 1}),
        SIDE(new double[] {1, 0.14, 0.12}),
        BEHIND(new double[] {-0.3, 0.34, -1}),
        ABOVE(new double[] {0.22, 1, -0.42});

        private final double[] from;

        Angle(double[] from) {
            this.from = from;
        }

        /**
         * @param step 1 for the next, -1 for the one before
         * @return that angle, round and round
         */
        public Angle next(int step) {
            return values()[Math.floorMod(ordinal() + step, values().length)];
        }
    }

    /**
     * One frame's camera.
     *
     * @param eye where it is: across, up, along
     * @param at what it looks at
     * @param roll how far it leans, radians
     */
    public record Shot(double[] eye, double[] at, double roll) { }

    /** How long the arrival is watched before the viewer is back in their own eyes, seconds. */
    public static final double ARRIVAL_WATCHED = 5.0;
    /** How long a shot under way lasts, about: the Movie's six over its 31 seconds. */
    private static final double SHOT_SECONDS = 31.0 / 6;
    private static final int SHOTS = 6;

    private WarpShots() {
    }

    /**
     * A held angle.
     *
     * @param angle the angle, not {@link Angle#MOVIE}
     * @param la her length ({@link WarpMotion#shipLength})
     * @return the shot
     */
    public static Shot held(Angle angle, double la) {
        double[] d = angle.from;
        double far = la * (2.6 * 0.85 + 0.7) / Math.sqrt(d[0] * d[0] + d[1] * d[1] + d[2] * d[2]);
        return new Shot(new double[] {d[0] * far, d[1] * far, d[2] * far}, new double[3], 0);
    }

    /**
     * While her field charges and she comes about: off her bow, closing slowly.
     *
     * @param seconds how long the camera has watched
     * @param la her length
     * @return the shot
     */
    public static Shot charging(double seconds, double la) {
        double g = la * 0.85;
        double k = 0.5 - 0.5 * Math.cos(Math.min(seconds / 24, 1) * Math.PI);
        return new Shot(new double[] {g * lerp(1.9, 1.15, k), g * lerp(0.62, 0.42, k), g * lerp(2.5, 1.7, k)
                + la * 0.6},
                new double[] {0, 0, la * 0.1}, 0.07);
    }

    /**
     * Her leaving: from behind her quarter, looking away down the lane she goes down.
     *
     * @param k seconds from the snap
     * @param la her length
     * @return the shot
     */
    public static Shot leaving(double k, double la) {
        double g = la * 0.85;
        double e = WarpMotion.ease(-3.3, 2, k);
        return new Shot(new double[] {-g * (1.25 - 0.5 * e), g * 0.62 + la * 0.1, -g * 2.1 - la * 1.5},
                new double[] {g * 0.1, 0, la * (1.2 + 2.6 * e)}, -0.05 + 0.05 * e);
    }

    /**
     * Under way: a new angle every few seconds, all six on a trip as long as the Movie's.
     *
     * @param gone seconds since the snap
     * @param left seconds to the drop-out
     * @param sway where she is about her place, in her lengths ({@link WarpMotion#sway})
     * @param la her length
     * @return the shot
     */
    public static Shot underWay(double gone, double left, double[] sway, double la) {
        double g = la * 0.85;
        double whole = Math.max(0.1, gone + left);
        int cuts = Math.max(1, (int) Math.round(whole / SHOT_SECONDS));
        double u = Math.max(0, Math.min(1, gone / whole)) * cuts;
        int shot = Math.min(cuts - 1, (int) u);
        double k = u - shot;
        double[] c = new double[3];
        return switch (shot % SHOTS) {
            case 0 -> new Shot(new double[] {g * 2.35, g * 0.35, lerp(g * 1.2, -g * 0.5, k)}, c, 0.05);
            case 1 -> new Shot(new double[] {-g * 0.95, -g * 0.22, g * lerp(2.6, 2, k) + la * 0.4}, c, -0.08);
            case 2 -> new Shot(new double[] {la * (sway[0] - 0.95), la * (sway[1] - 0.36),
                la * (sway[2] + lerp(1.15, 0.1, k))}, new double[] {la * sway[0], la * sway[1],
                    la * (sway[2] + 0.08)}, 0.14);
            case 3 -> new Shot(new double[] {g * 0.45, g * 0.95, -g * lerp(2.6, 2.1, k) - la * 0.9},
                    new double[] {0, 0, la * 2}, 0);
            case 4 -> {
                double a = lerp(0.4, 2.2, k);
                yield new Shot(new double[] {Math.sin(a) * g * 2.4, g * 0.55, Math.cos(a) * g * 2.4}, c, -0.05);
            }
            default -> new Shot(new double[] {g * 1.3, -g * 0.5, g * lerp(1.4, 2.4, k)}, c, 0.08);
        };
    }

    /**
     * Her arrival: round her from off her bow as her bubble goes.
     *
     * @param q seconds from the drop-out
     * @param la her length
     * @return the shot
     */
    public static Shot arriving(double q, double la) {
        double g = la * 0.85;
        double k = WarpMotion.ease(1.4, 7, q);
        double a = lerp(0.62, 2.5, k);
        double r = g * lerp(2.7, 2.3, k) + la * 0.8;
        return new Shot(new double[] {Math.sin(a) * r, g * lerp(0.4, 0.55, k), Math.cos(a) * r}, new double[3],
                0.06 - 0.1 * k);
    }

    private static double lerp(double a, double b, double k) {
        return a + (b - a) * k;
    }
}
