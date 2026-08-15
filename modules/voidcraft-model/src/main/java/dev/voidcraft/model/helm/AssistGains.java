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
     * Playable defaults for a patrol-sized hull: 2 m/s² stick, 0.4 rad/s² stick, modest damping.
     *
     * <p>Not a handling stat. A damaged ship with these gains saturates sooner; an intact one
     * does not get extra authority from them.
     */
    public static final AssistGains STANDARD = new AssistGains(2.0, 0.4, 0.8, 1.2, 1.5, 0.6, 0.5);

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
