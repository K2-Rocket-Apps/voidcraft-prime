package dev.voidcraft.model.helm;

import dev.voidcraft.model.space.WorldPoint;
import java.util.Objects;
import java.util.Optional;

/**
 * One order to the Helm's autopilot: the mode, and the arguments that mode takes.
 *
 * <p>This is what a command carries, so it is validated here rather than trusted: a waypoint is a
 * finite world point inside the world a ship can reach, only {@link AutopilotMode#GOTO} names one,
 * and only {@link AutopilotMode#APPROACH} and {@link AutopilotMode#FOLLOW} name a standoff. The
 * target those two fly relative to is deliberately <i>not</i> here: it is the seat's own Helm
 * target, resolved on the server from the seat's own knowledge, so an order can never name a
 * contact somebody else holds.
 *
 * <p>{@link AutopilotMode#HOLD} names no point either. The point she holds is where she is when it
 * engages, read on the server from her own kinematics; an order carrying one would be a
 * {@code GOTO} under another name.
 *
 * @param mode what to fly
 * @param waypoint the world point to fly to, present exactly for {@code GOTO}
 * @param standoffMetres the distance to keep from the target, positive exactly for {@code APPROACH}
 *     and {@code FOLLOW}, zero otherwise
 * @param aspectDegrees where {@code APPROACH} and {@code FOLLOW} hold the target off her bow, degrees
 *     positive to port ({@link WaypointGeometry#facePointForAspect}): zero, the default, faces it;
 *     {@code +90} or {@code -90} presents a broadside (ADR-0087). Zero for every other mode.
 */
