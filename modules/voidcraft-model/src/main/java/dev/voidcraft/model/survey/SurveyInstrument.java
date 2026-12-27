package dev.voidcraft.model.survey;

/**
 * Which kind of instrument made a survey reading, so every row says which sensor saw it (plan 8.12, 8.16).
 * <b>Append-only</b>: the survey log's file writes the ordinal.
 */
public enum SurveyInstrument {
    /** A search array: it detects. */
    SEARCH_ARRAY,
    /** A survey array: it surveys what it holds strongly enough. */
    SURVEY_ARRAY,
    /** The space sensor (plan 8.9): it surveys by class, and is the only instrument that finds anomalies. */
    SPACE_SENSOR
}
