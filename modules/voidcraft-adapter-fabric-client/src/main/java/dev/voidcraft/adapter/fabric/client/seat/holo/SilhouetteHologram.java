package dev.voidcraft.adapter.fabric.client.seat.holo;

import dev.voidcraft.client.hud.SilhouetteOutline;

/**
 * The target glass's hologram once the contact's own shell was disclosed (ADR-0130, milestone M-E, T2): its real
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
            ink.line(a[0], a[1], b[0], b[1], rgb, strength * depth);
        }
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
