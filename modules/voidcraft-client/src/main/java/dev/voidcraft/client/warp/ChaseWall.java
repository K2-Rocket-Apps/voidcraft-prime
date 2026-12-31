package dev.voidcraft.client.warp;

import java.util.List;

/**
 * How big what holds a chased ship is drawn: her own bubble or tunnel to begin with, the Movie's one for all of them as
 * the others come up, and never so small that one of them sticks out of it. Pure.
 *
 * <p>A big ship's own is the wider of the two: a tunnel of 760 m round one of 400, where the Movie has whoever runs her
 * down come through a wall 120 m from her. So hers draws in to it before they are there, and what they break is where
 * they go through.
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
            r[a] = own[a] + (shared[a] - own[a]) * come;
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
     * @param host the chased ship's breadth, height and length
     * @param guests those with her
     * @return its radius round her middle
     */
    public static double round(double own, double shared, double come, double[] host, List<Held> guests) {
        double r = Math.max(own + (shared - own) * come, out(new Held(new double[3], host, 1)));
        for (Held g : guests) {
            r = Math.max(r, out(g) * g.much());
        }
        return r;
    }

    /**
     * How much wider the bubble is staged for those who are in it before the next one comes, so that the wall she meets
     * is the one that is drawn, and stands still.
     *
     * @param radii the Movie's bubble for her who comes
     * @param in those already in it
     * @return 1 when they all fit
     */
    public static double room(double[] radii, List<Held> in) {
        double reach = 0;
        for (Held g : in) {
            reach = Math.max(reach, corners(radii, g.middle(), g.size()));
        }
        return Math.max(1, reach * 1.03);
    }

    /** As above, for a tunnel or a stream, which has to hold the chased ship herself as well. */
    public static double room(double round, double[] host, List<Held> in) {
        double r = Math.max(round, out(new Held(new double[3], host, 1)));
        for (Held g : in) {
            r = Math.max(r, out(g));
        }
        return r / round;
    }

    /**
     * That room in steps, held to until it is too small or far too big, so that a ship who sways in her place does not
     * have the whole chase laid anew.
     *
     * @param was the room there was
     * @param room the room there has to be
     * @return the room there is
     */
    public static double steady(double was, double room) {
        double step = Math.ceil(room * 20 - 1e-6) / 20;
        return was >= room && was - step < 0.099 && was > 1 ? was : step;
    }

    /** How far from the middle of the lane the wall has to be for one of them. */
    private static double out(Held g) {
        return Math.hypot(Math.abs(g.middle()[0]) + g.size()[0] / 2, Math.abs(g.middle()[1]) + g.size()[1] / 2) * 1.08;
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
