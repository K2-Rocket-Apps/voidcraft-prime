package dev.voidcraft.client.transporter;

import java.util.ArrayList;
import java.util.List;

/**
 * The transport inhibitor's wall ripple (plan section 5.8, ADR-0152 Amendment 18): a faint hexagonal lattice on the
 * walls of the room a player stands in while a working inhibitor holds it, a ring of brightness moving outward from
 * the player. Blue for HOSTILE ONLY, red for LOCKDOWN. Pure: which room and which mode is the server's word, and
 * which walls are near is the client's own sight of them.
 */
public final class InhibitorRipple {

    /** The lattice's cell, metres across flats. */
    public static final double CELL = 0.5;

    /** How far from the player the ripple reaches, metres. */
    public static final double REACH = 7.0;

    /** How fast the ring moves out, metres a second. */
    public static final double SPEED = 2.0;

    /** One line of the lattice on a unit wall face, in its own u, v from 0 to 1. */
    public record Segment(double u0, double v0, double u1, double v1) {
    }

    private static final List<Segment> LATTICE = lattice();

    private InhibitorRipple() {
    }

    /** @return the hexagon edges that fall on a unit face, clipped to it */
    public static List<Segment> lattice() {
        if (LATTICE != null) {
            return LATTICE;
        }
        List<Segment> segments = new ArrayList<>();
        double radius = CELL / Math.sqrt(3.0);
        double width = CELL;
        double rowHeight = radius * 1.5;
        for (int row = -1; row * rowHeight <= 1.0 + radius; row++) {
            double offset = (row & 1) == 0 ? 0.0 : width / 2.0;
            for (int column = -1; column * width + offset <= 1.0 + width; column++) {
                double cu = column * width + offset;
                double cv = row * rowHeight;
                for (int side = 0; side < 6; side++) {
                    double a0 = Math.PI / 6 + side * Math.PI / 3;
                    double a1 = a0 + Math.PI / 3;
                    clip(segments, cu + Math.cos(a0) * radius, cv + Math.sin(a0) * radius,
                            cu + Math.cos(a1) * radius, cv + Math.sin(a1) * radius);
                }
            }
        }
        return List.copyOf(segments);
    }

    /**
     * The lattice's brightness at a wall point: faint everywhere, brighter on the ring moving out from the player,
     * nothing past {@link #REACH}.
     *
     * @param metres the point's distance from the player
     * @param seconds the clock
     * @param reducedMotion whether the viewer asked for reduced motion: no ring, the faint lattice only
     * @return 0 to 1
     */
    public static double strength(double metres, double seconds, boolean reducedMotion) {
        if (!(metres >= 0.0) || metres > REACH) {
            return 0.0;
        }
        double fade = 1.0 - metres / REACH;
        if (reducedMotion) {
            return 0.25 * fade;
        }
        double ring = (seconds * SPEED) % REACH;
        double near = Math.max(0.0, 1.0 - Math.abs(metres - ring) / 0.8);
        return (0.18 + 0.6 * near) * fade;
    }

    /**
     * @param lockdown whether the field is LOCKDOWN rather than HOSTILE ONLY
     * @param coloursSafe whether the colour-safe palette is asked for
     * @return the ripple's colour, 0xRRGGBB
     */
    public static int rgb(boolean lockdown, boolean coloursSafe) {
        if (lockdown) {
            return coloursSafe ? 0xE69F00 : 0xFF4433;
        }
        return coloursSafe ? 0x56B4E9 : 0x4FA8FF;
    }

    /** Keeps the part of a line inside the unit square (Liang-Barsky). */
    private static void clip(List<Segment> out, double u0, double v0, double u1, double v1) {
        double du = u1 - u0;
        double dv = v1 - v0;
        double[] p = {-du, du, -dv, dv};
        double[] q = {u0, 1.0 - u0, v0, 1.0 - v0};
        double t0 = 0.0;
        double t1 = 1.0;
        for (int i = 0; i < 4; i++) {
            if (p[i] == 0.0) {
                if (q[i] < 0.0) {
                    return;
                }
                continue;
            }
            double t = q[i] / p[i];
            if (p[i] < 0.0) {
                t0 = Math.max(t0, t);
            } else {
                t1 = Math.min(t1, t);
            }
            if (t0 > t1) {
                return;
            }
        }
        if (t1 - t0 < 1e-9) {
            return;
        }
        out.add(new Segment(u0 + t0 * du, v0 + t0 * dv, u0 + t1 * du, v0 + t1 * dv));
    }
}
