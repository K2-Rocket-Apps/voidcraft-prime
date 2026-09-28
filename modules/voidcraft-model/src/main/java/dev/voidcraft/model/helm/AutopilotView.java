package dev.voidcraft.model.helm;

import dev.voidcraft.model.space.WorldPoint;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalDouble;

/**
 * One ship's autopilot as the Helm console, {@code inspect flight} and the tests read it: what it
 * was told, how it is getting on, and — once it has stopped — why.
 *
 * @param mode what it is flying; {@link AutopilotMode#OFF} when disengaged
 * @param status how it is getting on
 * @param destination the world point it is flying her position to this tick: the waypoint, the
 *     held point, or the standoff point; empty when off or before its first step
 * @param distanceMetres her distance to {@code destination}
 * @param bearingDegrees the compass bearing of {@code destination} from her, in the Helm's heading
 *     convention, empty when it is straight above or below her
 * @param etaSeconds the time to {@code destination} at her current closing speed, empty when she is
 *     not closing on it
 * @param target the seat and contact an {@code APPROACH} or {@code FOLLOW} flies relative to
 * @param standoffMetres the standoff an {@code APPROACH} or {@code FOLLOW} keeps, zero otherwise
 * @param lastRelease why the last engagement ended, empty if none has
 * @param brakingMetresPerSecondSquared the deceleration the last step's braking curve planned on,
 *     from what her working thrusters could push against her motion; zero when off
 */
public record AutopilotView(
        AutopilotMode mode,
        AutopilotStatus status,
        Optional<WorldPoint> destination,
        OptionalDouble distanceMetres,
        OptionalDouble bearingDegrees,
        OptionalDouble etaSeconds,
        Optional<AutopilotTarget> target,
        double standoffMetres,
        Optional<AutopilotRelease> lastRelease,
        double brakingMetresPerSecondSquared) {

    /** Never engaged. */
    public static final AutopilotView NEVER = off(Optional.empty());

    public AutopilotView {
        Objects.requireNonNull(mode, "mode");
        Objects.requireNonNull(status, "status");
        Objects.requireNonNull(destination, "destination");
        Objects.requireNonNull(distanceMetres, "distanceMetres");
        Objects.requireNonNull(bearingDegrees, "bearingDegrees");
        Objects.requireNonNull(etaSeconds, "etaSeconds");
        Objects.requireNonNull(target, "target");
        Objects.requireNonNull(lastRelease, "lastRelease");
        if ((mode == AutopilotMode.OFF) != (status == AutopilotStatus.OFF)) {
            throw new IllegalArgumentException("an autopilot is OFF exactly when its status is, got "
                    + mode + " " + status);
        }
    }

    /**
     * A disengaged autopilot.
     *
     * @param lastRelease why it was last released
     * @return the view
     */
    public static AutopilotView off(Optional<AutopilotRelease> lastRelease) {
        return new AutopilotView(AutopilotMode.OFF, AutopilotStatus.OFF, Optional.empty(), OptionalDouble.empty(),
                OptionalDouble.empty(), OptionalDouble.empty(), Optional.empty(), 0.0, lastRelease, 0.0);
    }

    /**
     * Whether it is flying the ship.
     *
     * @return true unless {@link AutopilotMode#OFF}
     */
    public boolean engaged() {
        return mode != AutopilotMode.OFF;
    }
}
