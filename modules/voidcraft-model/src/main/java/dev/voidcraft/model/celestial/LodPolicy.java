package dev.voidcraft.model.celestial;

import java.util.Optional;

/**
 * The angular-size thresholds that choose a {@link SpaceLod}, and the cap on how many objects one
 * observer is ever told about (ADR-0025 D6).
 *
 * <p>Angular radius, not distance, is the criterion: a star a light-year away and a station a
 * kilometre away are the same amount of screen, and the same amount of work. Distance thresholds
 * would need retuning for every new body size; this does not.
 *
 * <p>{@link #maxProjectedBodies} is the bound that makes the criterion safe. Without it, a
 * observer inside a dense field would be sent every member, and the interest set would scale with
 * content rather than with what is worth drawing.
 *
 * @param minVisibleAngularRadiusRadians below this an object is omitted entirely
 * @param shellAngularRadiusRadians at or above this an impostor becomes a shell disc
 * @param nearFieldAngularRadiusRadians at or above this a shell disc becomes real geometry
 * @param maxProjectedBodies the most objects one observer's projection may carry
 */
public record LodPolicy(
        double minVisibleAngularRadiusRadians,
        double shellAngularRadiusRadians,
        double nearFieldAngularRadiusRadians,
        int maxProjectedBodies) {

    /** The largest cap any policy may configure, so a projection stays a bounded packet. */
    public static final int MAX_PROJECTED_BODIES = 256;

    public LodPolicy {
        requirePositiveFinite(minVisibleAngularRadiusRadians, "minVisibleAngularRadiusRadians");
        requirePositiveFinite(shellAngularRadiusRadians, "shellAngularRadiusRadians");
        requirePositiveFinite(nearFieldAngularRadiusRadians, "nearFieldAngularRadiusRadians");
        if (!(minVisibleAngularRadiusRadians < shellAngularRadiusRadians)
                || !(shellAngularRadiusRadians < nearFieldAngularRadiusRadians)) {
            throw new IllegalArgumentException(
                    "thresholds must strictly increase, got " + minVisibleAngularRadiusRadians
                            + " < " + shellAngularRadiusRadians + " < "
                            + nearFieldAngularRadiusRadians);
        }
        if (maxProjectedBodies < 1 || maxProjectedBodies > MAX_PROJECTED_BODIES) {
            throw new IllegalArgumentException(
                    "maxProjectedBodies must be in [1, " + MAX_PROJECTED_BODIES + "], got "
                            + maxProjectedBodies);
        }
    }

    /**
     * The production policy.
     *
     * <p>2e-5 rad is about four arcseconds — finer than a player can resolve, and the point below
     * which sending anything is waste. 0.001 rad is roughly a fifth of the Moon's apparent size.
     * 0.02 rad is about four times it, which is where a flat disc stops being convincing.
     *
     * @return the standard policy
     */
    public static LodPolicy standard() {
        return new LodPolicy(2.0e-5, 1.0e-3, 2.0e-2, 64);
    }

    /**
     * The level of detail for an angular radius.
     *
     * <p>The comparison is written as a negated {@code >=} so that a NaN radius — which a
     * degenerate projection could produce — falls through to "not visible" rather than to a
     * level, which is the safe direction.
     *
     * @param angularRadiusRadians the apparent radius
     * @return the level, or empty when the object is below the visibility floor
     */
    public Optional<SpaceLod> lodFor(double angularRadiusRadians) {
        if (!(angularRadiusRadians >= minVisibleAngularRadiusRadians)) {
            return Optional.empty();
        }
        if (angularRadiusRadians >= nearFieldAngularRadiusRadians) {
            return Optional.of(SpaceLod.NEAR_FIELD);
        }
        if (angularRadiusRadians >= shellAngularRadiusRadians) {
            return Optional.of(SpaceLod.SHELL);
        }
        return Optional.of(SpaceLod.IMPOSTOR);
    }

    private static void requirePositiveFinite(double value, String name) {
        if (!Double.isFinite(value) || value <= 0) {
            throw new IllegalArgumentException(name + " must be positive and finite, got " + value);
        }
    }
}
