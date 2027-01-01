package dev.voidcraft.domain.warp;

import dev.voidcraft.model.physics.Wrench;
import dev.voidcraft.model.ship.ShipKinematics;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.space.Rotation;
import dev.voidcraft.model.space.WorldVector;
import dev.voidcraft.model.warp.WarpHeading;

/**
 * One swing of a ship's bow onto her lane while her warp field charges: a smooth curve of heading against time, the
 * lean she takes into it, and the torque that flies her along it.
 *
 * <p>The curve is the least-jerk one: she eases into the swing and out of it, and it may begin while she is already
 * turning, so a new route part way through a swing carries on from the rate she has, and a cancelled warp brakes from
 * it. The turning force is her warp coils' field, not her thrusters, so a hull with no thrust left swings the same.
 *
 * <p>Headings are Minecraft's yaw in degrees, as {@link WarpHeading}'s are: a growing yaw is a turn to starboard.
 *
 * @param fromYaw her heading when the swing began
 * @param turn how far it swings her, signed, degrees
 * @param fromRate how fast she was already turning, degrees a second
 * @param startTick when it began
 * @param ticks how long it lasts
 * @param bank the most she leans into it, degrees
 * @param tilt how she is rolled and pitched as it begins, beyond that lean: eased out over the swing
 */
