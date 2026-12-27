package dev.voidcraft.domain.survey;

import dev.voidcraft.model.component.ComponentGrade;
import dev.voidcraft.model.content.ContentClass;
import dev.voidcraft.model.content.IonCurrent;
import dev.voidcraft.model.content.SpaceObject;
import dev.voidcraft.model.sensor.ScanThresholds;
import dev.voidcraft.model.sensor.SensorGeometry;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import dev.voidcraft.model.survey.SurveyCapability;
import dev.voidcraft.model.survey.SurveyFact;
import dev.voidcraft.model.survey.SurveyInstrument;
import dev.voidcraft.model.survey.SurveyReading;
import dev.voidcraft.model.survey.SurveySignal;
import dev.voidcraft.model.survey.SurveyState;
import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Predicate;

/**
 * What a ship's instruments read of the space objects around her in one pass (plan 8.2, 8.9). Pure: the caller
 * hands it her working instruments (each an {@link Eye}) and the objects the content index holds near her, both
 * already bounded, and records what it returns.
 *
 * <ul>
 *   <li>A return follows the scan's range and arc falloff, with the object's apparent size in place of a hull's
 *       emission gain ({@link SurveySignal}); below {@code ScanThresholds}' basic floor there is none.
 *   <li>A search array detects. A survey array and the space sensor from standard survey what they hold at or
 *       above the {@code BETTER} floor, and detect what they hold more weakly.
 *   <li>Only the space sensor finds anomalies, within its anomaly reach, and only while the operator's switch allows
 *       it (ADR-0184 D4, the R6 change to ADR-0109).
 *   <li>The warp corridor is blind both ways: nothing in it is read and nothing in it reads (plan 8.4).
 * </ul>
 *
 * <p>Loot, block contents and interiors are never read: {@link SurveyReading} has nowhere to put them.
 */
public final class SpaceSurveyPass {

    /** What the server knows of a structure without the survey telling the client how. */
    public interface Facts {
        /**
         * @param object a station or derelict
         * @return whether it is built in the world now
         */
        SurveyFact realized(SpaceObject object);

        /**
         * @param object a station or derelict
         * @return whether anyone is inside it
         */
        SurveyFact lifeSigns(SpaceObject object);
    }

    /**
     * One working instrument, as it looks this pass.
     *
     * @param instrument its kind
     * @param grade its class
     * @param origin where it is, in world space
     * @param boresight which way it faces, in world space
     * @param arcDegrees its full cone; 360 sees all round
     * @param rangeMetres its reach to an object
     * @param anomalyRangeMetres its reach to an anomaly; 0 for an instrument that finds none
     * @param capabilities what its class reads
     */
    public record Eye(SurveyInstrument instrument, ComponentGrade grade, WorldPoint origin, WorldVector boresight,
            double arcDegrees, double rangeMetres, double anomalyRangeMetres, Set<SurveyCapability> capabilities) {
        public Eye {
            Objects.requireNonNull(instrument, "instrument");
            Objects.requireNonNull(grade, "grade");
            Objects.requireNonNull(origin, "origin");
            Objects.requireNonNull(boresight, "boresight");
            capabilities = capabilities.isEmpty() ? Set.of()
                    : Collections.unmodifiableSet(EnumSet.copyOf(capabilities));
        }

        /**
         * @param origin where it is
         * @param boresight which way it faces
         * @param arcDegrees its cone in its mode
         * @param rangeMetres its reach in its mode
         * @param grade its class
         * @return a search array: it detects
         */
        public static Eye searchArray(WorldPoint origin, WorldVector boresight, double arcDegrees,
                double rangeMetres, ComponentGrade grade) {
            return new Eye(SurveyInstrument.SEARCH_ARRAY, grade, origin, boresight, arcDegrees, rangeMetres, 0,
                    EnumSet.of(SurveyCapability.OBJECTS));
        }

        /**
         * @param origin where it is
         * @param boresight which way it faces
         * @param arcDegrees its cone in its mode
         * @param rangeMetres its reach in its mode
         * @param grade its class
         * @return a survey array: it surveys what it holds strongly, place, size and a structure's signs
         */
        public static Eye surveyArray(WorldPoint origin, WorldVector boresight, double arcDegrees,
                double rangeMetres, ComponentGrade grade) {
            return new Eye(SurveyInstrument.SURVEY_ARRAY, grade, origin, boresight, arcDegrees, rangeMetres, 0,
                    EnumSet.of(SurveyCapability.OBJECTS, SurveyCapability.EXACT, SurveyCapability.STRUCTURE_SIGNS));
        }

        /**
         * @param origin where it is
         * @param grade its class
         * @return a space sensor, all round, reading its class's row
         */
        public static Eye spaceSensor(WorldPoint origin, ComponentGrade grade) {
            SurveyInstrumentTypes.Row row =
                    SurveyInstrumentTypes.rowOf(SurveyInstrumentTypes.SPACE_SENSOR, grade).orElseThrow();
            return new Eye(SurveyInstrument.SPACE_SENSOR, grade, origin, new WorldVector(0, 0, 1), 360,
                    row.tuning().rangeMetres(), row.tuning().secondaryRangeMetres(), row.reveals());
        }
    }

    private final ScanThresholds thresholds;
    private final Predicate<WorldPoint> blind;
    private final boolean anomalyDetection;

