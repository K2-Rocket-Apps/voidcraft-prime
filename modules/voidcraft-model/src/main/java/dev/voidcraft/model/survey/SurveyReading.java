package dev.voidcraft.model.survey;

import dev.voidcraft.model.celestial.CelestialKey;
import dev.voidcraft.model.component.ComponentGrade;
import dev.voidcraft.model.content.ContentClass;
import dev.voidcraft.model.space.WorldPoint;
import java.util.Objects;

/**
 * What one look by one instrument learned of one space object (plan 8.2). Never its loot, its blocks or its
 * interior: there is no field for any of them, so nothing can carry them.
 *
 * @param object the object's key
 * @param contentClass what kind of object it is
 * @param state detected or surveyed
 * @param position where it is: banded when detected, exact when surveyed
 * @param uncertaintyMetres how far the banded position may be from the truth; 0 when surveyed
 * @param radiusMetres its size, 0 when the look did not read it; never read by a detection
 * @param realized whether a station or derelict is built in the world now
 * @param lifeSigns whether anyone is inside it
 * @param anomalyStrengthMilli an anomaly's push in thousandths of a metre per second squared, 0 when not read
 * @param anomalyEdgeExact whether {@code radiusMetres} is an anomaly's exact edge
 * @param instrument which kind of instrument looked
 * @param instrumentClass the instrument's class
 */
public record SurveyReading(
        CelestialKey object,
        ContentClass contentClass,
        SurveyState state,
        WorldPoint position,
        double uncertaintyMetres,
        long radiusMetres,
        SurveyFact realized,
        SurveyFact lifeSigns,
        int anomalyStrengthMilli,
        boolean anomalyEdgeExact,
        SurveyInstrument instrument,
        ComponentGrade instrumentClass) {

    public SurveyReading {
        Objects.requireNonNull(object, "object");
        Objects.requireNonNull(contentClass, "contentClass");
        Objects.requireNonNull(state, "state");
        Objects.requireNonNull(position, "position");
        Objects.requireNonNull(realized, "realized");
        Objects.requireNonNull(lifeSigns, "lifeSigns");
        Objects.requireNonNull(instrument, "instrument");
        Objects.requireNonNull(instrumentClass, "instrumentClass");
        if (!(uncertaintyMetres >= 0) || radiusMetres < 0 || anomalyStrengthMilli < 0) {
            throw new IllegalArgumentException("uncertainty, radius and strength must not be negative");
        }
        if (state == SurveyState.DETECTED && (radiusMetres != 0 || realized.known() || lifeSigns.known()
                || anomalyStrengthMilli != 0 || anomalyEdgeExact)) {
            throw new IllegalArgumentException("a detection reads only an object's kind and a banded position");
        }
        if (state == SurveyState.SURVEYED && uncertaintyMetres != 0) {
            throw new IllegalArgumentException("a survey's position is exact");
        }
        if (anomalyEdgeExact && radiusMetres == 0) {
            throw new IllegalArgumentException("an exact edge needs the edge");
        }
    }

    /**
     * @param object the object's key
     * @param contentClass what it is
     * @param banded its banded position
     * @param uncertaintyMetres how far the band may be off
     * @param instrument which instrument looked
     * @param grade its class
     * @return a detection
     */
    public static SurveyReading detected(CelestialKey object, ContentClass contentClass, WorldPoint banded,
            double uncertaintyMetres, SurveyInstrument instrument, ComponentGrade grade) {
        return new SurveyReading(object, contentClass, SurveyState.DETECTED, banded, uncertaintyMetres, 0,
                SurveyFact.UNKNOWN, SurveyFact.UNKNOWN, 0, false, instrument, grade);
    }
}