public record WarpTurn(double fromYaw, double turn, double fromRate, long startTick, int ticks, double bank,
        Rotation tilt) {

    /** Close enough to her lane to go, and slow enough, degrees and degrees a second. */
    public static final double LINED_UP_DEGREES = 1.0;
    static final double LINED_UP_RATE = 1.0;

    /** The shortest swing, ticks: any less snaps. */
    static final int SHORTEST_TICKS = 40;

    /** The longest an emergency warp's hard turn takes, ticks: within the three seconds of the spin-up. */
    public static final int HARD_TICKS = 50;

    /** How long she takes to stop turning when the warp is called off, ticks. */
    static final int BRAKE_TICKS = 24;

    /** Slow enough to let go of, about any axis, degrees a second, and the longest it is waited for, ticks. */
    static final double STOPPED_RATE = 0.3;
    static final int STOPPING_TICKS = 80;

    /** The rate at which she leans all the way, degrees a second: the middle of a half turn at the default pace. */
    static final double FULL_BANK_RATE = 22.5;

    private static final double SPRING = 5.0;
    private static final double DAMPING = 4.2;
    private static final double MOST_ACCELERATION = 4.0;

    public WarpTurn {
        if (!Double.isFinite(fromYaw) || !Double.isFinite(turn) || !Double.isFinite(fromRate)
                || !Double.isFinite(bank) || ticks < 1 || bank < 0 || tilt == null) {
            throw new IllegalArgumentException("a turn needs finite numbers and a length");
        }
    }

    /**
     * A swing onto a heading, the short way round.
     *
     * @param yaw her heading now
     * @param rate her turning rate now, degrees a second
     * @param lane the heading she must take
     * @param tick now
     * @param ticks how long to take
     * @param bank the most to lean
     * @return the swing
     */
    public static WarpTurn onto(double yaw, double rate, double lane, long tick, int ticks, double bank) {
        return new WarpTurn(yaw, WarpHeading.turnDegrees(yaw, lane), rate, tick, Math.max(1, ticks), bank,
                Rotation.IDENTITY);
    }

    /** @return the swing that stops her turning, wherever that leaves her pointing */
    public static WarpTurn braking(double yaw, double rate, long tick, double bank) {
        return new WarpTurn(yaw, rate * BRAKE_TICKS / 20.0 * 0.5, rate, tick, BRAKE_TICKS, bank,
                Rotation.IDENTITY);
    }

    /**
     * The same swing for a hull that is not level: she is brought level over the whole of it. Without this the field
     * would throw a ship on her side upright in two seconds, however gentle the turn.
     *
     * @param attitude how she lies as it begins
     * @return the swing
     */
    public WarpTurn levelling(Rotation attitude) {
        return tilted(times(inverse(attitudeAt(startTick)), attitude));
    }

    /** @return the same swing, with this much tilt still to ease out */
    public WarpTurn tilted(Rotation left) {
        return new WarpTurn(fromYaw, turn, fromRate, startTick, ticks, bank, left);
    }

    /** @return the tilt she should still have, beyond her lean */
    public Rotation tiltAt(long tick) {
        double s = along(tick);
        double left = 1 - s * s * s * (10 - s * (15 - 6 * s));
        double sign = tilt.w() < 0 ? -1 : 1;
        double sine = Math.sqrt(tilt.x() * tilt.x() + tilt.y() * tilt.y() + tilt.z() * tilt.z());
        if (left <= 0 || sine < 1e-9) {
            return Rotation.IDENTITY;
        }
        double angle = 2 * Math.atan2(sine, Math.abs(tilt.w()));
        return Rotation.ofAxisAngle(sign * tilt.x() / sine, sign * tilt.y() / sine, sign * tilt.z() / sine,
                angle * left);
    }

    /** @return how far from level a hull lies, degrees, whichever way she points */
    public static double tiltDegrees(Rotation attitude) {
        return WarpHeading.tiltDegrees(attitude);
    }

    /**
     * How long to take over a swing: a half turn takes {@code halfTurnSeconds} and a smaller one less, as if she were
     * pushed equally hard, and never longer than the charge has left, so a short charge turns her faster.
     *
     * @param turn how far, degrees
     * @param halfTurnSeconds the pace
     * @param chargeTicksLeft how long until her field is full
     * @return the ticks to take
     */
    public static int ticksFor(double turn, double halfTurnSeconds, long chargeTicksLeft) {
        double easy = halfTurnSeconds * 20.0 * Math.sqrt(Math.min(180.0, Math.abs(turn)) / 180.0);
        double least = Math.max(SHORTEST_TICKS, HARD_TICKS * 1.6 * Math.sqrt(Math.min(180.0, Math.abs(turn)) / 180.0));
        return (int) Math.round(Math.max(least, Math.min(easy, chargeTicksLeft * 0.9)));
    }

    /** @return the heading the swing ends on, degrees in (-180, 180] */
    public double lane() {
        return WarpHeading.turnDegrees(0, fromYaw + turn);
    }

    /** @return whether the curve has run out */
    public boolean over(long tick) {
        return tick - startTick >= ticks;
    }

    /**
     * Whether a swing that stops her can let go of her: the curve has run out and so has her own turning, which lags
     * it. Let go sooner, she would drift on round with nothing holding her.
     *
     * @param now her motion
     * @param tick this tick
     * @return whether to let go
     */
    public boolean stopped(ShipKinematics now, long tick) {
        return over(tick) && (Math.toDegrees(now.angularVelocityRadiansPerSecond().length()) <= STOPPED_RATE
                || tick - startTick >= ticks + STOPPING_TICKS);
    }

    /** @return the ticks it still has to run */
    public int left(long tick) {
        return (int) Math.max(0, startTick + ticks - tick);
    }

    /** @return the heading she should have, degrees, not wrapped */
    public double yawAt(long tick) {
        double s = along(tick);
        double v = fromRate * seconds();
        return fromYaw + v * s + s * s * s * ((10 * turn - 6 * v) + s * ((8 * v - 15 * turn) + s * (6 * turn - 3 * v)));
    }

    /** @return the rate she should turn at, degrees a second */
    public double rateAt(long tick) {
        double s = along(tick);
        double v = fromRate * seconds();
        return (v + s * s * (3 * (10 * turn - 6 * v) + s * (4 * (8 * v - 15 * turn) + s * 5 * (6 * turn - 3 * v))))
                / seconds();
    }

    /** @return how fast that rate should change, degrees a second squared */
    public double accelerationAt(long tick) {
        double s = along(tick);
        double v = fromRate * seconds();
        return s * (6 * (10 * turn - 6 * v) + s * (12 * (8 * v - 15 * turn) + s * 20 * (6 * turn - 3 * v)))
                / (seconds() * seconds());
    }

    /** @return her lean, degrees: positive puts her starboard side down, into a turn to starboard */
    public double bankAt(long tick) {
        return bank * Math.max(-1, Math.min(1, rateAt(tick) / FULL_BANK_RATE));
    }

    /** @return the attitude she should have */
    public Rotation attitudeAt(long tick) {
        Rotation heading = Rotation.ofAxisAngle(0, 1, 0, -Math.toRadians(yawAt(tick)));
        Rotation lean = Rotation.ofAxisAngle(0, 0, 1, Math.toRadians(bankAt(tick)));
        return times(times(heading, lean), tiltAt(tick));
    }

    /**
     * The turning force that flies her along the curve this tick.
     *
     * @param now her motion as the physics last reported it
     * @param tick this tick
     * @return a torque alone, on her own axes
     */
    public Wrench torque(ShipKinematics now, long tick) {
        Rotation is = now.frame().rotation();
        Rotation error = times(inverse(is), attitudeAt(tick));
        double sign = error.w() < 0 ? -2.0 : 2.0;
        ModelVector spin = is.unrotate(now.angularVelocityRadiansPerSecond());
        ModelVector swing = is.unrotate(new WorldVector(0, -Math.toRadians(rateAt(tick)), 0));
        ModelVector push = is.unrotate(new WorldVector(0, -Math.toRadians(accelerationAt(tick)), 0));
        double lean = Math.abs(rateAt(tick)) < FULL_BANK_RATE
                ? Math.toRadians(bank * accelerationAt(tick) / FULL_BANK_RATE) : 0;
        ModelVector wanted = push
                .plus(new ModelVector(error.x(), error.y(), error.z()).scaled(sign * SPRING))
                .plus(swing.plus(new ModelVector(0, 0, lean)).plus(spin.scaled(-1)).scaled(DAMPING));
        double size = wanted.length();
        if (size > MOST_ACCELERATION) {
            wanted = wanted.scaled(MOST_ACCELERATION / size);
        }
        return new Wrench(ModelVector.ZERO, now.momentOfInertia().times(wanted));
    }

    /**
     * @param now her motion
     * @param lane the heading she must take, degrees
     * @return whether she points down her lane and has stopped turning
     */
    public static boolean linedUp(ShipKinematics now, double lane) {
        return Math.abs(WarpHeading.turnDegrees(WarpHeading.yawDegrees(now.frame().rotation()), lane))
                <= LINED_UP_DEGREES && tiltDegrees(now.frame().rotation()) <= LINED_UP_DEGREES
                && Math.toDegrees(now.angularVelocityRadiansPerSecond().length()) <= LINED_UP_RATE;
    }

    /** @return how fast her heading is changing, degrees a second, positive to starboard */
    public static double yawRate(ShipKinematics now) {
        return -Math.toDegrees(now.angularVelocityRadiansPerSecond().y());
    }

    private double seconds() {
        return ticks / 20.0;
    }

    private double along(long tick) {
        return Math.max(0.0, Math.min(1.0, (tick - startTick) / (double) ticks));
    }

    private static Rotation inverse(Rotation r) {
        return new Rotation(-r.x(), -r.y(), -r.z(), r.w());
    }

    private static Rotation times(Rotation a, Rotation b) {
        return Rotation.normalized(a.w() * b.x() + a.x() * b.w() + a.y() * b.z() - a.z() * b.y(),
                a.w() * b.y() - a.x() * b.z() + a.y() * b.w() + a.z() * b.x(),
                a.w() * b.z() + a.x() * b.y() - a.y() * b.x() + a.z() * b.w(),
                a.w() * b.w() - a.x() * b.x() - a.y() * b.y() - a.z() * b.z());
    }
}
