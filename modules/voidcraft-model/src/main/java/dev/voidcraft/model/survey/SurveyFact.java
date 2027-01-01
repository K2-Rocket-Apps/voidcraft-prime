package dev.voidcraft.model.survey;

/**
 * One yes-or-no fact a survey may or may not have read (plan 8.2): "unknown" is never "no". <b>Append-only</b>.
 */
public enum SurveyFact {
    /** The instrument did not read it. */
    UNKNOWN,
    /** Read, and it is not so. */
    NO,
    /** Read, and it is so. */
    YES;

    /**
     * @param value a fact that was read
     * @return {@link #YES} or {@link #NO}
     */
    public static SurveyFact of(boolean value) {
        return value ? YES : NO;
    }

    /** @return whether the fact was read at all */
    public boolean known() {
        return this != UNKNOWN;
    }
}
