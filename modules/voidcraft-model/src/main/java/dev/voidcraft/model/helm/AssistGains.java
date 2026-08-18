package dev.voidcraft.model.helm;

/**
 * Bounded, configurable controller gains. Units are SI on ship axes.
 *
 * <p>These size the <i>ask</i>. The allocator still meets only what remaining actuators can
 * produce; a gain that asks for more than the envelope yields a visible residual, never magic
 * torque. Every field is finite and non-negative; stick scales may be zero (a locked stick) but
 * damping and heading gains of zero are a configured off, not a NaN trap.
 *
 * @param stickLinearMetresPerSecondSquared scale from a unit translation stick to linear accel
 * @param stickAngularRadiansPerSecondSquared scale from a unit rotation stick to angular accel
 * @param dampingLinearPerSecond linear velocity gain, 1/s
 * @param dampingAngularPerSecond angular velocity gain, 1/s
 * @param headingProportionalPerSecondSquared heading angle gain, 1/s²
 * @param headingDerivativePerSecond heading rate gain, 1/s
 * @param velocityProportionalPerSecond velocity-error gain, 1/s
 */
public record AssistGains(
        double stickLinearMetresPerSecondSquared,
        double stickAngularRadiansPerSecondSquared,
        double dampingLinearPerSecond,
        double dampingAngularPerSecond,
        double headingProportionalPerSecondSquared,
        double headingDerivativePerSecond,
        double velocityProportionalPerSecond) {

    /**
     * The weight a ship has to out-push before it can leave the ground, in m/s².
     *
     * <p>Minecraft's own gravity, which Valkyrien Skies integrates a ship under. It is stated here
     * because it is the floor {@link #STANDARD}'s linear stick has to clear to mean anything: a
     * full-deflection translation demand below it cannot lift a hull, cannot hold a hover, and —
     * as ADR-0011 measured — cannot break a landed hull's contact with the ground either.
     */
    public static final double GRAVITY_METRES_PER_SECOND_SQUARED = 10.0;

    /**
     * Playable defaults for a patrol-sized hull: 20 m/s² stick, 0.4 rad/s² stick, modest damping.
     *
     * <p>Not a handling stat. A damaged ship with these gains saturates sooner; an intact one
     * does not get extra authority from them.
     *
     * <p><b>Why the linear stick is two gravities and not two metres per second squared.</b> It
     * was 2.0 m/s², and at that value no ship could ever fly. A full-deflection stick is the most
     * a pilot can ask for, so it is the ceiling on what any hull can be given: below
     * {@link #GRAVITY_METRES_PER_SECOND_SQUARED} a ship cannot climb, cannot hover, and cannot
     * accelerate out of a landing, whatever thrusters it carries. Worse, that exact figure is one
     * the project has already measured. Issue #11 applied 105 000 N to a landed 52 500 kg hull —
     * 2.0 m/s², the old full-deflection ask exactly — and recorded "no measurable Δv (collision
     * friction)"; the suite had to hold the body airborne with twelve times mass before a
     * horizontal force showed up at all. A Helm whose maximum demand is the number already on
     * record as producing no motion is a Helm that cannot be flown, and pressing Forward on a
     * grounded ship looked exactly like a broken command chain.
     *
     * <p>Two gravities clears the landed case with margin for a plausible friction coefficient and
     * leaves room under {@code FlightController}'s 50 m/s² linear clamp for damping and velocity
     * match to add on top — up to about 37 m/s of speed for damping at 0.8/s, and about a 60 m/s
     * error for velocity match at 0.5/s, past which the clamp scales the whole vector and the
     * direction survives but the magnitude does not. Heading hold cannot consume any of that: it
     * contributes only to the angular channel, which has its own separate 8 rad/s² clamp.
     */
    public static final AssistGains STANDARD = new AssistGains(
            2.0 * GRAVITY_METRES_PER_SECOND_SQUARED, 0.4, 0.8, 1.2, 1.5, 0.6, 0.5);

    public AssistGains {
        requireNonNegativeFinite("stickLinearMetresPerSecondSquared", stickLinearMetresPerSecondSquared);
        requireNonNegativeFinite(
                "stickAngularRadiansPerSecondSquared", stickAngularRadiansPerSecondSquared);
        requireNonNegativeFinite("dampingLinearPerSecond", dampingLinearPerSecond);
        requireNonNegativeFinite("dampingAngularPerSecond", dampingAngularPerSecond);
        requireNonNegativeFinite(
                "headingProportionalPerSecondSquared", headingProportionalPerSecondSquared);
        requireNonNegativeFinite("headingDerivativePerSecond", headingDerivativePerSecond);
        requireNonNegativeFinite("velocityProportionalPerSecond", velocityProportionalPerSecond);
    }

    private static void requireNonNegativeFinite(String name, double value) {
        if (!Double.isFinite(value) || value < 0.0) {
            throw new IllegalArgumentException(name + " must be finite and >= 0, got " + value);
        }
    }
}
