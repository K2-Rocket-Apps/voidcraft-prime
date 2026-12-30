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
    SPACE_SENSOR,
    /** A planet scanner: carries her charts to the bodies near her (ADR-0184 D5), and ahead of her in warp (R10). */
    PLANET_SCANNER,
    /** A far planet scanner: her own system's bodies, the whole system, lanes out; and her destination's in warp. */
    DEEP_PLANET_SCANNER,
    /** A solar system scanner: the stars at the lanes' ends and their systems; and her destination's in warp. */
    STELLAR_SCANNER
}
