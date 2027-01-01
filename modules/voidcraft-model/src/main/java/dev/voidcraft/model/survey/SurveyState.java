package dev.voidcraft.model.survey;

/**
 * How much a ship's instruments have learned of one space object (plan 8.2). Ordered: a survey includes everything
 * a detection says. <b>Append-only</b>: the survey log's file writes the ordinal.
 */
public enum SurveyState {
    /** Its kind and a position banded like a {@code BETTER} contact estimate. */
    DETECTED,
    /** Its exact position and size, and what the instrument's class can read of it. */
    SURVEYED;

    /**
     * @param other another state
     * @return whether this state says at least what {@code other} says
     */
    public boolean atLeast(SurveyState other) {
        return ordinal() >= other.ordinal();
    }
}
