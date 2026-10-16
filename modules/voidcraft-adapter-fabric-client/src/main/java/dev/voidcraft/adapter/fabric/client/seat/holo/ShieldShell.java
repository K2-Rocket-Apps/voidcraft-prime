package dev.voidcraft.adapter.fabric.client.seat.holo;

/**
 * The target's shield bubble round its hologram (ADR-0134 Amendment 1): an ellipsoid of light about the model's own
 * vertical, turning with it, drawn only while {@code SHIELD_PRESENCE} is disclosed and as bright as the disclosed
 * strength band allows.
 *
 * <p>It is one even shell. The bank's band is one number for every face, and the per-face charges carry no face
 * (ADR-0134 Amendment 1, from {@code ShieldTruthContributor}), so nothing here is brighter on one side than another:
 * the only variation is depth, nearer lines brighter, as every line of the projection is drawn.
 */
final class ShieldShell {

    private static final double TILT = Math.toRadians(24.0);
    private static final int STEPS = 40;
    private static final int MERIDIANS = 10;
    private static final double[] PARALLELS = {-50.0, -20.0, 10.0, 40.0};

    private ShieldShell() {
    }

    /**
     * The shell's outline on the screen: half its width and half its height, in units of the model's half length.
     *
     * @param radius the shell's radius about the vertical
     * @param height its half height
     * @return {@code {half width, half height}}
     */
    static double[] rim(double radius, double height) {
        return new double[] {radius, Math.hypot(height * Math.cos(TILT), radius * Math.sin(TILT))};
    }

    /**
     * @param ink the pen, in a line batch
     * @param cx the model's centre, GUI pixels
     * @param cy the model's centre
     * @param half the model's half length on the screen, GUI pixels
     * @param radius the shell's radius about the vertical, in the model's units
     * @param height the shell's half height, in the model's units
     * @param spin the model's turn, radians
     * @param rgb the shell's colour
     * @param strength how bright: the disclosed band's
     * @param look how the edges are lit
     */
    static void draw(HudInk ink, double cx, double cy, double half, double radius, double height, double spin,
            int rgb, double strength, HoloLook look) {
        if (strength <= 0.0) {
            return;
        }
        double[] a = new double[3];
        double[] b = new double[3];
        for (double latitude : PARALLELS) {
            double lat = Math.toRadians(latitude);
            for (int step = 0; step < STEPS; step++) {
                double lon0 = step * Math.PI * 2.0 / STEPS;
                double lon1 = (step + 1) * Math.PI * 2.0 / STEPS;
                point(lat, lon0, radius, height, spin, cx, cy, half, a);
                point(lat, lon1, radius, height, spin, cx, cy, half, b);
                segment(ink, a, b, rgb, strength * 0.55, look);
            }
        }
        for (int meridian = 0; meridian < MERIDIANS; meridian++) {
            double lon = meridian * Math.PI * 2.0 / MERIDIANS;
            for (int step = 0; step < STEPS / 2; step++) {
                double lat0 = -Math.PI / 2.0 + step * Math.PI / (STEPS / 2);
                double lat1 = -Math.PI / 2.0 + (step + 1) * Math.PI / (STEPS / 2);
                point(lat0, lon, radius, height, spin, cx, cy, half, a);
                point(lat1, lon, radius, height, spin, cx, cy, half, b);
                segment(ink, a, b, rgb, strength * 0.4, look);
            }
        }
        // The bubble's edge as the eye sees it, brightest: the outline of the shell on the screen.
        double[] rim = rim(radius, height);
        double rx = rim[0] * half;
        double ry = rim[1] * half;
        for (int step = 0; step < STEPS * 2; step++) {
            double t0 = step * Math.PI / STEPS;
            double t1 = (step + 1) * Math.PI / STEPS;
            look.edge(ink, cx + Math.cos(t0) * rx, cy + Math.sin(t0) * ry, cx + Math.cos(t1) * rx,
                    cy + Math.sin(t1) * ry, rgb, strength * 0.8);
        }
    }

    private static void segment(HudInk ink, double[] a, double[] b, int rgb, double strength, HoloLook look) {
        // Nearer lines brighter; the far side of the bubble faint behind the model.
        double depth = 0.25 + 0.75 * (1.0 - (a[2] + b[2] + 2.0) / 4.0);
        look.edge(ink, a[0], a[1], b[0], b[1], rgb, strength * depth);
    }

    private static void point(double lat, double lon, double radius, double height, double spin, double cx,
            double cy, double half, double[] out) {
        double px = Math.cos(lat) * Math.cos(lon) * radius;
        double pz = Math.cos(lat) * Math.sin(lon) * radius;
        double py = Math.sin(lat) * height;
        double cos = Math.cos(spin);
        double sin = Math.sin(spin);
        double x = px * cos - pz * sin;
        double z = px * sin + pz * cos;
        double ty = py * Math.cos(TILT) - z * Math.sin(TILT);
        double tz = py * Math.sin(TILT) + z * Math.cos(TILT);
        out[0] = cx + x * half;
        out[1] = cy - ty * half;
        out[2] = Math.max(-1.0, Math.min(1.0, tz / Math.max(radius, height)));
    }
}