    /**
     * @param thresholds the scan floors and gains every sensor shares
     * @param blind where no sensor reads or is read: the warp corridor
     * @param anomalyDetection whether the space sensor may find anomalies (the operator's switch)
     */
    public SpaceSurveyPass(ScanThresholds thresholds, Predicate<WorldPoint> blind, boolean anomalyDetection) {
        this.thresholds = Objects.requireNonNull(thresholds, "thresholds");
        this.blind = Objects.requireNonNull(blind, "blind");
        this.anomalyDetection = anomalyDetection;
    }

    /**
     * @param eyes her working instruments, bounded by the caller
     * @param objects the objects near her, bounded by the caller
     * @param facts what the server knows of structures
     * @return the deepest reading of each object any instrument earned, in the objects' order
     */
    public List<SurveyReading> observe(List<Eye> eyes, List<SpaceObject> objects, Facts facts) {
        Objects.requireNonNull(eyes, "eyes");
        Objects.requireNonNull(objects, "objects");
        Objects.requireNonNull(facts, "facts");
        Map<SpaceObject, SurveyReading> best = new LinkedHashMap<>();
        for (Eye eye : eyes) {
            if (blind.test(eye.origin())) {
                continue;
            }
            for (SpaceObject object : objects) {
                if (object.contentClass() == ContentClass.VESSEL || blind.test(object.position())) {
                    continue;
                }
                SurveyReading reading = read(eye, object, facts);
                if (reading == null) {
                    continue;
                }
                SurveyReading held = best.get(object);
                if (held == null || deeper(reading, held)) {
                    best.put(object, reading);
                }
            }
        }
        List<SurveyReading> readings = new ArrayList<>(best.size());
        for (SpaceObject object : objects) {
            SurveyReading reading = best.get(object);
            if (reading != null) {
                readings.add(reading);
            }
        }
        return List.copyOf(readings);
    }

    private static boolean deeper(SurveyReading candidate, SurveyReading held) {
        if (candidate.state() != held.state()) {
            return candidate.state().atLeast(held.state());
        }
        return capabilityScore(candidate) > capabilityScore(held);
    }

    private static int capabilityScore(SurveyReading reading) {
        int score = reading.realized().known() ? 1 : 0;
        score += reading.lifeSigns().known() ? 1 : 0;
        score += reading.anomalyStrengthMilli() != 0 ? 1 : 0;
        score += reading.anomalyEdgeExact() ? 1 : 0;
        score += reading.radiusMetres() != 0 ? 1 : 0;
        return score;
    }

    private SurveyReading read(Eye eye, SpaceObject object, Facts facts) {
        Set<SurveyCapability> can = eye.capabilities();
        boolean anomaly = object.contentClass() == ContentClass.ANOMALY;
        if (anomaly && !(anomalyDetection && can.contains(SurveyCapability.ANOMALIES))) {
            return null;
        }
        if (!anomaly && !can.contains(SurveyCapability.OBJECTS)) {
            return null;
        }
        double reach = anomaly ? eye.anomalyRangeMetres() : eye.rangeMetres();
        double range = eye.origin().distanceTo(object.position());
        if (!(reach > 0) || !(range <= reach)) {
            return null;
        }
        double aspect = eye.arcDegrees() >= 360 ? 0
                : SensorGeometry.aspectDegrees(eye.boresight(), eye.origin(), object.position());
        int size = SurveySignal.apparentSizePermille(object.radiusMetres(), range);
        int signal = SurveySignal.signalPermille(range, reach, aspect, eye.arcDegrees(), size, thresholds);
        if (signal < thresholds.basicFloorPermille()) {
            return null;
        }
        boolean exact = can.contains(SurveyCapability.EXACT) && signal >= thresholds.betterFloorPermille();
        if (!exact) {
            double uncertainty = Math.max(1.0, range / 100.0) * 2.2;
            return SurveyReading.detected(object.key(), object.contentClass(), snap(object.position(), uncertainty),
                    uncertainty, eye.instrument(), eye.grade());
        }
        boolean structure = object.contentClass() == ContentClass.STATION
                || object.contentClass() == ContentClass.DERELICT;
        boolean signs = structure && can.contains(SurveyCapability.STRUCTURE_SIGNS);
        long radius = anomaly ? 0 : object.radiusMetres();
        boolean edge = anomaly && can.contains(SurveyCapability.ANOMALY_EDGE);
        if (edge) {
            radius = object.radiusMetres();
        }
        int strength = anomaly && can.contains(SurveyCapability.ANOMALY_STRENGTH)
                ? (int) Math.round(IonCurrent.STRENGTH_METRES_PER_SECOND_SQUARED * 1000) : 0;
        return new SurveyReading(object.key(), object.contentClass(), SurveyState.SURVEYED, object.position(), 0.0,
                radius, signs ? facts.realized(object) : SurveyFact.UNKNOWN,
                signs ? facts.lifeSigns(object) : SurveyFact.UNKNOWN, strength, edge, eye.instrument(), eye.grade());
    }

    private static WorldPoint snap(WorldPoint point, double quantum) {
        return new WorldPoint(Math.rint(point.x() / quantum) * quantum, Math.rint(point.y() / quantum) * quantum,
                Math.rint(point.z() / quantum) * quantum);
    }
}
