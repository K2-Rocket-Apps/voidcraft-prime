package dev.voidcraft.domain.navigation;

/**
 * How far a ship's working survey instruments carry her charts beyond the plain survey every ship makes (ADR-0184
 * D5): the planet scanner's body reach, the far planet scanner's whole system and lanes, and the solar system
 * scanner's stars and systems at the lanes' ends.
 *
 * @param bodySurveyMetres a body within this distance of its arrival radius is surveyed, with its orbits and sites
 * @param resolve whether a body so surveyed is resolved: its partly concealed features named (plan question 14)
 * @param wholeSystem whether every body of the system she is in is surveyed, wherever it is
 * @param chartLanes how many lanes out systems, and the bodies in them, are charted (0 to 2)
 * @param surveyLanes how many lanes out systems, and the bodies in them, are surveyed (0 to 2)
 * @param laneStars whether the system at the end of each lane from here is surveyed, without its bodies
 */
public record InstrumentReach(double bodySurveyMetres, boolean resolve, boolean wholeSystem, int chartLanes,
        int surveyLanes, boolean laneStars) {

    /** The most lanes any instrument reads across. */
    public static final int MAX_LANES = 2;

    /** No instrument: the plain survey alone. */
    public static final InstrumentReach NONE = new InstrumentReach(0, false, false, 0, 0, false);

    /** Checks the bounds. */
    public InstrumentReach {
        if (!(bodySurveyMetres >= 0) || Double.isInfinite(bodySurveyMetres)) {
            throw new IllegalArgumentException("bodySurveyMetres must be finite and non-negative");
        }
        if (chartLanes < 0 || chartLanes > MAX_LANES || surveyLanes < 0 || surveyLanes > MAX_LANES) {
            throw new IllegalArgumentException("lanes must be 0 to " + MAX_LANES);
        }
    }

    /**
     * @param metres the body reach
     * @param resolving whether it resolves
     * @return this, with that body reach
     */
    public InstrumentReach withBodySurvey(double metres, boolean resolving) {
        return new InstrumentReach(metres, resolving, wholeSystem, chartLanes, surveyLanes, laneStars);
    }

    /** @return this, reading the whole system */
    public InstrumentReach withWholeSystem() {
        return new InstrumentReach(bodySurveyMetres, resolve, true, chartLanes, surveyLanes, laneStars);
    }

    /**
     * @param chart lanes charted across
     * @param survey lanes surveyed across
     * @param stars whether the lanes' stars are surveyed
     * @return this, with those lanes
     */
    public InstrumentReach withLanes(int chart, int survey, boolean stars) {
        return new InstrumentReach(bodySurveyMetres, resolve, wholeSystem, chart, survey, stars);
    }

    /**
     * @param other another instrument's reach
     * @return the larger of each part, as two instruments aboard one ship give
     */
    public InstrumentReach max(InstrumentReach other) {
        return new InstrumentReach(Math.max(bodySurveyMetres, other.bodySurveyMetres), resolve || other.resolve,
                wholeSystem || other.wholeSystem, Math.max(chartLanes, other.chartLanes),
                Math.max(surveyLanes, other.surveyLanes), laneStars || other.laneStars);
    }

    /** @return whether this adds nothing to the plain survey */
    public boolean isNone() {
        return equals(NONE);
    }
}