public record AutopilotOrder(
        AutopilotMode mode, Optional<WorldPoint> waypoint, double standoffMetres, double aspectDegrees) {

    /** How far east-west or north-south a waypoint may lie: the vanilla world border. */
    public static final double MAX_HORIZONTAL_METRES = 30_000_000.0;

    /** How far above or below the world origin a waypoint may lie. */
    public static final double MAX_VERTICAL_METRES = 20_000.0;

    /** The closest standoff an order may ask for: inside this, two hulls are touching. */
    public static final double MIN_STANDOFF_METRES = 10.0;

    /** The farthest standoff an order may ask for. */
    public static final double MAX_STANDOFF_METRES = 2_000.0;

    /**
     * The standoff a console key asks for, which has no way to type one: sixty metres, clear of the
     * Endeavour's own forty-metre hull with room to turn.
     */
    public static final double DEFAULT_STANDOFF_METRES = 60.0;

    /** The widest aspect an order may name: dead astern, either way round. */
    public static final double MAX_ASPECT_DEGREES = 180.0;

    /** Turn the autopilot off. */
    public static final AutopilotOrder OFF = new AutopilotOrder(AutopilotMode.OFF, Optional.empty(), 0.0);

    /** Hold position where she is. */
    public static final AutopilotOrder HOLD = new AutopilotOrder(AutopilotMode.HOLD, Optional.empty(), 0.0);

    public AutopilotOrder {
        Objects.requireNonNull(mode, "mode");
        Objects.requireNonNull(waypoint, "waypoint");
        if (mode == AutopilotMode.GOTO) {
            WorldPoint point = waypoint.orElseThrow(
                    () -> new IllegalArgumentException("a GOTO order must name a waypoint"));
            if (!Double.isFinite(point.x()) || !Double.isFinite(point.y()) || !Double.isFinite(point.z())) {
                throw new IllegalArgumentException("waypoint must be finite, got " + point);
            }
            if (Math.abs(point.x()) > MAX_HORIZONTAL_METRES || Math.abs(point.z()) > MAX_HORIZONTAL_METRES) {
                throw new IllegalArgumentException("waypoint must lie inside the world border, got " + point);
            }
            if (Math.abs(point.y()) > MAX_VERTICAL_METRES) {
                throw new IllegalArgumentException(
                        "waypoint height must be within " + MAX_VERTICAL_METRES + " m, got " + point.y());
            }
        } else if (waypoint.isPresent()) {
            throw new IllegalArgumentException("only a GOTO order names a waypoint, not " + mode);
        }
        if (mode.needsTarget()) {
            if (!Double.isFinite(standoffMetres)
                    || standoffMetres < MIN_STANDOFF_METRES
                    || standoffMetres > MAX_STANDOFF_METRES) {
                throw new IllegalArgumentException("standoff must be in [" + MIN_STANDOFF_METRES + ", "
                        + MAX_STANDOFF_METRES + "] m, got " + standoffMetres);
            }
        } else if (standoffMetres != 0.0) {
            throw new IllegalArgumentException("only APPROACH, FOLLOW and ORBIT name a standoff, not " + mode);
        }
        if (!Double.isFinite(aspectDegrees) || Math.abs(aspectDegrees) > MAX_ASPECT_DEGREES) {
            throw new IllegalArgumentException(
                    "aspect must be within " + MAX_ASPECT_DEGREES + " degrees of the bow, got " + aspectDegrees);
        }
        if (!mode.needsTarget() && aspectDegrees != 0.0) {
            throw new IllegalArgumentException(
                    "only APPROACH, FOLLOW and ORBIT hold a target at an aspect, not " + mode);
        }
    }

    /**
     * An order that faces its target, as every order did before ADR-0087.
     *
     * @param mode what to fly
     * @param waypoint the world point to fly to, present exactly for {@code GOTO}
     * @param standoffMetres the distance to keep from the target
     */
    public AutopilotOrder(AutopilotMode mode, Optional<WorldPoint> waypoint, double standoffMetres) {
        this(mode, waypoint, standoffMetres, 0.0);
    }

    /** Fly the planetary interception her accepted orbit entry solved (ADR-0181). */
    public static final AutopilotOrder INTERCEPT =
            new AutopilotOrder(AutopilotMode.INTERCEPT, Optional.empty(), 0.0);

    /** Keep going ahead on her heading and height (ADR-0091). */
    public static final AutopilotOrder CRUISE = new AutopilotOrder(AutopilotMode.CRUISE, Optional.empty(), 0.0);

    /**
     * Fly to a world waypoint and stop there.
     *
     * @param waypoint the world point
     * @return the order
     */
    public static AutopilotOrder goTo(WorldPoint waypoint) {
        return new AutopilotOrder(AutopilotMode.GOTO, Optional.of(Objects.requireNonNull(waypoint, "waypoint")), 0.0);
    }

    /**
     * Close on the Helm's target to a standoff and stop there.
     *
     * @param standoffMetres the distance to stop at
     * @return the order
     */
    public static AutopilotOrder approach(double standoffMetres) {
        return new AutopilotOrder(AutopilotMode.APPROACH, Optional.empty(), standoffMetres);
    }

    /**
     * Keep station at a standoff from the Helm's target as it moves.
     *
     * @param standoffMetres the distance to keep
     * @return the order
     */
    public static AutopilotOrder follow(double standoffMetres) {
        return new AutopilotOrder(AutopilotMode.FOLLOW, Optional.empty(), standoffMetres);
    }

    /**
     * Circle the Helm's target at a standoff, fast, holding it at a bearing off her bow (ADR-0093): the order
     * ENGAGE ALL gives so she fights on the move.
     *
     * @param standoffMetres the circle's radius
     * @param aspectDegrees where to hold the target, degrees off her bow, positive to port
     * @return the order
     */
    public static AutopilotOrder orbit(double standoffMetres, double aspectDegrees) {
        return new AutopilotOrder(AutopilotMode.ORBIT, Optional.empty(), standoffMetres, aspectDegrees);
    }

    /**
     * Keep station at a standoff from the Helm's target, holding it at a bearing off her bow: the
     * order ADR-0087's engagement automation gives to bring her broadside, or her bow, to bear.
     *
     * @param standoffMetres the distance to keep
     * @param aspectDegrees where to hold the target, degrees off her bow, positive to port
     * @return the order
     */
    public static AutopilotOrder follow(double standoffMetres, double aspectDegrees) {
        return new AutopilotOrder(AutopilotMode.FOLLOW, Optional.empty(), standoffMetres, aspectDegrees);
    }
}
