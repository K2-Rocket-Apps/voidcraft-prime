package dev.voidcraft.adapter.fabric.client.seat.holo;

import dev.voidcraft.client.hud.SilhouetteOutline;

/**
 * The target glass's hologram once the contact's own shell was disclosed (ADR-0133, milestone M-E, T2): its real
 * exterior outline, turning, in place of {@link TargetHologram}'s class shape. Drawn the way the class shape is, with
 * the same tilt and depth shading, so the swap reads as the scan resolving rather than as a different display. No
 * orientation is disclosed, so it turns about its own vertical like the class shape and points nowhere in particular.
 */
final class SilhouetteHologram {

    private static final double TILT = Math.toRadians(24.0);

    private SilhouetteHologram() {
    }

    /**
     * @param ink the pen, in a line batch
     * @param cx the centre, GUI pixels
     * @param cy the centre
     * @param halfLength half the shell's longest side on the screen, GUI pixels
     * @param spin the turn about the vertical, radians
     * @param rgb the relation's colour
     * @param strength how bright
     * @param outline the shell's outline
     */
    static void draw(HudInk ink, double cx, double cy, double halfLength, double spin, int rgb, double strength,
            SilhouetteOutline outline) {
        draw(ink, cx, cy, halfLength, spin, rgb, strength, outline, HoloLook.PLAIN);
    }

    /**
     * As {@link #draw(HudInk, double, double, double, double, int, double, SilhouetteOutline)}, lit by a look: the
     * Target page's assembling, swept and glowing projection (ADR-0134 Amendment 1).
     *
     * @param look how the edges are lit
     */
    static void draw(HudInk ink, double cx, double cy, double halfLength, double spin, int rgb, double strength,
            SilhouetteOutline outline, HoloLook look) {
        double cos = Math.cos(spin);
        double sin = Math.sin(spin);
        double tiltCos = Math.cos(TILT);
        double tiltSin = Math.sin(TILT);
        double[] a = new double[3];
        double[] b = new double[3];
        for (int edge = 0; edge < outline.edges(); edge++) {
            project(outline, edge, 0, cos, sin, tiltCos, tiltSin, cx, cy, halfLength, a);
            project(outline, edge, 1, cos, sin, tiltCos, tiltSin, cx, cy, halfLength, b);
            double depth = 0.55 + 0.45 * (1.0 - (a[2] + b[2] + 2.0) / 4.0);
            look.edge(ink, a[0], a[1], b[0], b[1], rgb, strength * depth);
        }
    }

    /**
     * How far the outline reaches from its own vertical axis and from its own middle height, in its units (half its
     * longest side), so a screen can size it, and anything round it, to fit while it turns.
     *
     * @param outline the shell's outline
     * @return {@code {radius about the vertical, half height}}
     */
    static double[] reach(SilhouetteOutline outline) {
        double radius = 0.0;
        double height = 0.0;
        for (int edge = 0; edge < outline.edges(); edge++) {
            for (int end = 0; end < 2; end++) {
                radius = Math.max(radius, Math.hypot(outline.at(edge, end, 0), outline.at(edge, end, 2)));
                height = Math.max(height, Math.abs(outline.at(edge, end, 1)));
            }
        }
        return new double[] {radius, height};
    }

    private static void project(SilhouetteOutline outline, int edge, int end, double cos, double sin, double tiltCos,
            double tiltSin, double cx, double cy, double halfLength, double[] out) {
        double px = outline.at(edge, end, 0);
        double py = outline.at(edge, end, 1);
        double pz = outline.at(edge, end, 2);
        double x = px * cos - pz * sin;
        double z = px * sin + pz * cos;
        double ty = py * tiltCos - z * tiltSin;
        double tz = py * tiltSin + z * tiltCos;
        out[0] = cx + x * halfLength;
        out[1] = cy - ty * halfLength;
        out[2] = tz;
    }
}
