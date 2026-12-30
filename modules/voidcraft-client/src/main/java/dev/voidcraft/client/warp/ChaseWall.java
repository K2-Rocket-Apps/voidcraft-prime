package dev.voidcraft.client.warp;

import java.util.List;

/**
 * How big what holds a chased ship is drawn: her own bubble or tunnel to begin with, the Movie's one for all of them as
 * the others come up, and never so small that one of them sticks out of it. Pure.
 */
public final class ChaseWall {

    private ChaseWall() {
    }

    /**
     * One ship in it.
     *
     * @param middle her middle, metres on the chased ship's axes from hers
     * @param size her breadth, height and length
     * @param much how much of her it holds yet, 0 to 1
     */
    public record Held(double[] middle, double[] size, double much) {
    }

    /**
     * @param own the chased ship's own radii
     * @param shared the Movie's for all of them
     * @param come how far it has grown from the one to the other, 0 to 1
     * @param host the chased ship's breadth, height and length
     * @param guests those with her
     * @return the bubble's radii round her middle: across, up and along
     */
    public static double[] bubble(double[] own, double[] shared, double come, double[] host, List<Held> guests) {
        double[] r = new double[3];
        for (int a = 0; a < 3; a++) {
            r[a] = own[a] + (Math.max(own[a], shared[a]) - own[a]) * come;
        }
        double reach = corners(r, new double[3], host);
        for (Held g : guests) {
            reach = Math.max(reach, corners(r, g.middle(), g.size()) * g.much());
        }
        double k = Math.max(1, reach * 1.03);
        return new double[] {r[0] * k, r[1] * k, r[2] * k};
    }

    /**
     * @param own the tunnel's or the stream's own radius
     * @param shared the Movie's for all of them
     * @param come how far it has grown from the one to the other, 0 to 1
     * @param guests those with her
     * @return its radius round her middle
     */
    public static double round(double own, double shared, double come, List<Held> guests) {
        double r = own + (Math.max(own, shared) - own) * come;
        for (Held g : guests) {
            double out = Math.hypot(Math.abs(g.middle()[0]) + g.size()[0] / 2,
                    Math.abs(g.middle()[1]) + g.size()[1] / 2);
            r = Math.max(r, out * 1.08 * g.much());
        }
        return r;
    }

    /** How far out the farthest corner of a box is, in the bubble's radii. */
    private static double corners(double[] radii, double[] at, double[] size) {
        double sum = 0;
        for (int a = 0; a < 3; a++) {
            double d = (Math.abs(at[a]) + size[a] / 2) / radii[a];
            sum += d * d;
        }
        return Math.sqrt(sum);
    }
}
