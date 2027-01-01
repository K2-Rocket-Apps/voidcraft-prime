package dev.voidcraft.model.survey;

import dev.voidcraft.model.component.ComponentGrade;
import dev.voidcraft.model.sensor.SensorArrayTuning;
import java.util.Objects;

/**
 * The one small tuning record the survey instruments share (plan 8.4): the close-up and far planet scanners, the
 * solar system scanner and the space sensor. They survey places, not ships, so they have no modes and no scan
 * tiers; a pass runs once a second and the record is checked by the same duty-cycle invariant as every array.
 *
 * @param rangeMetres the instrument's reach in its class: to an object, or to a body for a planet scanner
 * @param secondaryRangeMetres a second reach where the instrument has one (the space sensor's anomaly reach); 0
 * @param powerDrawWatts what it draws while served, a {@code NORMAL}-band continuous load
 * @param heatPerPass heat one pass makes
 * @param coolingPerTick heat shed each tick, positive
 * @param heatLimit the heat at which the instrument reads nothing until it cools
 * @param minimumHealthPermille the health below which it reads nothing
 */
public record SurveyInstrumentTuning(
        long rangeMetres,
        long secondaryRangeMetres,
        int powerDrawWatts,
        int heatPerPass,
        int coolingPerTick,
        int heatLimit,
        int minimumHealthPermille) {

    public SurveyInstrumentTuning {
        if (rangeMetres < 1) {
            throw new IllegalArgumentException("range must be positive, got " + rangeMetres);
        }
        if (secondaryRangeMetres < 0 || powerDrawWatts < 0 || heatPerPass < 0) {
            throw new IllegalArgumentException("secondary range, draw and heat must not be negative");
        }
        if (coolingPerTick < 1) {
            throw new IllegalArgumentException("an instrument that never cools is a permanent failure");
        }
        if (heatLimit < 1) {
            throw new IllegalArgumentException("heat limit must be positive, got " + heatLimit);
        }
        if (minimumHealthPermille < 0 || minimumHealthPermille > 1000) {
            throw new IllegalArgumentException("minimum health must be 0..1000, got " + minimumHealthPermille);
        }
    }

    /**
     * @param passIntervalTicks the ticks between passes
     * @return whether the heat of one pass is shed before the next, so the instrument never saturates by itself
     */
    public boolean sustainable(int passIntervalTicks) {
        return (long) coolingPerTick * passIntervalTicks >= heatPerPass && heatPerPass <= heatLimit;
    }

    /**
     * This row with its class's costs (ADR-0174, as every sensor array pays them): four and ten times the draw, and
     * twice and three times the heat, cooling and limit, from supercapital up. Range is the row's own.
     *
     * @param grade the class
     * @return the costed row
     */
    public SurveyInstrumentTuning costedIn(ComponentGrade grade) {
        Objects.requireNonNull(grade, "grade");
        int thermal = SensorArrayTuning.thermalPermille(grade);
        int power = SensorArrayTuning.powerPermille(grade);
        if (thermal == 1000 && power == 1000) {
            return this;
        }
        return new SurveyInstrumentTuning(rangeMetres, secondaryRangeMetres,
                ComponentGrade.scale(powerDrawWatts, power, 0),
                ComponentGrade.scale(heatPerPass, thermal, 0),
                ComponentGrade.scale(coolingPerTick, thermal, 1),
                ComponentGrade.scale(heatLimit, thermal, 1),
                minimumHealthPermille);
    }
}
