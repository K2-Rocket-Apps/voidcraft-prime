package dev.voidcraft.adapter.fabric.client.projectile;

import dev.voidcraft.model.shield.ShieldHitSource;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.List;
import org.joml.Vector3d;

/**
 * The torpedoes and missiles that broke a shield and struck the hull behind it with what they had left (ADR-0108
 * Amendment 2), as {@link PunchThroughRenderer} shows them: a jet of the warhead's fire through the hole, and a burst
 * where it meets the plating. The server says that it happened, where, and how much was left; nothing here decides it.
 *
 * <p>Free of Minecraft; one thread only.
 */
public final class PunchThroughs {

    /** The most shown at once; the oldest gives way. */
    static final int MOST = 8;
    /** How long one is seen, seconds: the torn plating glows longest. */
    static final double SECONDS = 4.0;
    /** How long after the jet has met the hull some of it is still seen, seconds. */
    private static final double JET_SECONDS = 0.6;
    /** How fast the jet flies, metres a second, and the least and most time it may take. */
    private static final double FAST = 900.0;
    private static final double LEAST = 0.05;
    private static final double MOST_TRAVEL = 0.22;

    private final Deque<Punch> punches = new ArrayDeque<>();

    /**
     * One of them, in the struck ship's own space.
     *
     * @param ship the struck ship
     * @param strike where the round met the shield
     * @param hull where what was left of it met the hull
     * @param share how much of its power was left, more than 0, at most 1
     * @param source a torpedo or a missile
     * @param seed sets its fire apart from the next one's, 0 to 1
     * @param start when it was told of, seconds
     */
    record Punch(long ship, Vector3d strike, Vector3d hull, double share, ShieldHitSource source, float seed,
            double start) {

        Punch {
            strike = new Vector3d(strike);
            hull = new Vector3d(hull);
        }

        @Override
        public Vector3d strike() {
            return new Vector3d(strike);
        }

        @Override
        public Vector3d hull() {
            return new Vector3d(hull);
        }

        /** @return how long the jet takes to the hull, seconds: at once to a small ship's, a moment to a giant's */
        double travel() {
            return Math.max(LEAST, Math.min(MOST_TRAVEL, strike.distance(hull) / FAST));
        }

        /** @return how far the burst reaches, metres */
        double reach() {
            return (source == ShieldHitSource.MISSILE ? 0.7 : 1.0) * (1.3 + 4.4 * Math.sqrt(share));
        }

        /** @return the jet's half width, metres */
        double width() {
            return Math.max(0.35, 0.2 * reach());
        }

        boolean jet(double now) {
            return now - start < travel() + JET_SECONDS;
        }

        boolean bursts(double now) {
            return now - start > travel();
        }

        /** @return whether there is fire and smoke to draw: torpedo_punch.fsh has put it out after that long */
        boolean burns(double now) {
            return bursts(now) && now - start - travel() < 1.9 + 1.2 * share;
        }
    }

    /**
     * What was left of a round has struck a hull through the shield it broke.
     *
     * @param ship the struck ship
     * @param strike where the round met the shield, in her space
     * @param hull where the rest met the hull, in her space
     * @param share how much of the round's power was left, 0 to 1
     * @param source what the round was
     * @param id any number that sets this one apart
     * @param now the clock, seconds
     */
    public void accept(long ship, Vector3d strike, Vector3d hull, double share, ShieldHitSource source, long id,
            double now) {
        if (!strike.isFinite() || !hull.isFinite() || !(share > 0.0)) {
            return;
        }
        Vector3d to = strike.distance(hull) < 0.5 ? new Vector3d(strike).add(0.0, -0.5, 0.0) : hull;
        punches.addLast(new Punch(ship, strike, to, Math.min(1.0, share), source,
                (float) (Math.floorMod(id * 37L, 97L) / 97.0), now));
        while (punches.size() > MOST) {
            punches.removeFirst();
        }
    }

    /** @return those still to be seen, the oldest first */
    List<Punch> live(double now) {
        punches.removeIf(punch -> now - punch.start() > SECONDS || now < punch.start() - 1.0);
        return List.copyOf(punches);
    }

    public void clear() {
        punches.clear();
    }
}
