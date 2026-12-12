package dev.voidcraft.domain.gravity;

import dev.voidcraft.model.component.ComponentGrade;
import dev.voidcraft.model.component.ComponentHealth;
import dev.voidcraft.model.gravity.DamperRatings;
import java.util.Objects;

/**
 * One gravity generator's inertial damper as its hardware stands (Issue #682, ADR-0079 Amendment 2). Pure: no clock,
 * no registry.
 *
 * <p>A damper's capacity is its class's rating ({@link DamperRatings}) scaled by the fraction of its demand the
 * power solve served it and by its health fraction. An unpowered or destroyed generator has none, exactly as it
 * already holds nobody. A sustained acceleration within the rating is held entirely ({@link #holds}); a pulse spends
 * headroom, and what it asks beyond the headroom reaches the crew. The pulse also draws a transient from the network; what the network does not serve of
 * that transient is not absorbed. No absorption is free.
 *
 * @param acceleration the acceleration it takes off its crew now, m/s^2
 * @param pulse the pulse capacity it has now when full, m/s
 */
public record DamperCapacity(double acceleration, double pulse) {

    /** No damper at all: an unpowered, destroyed or missing generator. */
    public static final DamperCapacity NONE = new DamperCapacity(0.0, 0.0);

    public DamperCapacity {
        if (!(acceleration >= 0.0) || !(pulse >= 0.0)) {
            throw new IllegalArgumentException("a damper's capacity must not be negative");
        }
    }

    /**
     * @param grade the generator's class
     * @param served the fraction of its demand the power solve served, 0 to 1
     * @param health its health
     * @param ratings the configured ratings
     * @return its capacity now
     */
    public static DamperCapacity of(ComponentGrade grade, double served, ComponentHealth health,
            DamperRatings ratings) {
        Objects.requireNonNull(health, "health");
        Objects.requireNonNull(ratings, "ratings");
        double scale = clamp(served) * healthFraction(health);
        if (scale <= 0.0) {
            return NONE;
        }
        return new DamperCapacity(ratings.accelerationOf(grade) * scale, ratings.pulseOf(grade) * scale);
    }

    /**
     * @param health a component's health
     * @return its current health over its maximum, 0 to 1
     */
    public static double healthFraction(ComponentHealth health) {
        return health.maximum() <= 0 ? 0.0 : clamp(health.current() / (double) health.maximum());
    }

    /** @return whether it takes anything off its crew */
    public boolean any() {
        return acceleration > 0.0 && pulse > 0.0;
    }

    /**
     * Whether a sustained acceleration, a manoeuvre rather than a pulse, is taken off the crew entirely.
     *
     * @param sustained the acceleration, m/s^2
     * @return true when it is within the rating
     */
    public boolean holds(double sustained) {
        return any() && sustained <= acceleration;
    }

    /**
     * What one pulse does against this damper with a given headroom.
     *
     * @param pulse the pulse's velocity change, m/s, not negative
     * @param peak its peak acceleration, m/s^2, not negative
     * @param headroom the headroom left, m/s, from 0 to {@link #pulse()}
     * @param transientServed the fraction of the pulse's power transient the network served, 0 to 1
     * @return what was absorbed and what reached the crew
     */
    public Absorption absorb(double pulse, double peak, double headroom, double transientServed) {
        if (!(pulse >= 0.0) || !(peak >= 0.0)) {
            throw new IllegalArgumentException("a pulse must not be negative");
        }
        double left = Math.min(Math.max(0.0, headroom), this.pulse);
        if (!any() || pulse == 0.0) {
            return new Absorption(0.0, pulse, peak, left);
        }
        // A pulse is a spike: the headroom takes it whatever its peak. The acceleration rating is what a damper holds
        // without end, a manoeuvre ({@link #holds}); scaling a pulse by it would make every crash, whose peak over a
        // physics step is a thousand m/s^2, all but undamped, and the pulse capacity meaningless.
        double absorbed = Math.min(pulse, left) * clamp(transientServed);
        double felt = pulse - absorbed;
        double feltPeak = peak * (felt / pulse);
        return new Absorption(absorbed, felt, feltPeak, left - absorbed);
    }

    /**
     * Headroom after time under power.
     *
     * @param headroom the headroom now, m/s
     * @param seconds the time, at least 0
     * @param recoveryPermillePerSecond the configured rate
     * @return the headroom then, never above {@link #pulse()}
     */
    public double recover(double headroom, double seconds, int recoveryPermillePerSecond) {
        if (!any()) {
            return 0.0;
        }
        double gain = pulse * recoveryPermillePerSecond / 1000.0 * Math.max(0.0, seconds);
        return Math.min(pulse, Math.max(0.0, headroom) + gain);
    }

    private static double clamp(double value) {
        return Double.isNaN(value) ? 0.0 : Math.max(0.0, Math.min(1.0, value));
    }

    /**
     * One pulse's outcome.
     *
     * @param absorbed the velocity change the damper took, m/s
     * @param felt the velocity change the crew feel, m/s
     * @param feltPeak the peak acceleration the crew feel, m/s^2
     * @param headroomAfter the headroom left, m/s
     */
    public record Absorption(double absorbed, double felt, double feltPeak, double headroomAfter) {

        /** @return whether the crew feel nothing */
        public boolean none() {
            return felt <= 0.0;
        }
    }
}
