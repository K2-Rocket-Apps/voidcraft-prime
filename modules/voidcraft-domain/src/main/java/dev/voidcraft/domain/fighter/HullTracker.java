package dev.voidcraft.domain.fighter;

import dev.voidcraft.model.fighter.FighterCraft;
import dev.voidcraft.model.fighter.FighterMath;
import dev.voidcraft.model.physics.Wrench;
import dev.voidcraft.model.ship.ShipKinematics;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.space.Rotation;
import dev.voidcraft.model.space.WorldVector;
import java.util.ArrayDeque;
import java.util.Deque;

/**
 * Keeps a real hull on the flight a {@link FighterCraft} flies: each tick it answers with the one-time impulse that
 * gives her the craft's velocity and spin, and takes out what the last ones missed.
 *
 * <p>What the server measures is a few physics steps old, so a measurement is compared with the nearest of the last
 * few velocities she was given, not with the newest: a hull that does as she is told is never "corrected" for being
 * seen late. When she is far from all of them something hit her, and the craft takes up what was measured.
 */
public final class HullTracker {

    /** Share of an unexplained velocity taken out each tick. */
    private static final double VELOCITY_GAIN = 0.3;
    /** Share of an attitude error turned out each second. */
    private static final double ATTITUDE_GAIN = 4;
    /** A velocity this far from every one she was given is a collision, metres a second. */
    private static final double KNOCKED = 30;
    private static final int REMEMBERED = 5;

    private record Told(WorldVector velocity, WorldVector spin, Rotation attitude) {
    }

    private final Deque<Told> told = new ArrayDeque<>();
    private double missed;
    private double turnedOff;

    /** Forgets what she was told, when she was flown by something else in between. */
    public void reset() {
        told.clear();
    }

    /** @return the last unexplained velocity, metres a second */
    public double missed() {
        return missed;
    }

    /** @return the last unexplained attitude, radians */
    public double turnedOff() {
        return turnedOff;
    }

    /**
     * Before the craft is flown: takes up the hull as she is when there is nothing to compare her with, or when she
     * was knocked.
     *
     * @param hull the hull as measured
     * @param craft her craft
     */
    public void observe(ShipKinematics hull, FighterCraft craft) {
        WorldVector v = hull.linearVelocityMetresPerSecond();
        boolean fresh = told.isEmpty();
        if (fresh || nearest(v) > KNOCKED) {
            craft.velocity(v);
            if (fresh) {
                craft.attitude(hull.frame().rotation(), ModelVector.ZERO);
            }
            told.clear();
            remember(new Told(v, hull.angularVelocityRadiansPerSecond(), hull.frame().rotation()));
        }
    }

    /**
     * After the craft was flown one tick.
     *
     * @param hull the hull as measured
     * @param craft her craft, flown
     * @return the impulse and angular impulse on her model axes, about her centre of mass
     */
    public Wrench follow(ShipKinematics hull, FighterCraft craft) {
        Told last = told.getLast();
        WorldVector v = hull.linearVelocityMetresPerSecond();
        WorldVector w = hull.angularVelocityRadiansPerSecond();
        Rotation at = hull.frame().rotation();
        WorldVector slow = null;
        WorldVector off = null;
        WorldVector turn = null;
        for (Told one : told) {
            WorldVector a = one.velocity().minus(v);
            WorldVector b = one.spin().minus(w);
            WorldVector c = at.rotate(FighterMath.error(at, one.attitude()));
            slow = slow == null || a.length() < slow.length() ? a : slow;
            off = off == null || b.length() < off.length() ? b : off;
            turn = turn == null || c.length() < turn.length() ? c : turn;
        }
        missed = slow.length();
        turnedOff = turn.length();
        WorldVector spin = craft.attitude().rotate(craft.spin());
        WorldVector dv = craft.velocity().minus(last.velocity()).plus(slow.scaled(VELOCITY_GAIN));
        // The turn that is missing is added to her spin for one tick and taken back by the next comparison.
        WorldVector commanded = spin.plus(turn.scaled(ATTITUDE_GAIN));
        WorldVector dw = commanded.minus(last.spin()).plus(off.scaled(VELOCITY_GAIN));
        remember(new Told(craft.velocity(), commanded, craft.attitude()));
        // By the time it acts she points as she was last told to, a little past where she was measured.
        Rotation body = last.attitude();
        return new Wrench(body.unrotate(dv).scaled(hull.mass().massKg()),
                hull.momentOfInertia().times(body.unrotate(dw)));
    }

    private double nearest(WorldVector v) {
        return told.stream().mapToDouble(one -> one.velocity().minus(v).length()).min().orElse(0);
    }

    private void remember(Told one) {
        told.addLast(one);
        while (told.size() > REMEMBERED) {
            told.removeFirst();
        }
    }
}
