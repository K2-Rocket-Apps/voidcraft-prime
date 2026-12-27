package dev.voidcraft.model.survey;

/**
 * One thing a survey instrument's class lets it read (plan 8.6 to 8.11, ADR-0174 Amendment R16). A class's row is
 * fixed data: the set of these it reveals, which always holds the set of the class below. <b>Append-only</b>.
 */
public enum SurveyCapability {
    /** Space sensor, light: space objects' kind and a banded position. */
    OBJECTS,
    /** Space sensor, every class: anomalies within its anomaly reach. */
    ANOMALIES,
    /** Space sensor from standard, and the survey array: an exact position and size. */
    EXACT,
    /** Space sensor from capital, and the survey array: whether a station or derelict is built and occupied. */
    STRUCTURE_SIGNS,
    /** Space sensor from supercapital: an anomaly's strength. */
    ANOMALY_STRENGTH,
    /** Space sensor, strategic: an anomaly's exact edge. */
    ANOMALY_EDGE,
    /** Close-up planet scanner, light: the star's heat and radiation at the body. */
    BODY_ENVIRONMENT,
    /** Close-up planet scanner from standard: the body surveyed from its scanner's range, sites and hazards. */
    BODY_SURVEY,
    /** Close-up planet scanner from capital: a suspected ({@code partial}) feature resolved (Q14). */
    RESOLVE_SUSPECTED,
    /** Far planet scanner, light and standard: bodies of her own system within its reach. */
    OWN_SYSTEM_NEAR,
    /** Far planet scanner from capital: every body of her own system. */
    OWN_SYSTEM_ALL,
    /** Far planet scanner from supercapital: the bodies of systems one lane out. */
    ONE_LANE,
    /** Far planet scanner, strategic: the bodies of systems two lanes out. */
    TWO_LANES,
    /** Solar system scanner, light: her star's brightness and radiation, and the heat and dose by distance. */
    STAR_PROFILE,
    /** Solar system scanner, every class: a star's next flare, warned by the class's reach. */
    FLARE_FORECAST,
    /** Solar system scanner from standard: the heat and dose at the end of her confirmed route. */
    ROUTE_EXPOSURE,
    /** Solar system scanner from capital: the stars at the far ends of her system's lanes. */
    LANE_STARS,
    /** Solar system scanner from supercapital: systems one lane out surveyed (security, faction, lanes). */
    ONE_LANE_SYSTEMS,
    /** Solar system scanner, strategic: systems two lanes out surveyed. */
    TWO_LANE_SYSTEMS
}
