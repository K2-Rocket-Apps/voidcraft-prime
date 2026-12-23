package dev.voidcraft.model.environment;

/**
 * Dose one crew member has accumulated from the environment.
 *
 * <p>The unit is nanogray. The ship does not own this: each crew member does, because a later
 * suit or compartment can attenuate one person and not another. The rate they all start from is
 * the ship's transmitted rate.
 *
 * @param accumulatedNanoGray dose since the record was opened, nanogray
 */
public record CrewDoseState(long accumulatedNanoGray) {

    /** No dose. */
    public static final CrewDoseState NONE = new CrewDoseState(0L);

    public CrewDoseState {
        if (accumulatedNanoGray < 0L) {
            throw new IllegalArgumentException(
                    "accumulatedNanoGray must not be negative, got " + accumulatedNanoGray);
        }
    }
}
