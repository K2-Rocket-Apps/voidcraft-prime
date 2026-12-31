package dev.voidcraft.domain.survey;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.celestial.CelestialKey;
import dev.voidcraft.model.component.ComponentGrade;
import dev.voidcraft.model.content.ContentClass;
import dev.voidcraft.model.content.IonCurrent;
import dev.voidcraft.model.content.SpaceObject;
import dev.voidcraft.model.sensor.ScanThresholds;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import dev.voidcraft.model.survey.SurveyFact;
import dev.voidcraft.model.survey.SurveyInstrument;
import dev.voidcraft.model.survey.SurveyReading;
import dev.voidcraft.model.survey.SurveyState;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** Plan 8.2 and 8.9: what each instrument reads of the space objects around her, once a pass. */
class SpaceSurveyPassTest {

    private static final WorldPoint HERE = new WorldPoint(1000, 100, 1000);
    private static final WorldVector EAST = new WorldVector(1, 0, 0);
    private static final SpaceSurveyPass.Facts FACTS = new SpaceSurveyPass.Facts() {
        @Override
        public SurveyFact realized(SpaceObject object) {
            return SurveyFact.YES;
        }

        @Override
        public SurveyFact lifeSigns(SpaceObject object) {
            return SurveyFact.YES;
        }
    };

    private static SpaceObject object(String path, ContentClass type, double dx, double dz, long radius) {
        return new SpaceObject(new CelestialKey("voidcraft", path), new CelestialKey("voidcraft", "t"), type,
                new WorldPoint(HERE.x() + dx, HERE.y(), HERE.z() + dz), radius, 99L, 0);
    }

    private static SpaceSurveyPass pass(boolean anomalies) {
        return new SpaceSurveyPass(ScanThresholds.DEFAULT, point -> point.x() > 5_000_000, anomalies);
    }

    private static Optional<SurveyReading> only(List<SurveyReading> readings, String path) {
        return readings.stream().filter(r -> r.object().path().equals(path)).findFirst();
    }

    @Test
    @DisplayName("a search array detects a rock in its cone and range, banded, and nothing behind it")
    void searchArrayDetects() {
        SpaceSurveyPass.Eye eye = SpaceSurveyPass.Eye.searchArray(HERE, EAST, 240, 1200, ComponentGrade.STANDARD);
        List<SurveyReading> readings = pass(true).observe(List.of(eye), List.of(
                object("ahead", ContentClass.ASTEROID, 600, 3, 20),
                object("behind", ContentClass.ASTEROID, -600, 0, 20),
                object("far", ContentClass.ASTEROID, 1300, 0, 20)), FACTS);
        SurveyReading ahead = only(readings, "ahead").orElseThrow();
        assertEquals(SurveyState.DETECTED, ahead.state());
        assertTrue(ahead.uncertaintyMetres() > 0);
        assertEquals(0, ahead.radiusMetres());
        assertTrue(only(readings, "behind").isEmpty());
        assertTrue(only(readings, "far").isEmpty());
    }

    @Test
    @DisplayName("a survey array surveys a station it holds strongly: exact place, size, built and occupied")
    void surveyArraySurveys() {
        SpaceSurveyPass.Eye eye = SpaceSurveyPass.Eye.surveyArray(HERE, EAST, 70, 3200, ComponentGrade.STANDARD);
        List<SurveyReading> readings = pass(true).observe(List.of(eye), List.of(
                object("station", ContentClass.STATION, 400, 0, 40),
                object("faint", ContentClass.ASTEROID, 2700, 0, 2)), FACTS);
        SurveyReading station = only(readings, "station").orElseThrow();
        assertEquals(SurveyState.SURVEYED, station.state());
        assertEquals(HERE.x() + 400, station.position().x());
        assertEquals(40, station.radiusMetres());
        assertEquals(SurveyFact.YES, station.realized());
        assertEquals(SurveyFact.YES, station.lifeSigns());
        assertEquals(SurveyState.DETECTED, only(readings, "faint").orElseThrow().state(), "a weak return detects");
    }

    @Test
    @DisplayName("the arrays never find an anomaly: only the space sensor does")
    void arraysNeverFindAnomalies() {
        SpaceObject current = object("current", ContentClass.ANOMALY, 200, 0, 96);
        SpaceSurveyPass.Eye survey = SpaceSurveyPass.Eye.surveyArray(HERE, EAST, 70, 3200, ComponentGrade.STANDARD);
        assertTrue(pass(true).observe(List.of(survey), List.of(current), FACTS).isEmpty());
        SpaceSurveyPass.Eye sensor = SpaceSurveyPass.Eye.spaceSensor(HERE, ComponentGrade.LIGHT);
        assertEquals(SurveyState.DETECTED,
                only(pass(true).observe(List.of(sensor), List.of(current), FACTS), "current").orElseThrow().state());
        assertTrue(pass(false).observe(List.of(sensor), List.of(current), FACTS).isEmpty(),
                "the operator's switch keeps anomalies hidden");
    }

    @Test
    @DisplayName("the space sensor's classes read exactly their rows")
    void spaceSensorClasses() {
        SpaceObject derelict = object("derelict", ContentClass.DERELICT, 4000, 0, 30);
        SpaceObject current = object("current", ContentClass.ANOMALY, 450, 0, 96);
        List<SpaceObject> both = List.of(derelict, current);

        List<SurveyReading> light = pass(true).observe(
                List.of(SpaceSurveyPass.Eye.spaceSensor(HERE, ComponentGrade.LIGHT)), both, FACTS);
        assertEquals(SurveyState.DETECTED, only(light, "derelict").orElseThrow().state());

        List<SurveyReading> standard = pass(true).observe(
                List.of(SpaceSurveyPass.Eye.spaceSensor(HERE, ComponentGrade.STANDARD)), both, FACTS);
        SurveyReading surveyedDerelict = only(standard, "derelict").orElseThrow();
        assertEquals(SurveyState.SURVEYED, surveyedDerelict.state());
        assertEquals(30, surveyedDerelict.radiusMetres());
        assertEquals(SurveyFact.UNKNOWN, surveyedDerelict.lifeSigns(), "life signs are capital's");
        assertEquals(0, only(standard, "current").orElseThrow().radiusMetres(), "the edge is strategic's");

        List<SurveyReading> capital = pass(true).observe(
                List.of(SpaceSurveyPass.Eye.spaceSensor(HERE, ComponentGrade.CAPITAL)), both, FACTS);
        assertEquals(SurveyFact.YES, only(capital, "derelict").orElseThrow().lifeSigns());
        assertEquals(0, only(capital, "current").orElseThrow().anomalyStrengthMilli(), "strength is supercapital's");

        List<SurveyReading> supercapital = pass(true).observe(
                List.of(SpaceSurveyPass.Eye.spaceSensor(HERE, ComponentGrade.SUPERCAPITAL)), both, FACTS);
        assertEquals(Math.round(IonCurrent.STRENGTH_METRES_PER_SECOND_SQUARED * 1000),
                only(supercapital, "current").orElseThrow().anomalyStrengthMilli());
        assertEquals(0, only(supercapital, "current").orElseThrow().radiusMetres());

        List<SurveyReading> strategic = pass(true).observe(
                List.of(SpaceSurveyPass.Eye.spaceSensor(HERE, ComponentGrade.STRATEGIC)), both, FACTS);
        SurveyReading edge = only(strategic, "current").orElseThrow();
        assertTrue(edge.anomalyEdgeExact());
        assertEquals(96, edge.radiusMetres());
        assertEquals(SurveyInstrument.SPACE_SENSOR, edge.instrument());
    }

    @Test
    @DisplayName("an anomaly beyond the anomaly reach is not found, though an object as far is")
    void anomalyReach() {
        SpaceSurveyPass.Eye light = SpaceSurveyPass.Eye.spaceSensor(HERE, ComponentGrade.LIGHT);
        List<SurveyReading> readings = pass(true).observe(List.of(light), List.of(
                object("current", ContentClass.ANOMALY, 700, 0, 96),
                object("rock", ContentClass.ASTEROID, 700, 0, 20)), FACTS);
        assertTrue(only(readings, "current").isEmpty());
        assertTrue(only(readings, "rock").isPresent());
    }

    @Test
    @DisplayName("the warp corridor is blind both ways: nothing in it is read, and nothing in it reads")
    void corridorIsBlind() {
        SpaceSurveyPass.Eye sensor = SpaceSurveyPass.Eye.spaceSensor(HERE, ComponentGrade.STRATEGIC);
        SpaceObject inside = new SpaceObject(new CelestialKey("voidcraft", "in"), new CelestialKey("voidcraft", "t"),
                ContentClass.ASTEROID, new WorldPoint(5_000_100, 100, 1000), 20, 1, 0);
        SpaceSurveyPass.Eye nearCorridor = SpaceSurveyPass.Eye.spaceSensor(new WorldPoint(4_999_900, 100, 1000),
                ComponentGrade.STRATEGIC);
        assertTrue(pass(true).observe(List.of(nearCorridor), List.of(inside), FACTS).isEmpty());
        SpaceSurveyPass.Eye inCorridor = SpaceSurveyPass.Eye.spaceSensor(new WorldPoint(5_000_200, 100, 1000),
                ComponentGrade.STRATEGIC);
        assertTrue(pass(true).observe(List.of(inCorridor), List.of(object("rock", ContentClass.ASTEROID, 10, 0, 20)),
                FACTS).isEmpty());
        assertTrue(pass(true).observe(List.of(sensor), List.of(object("rock", ContentClass.ASTEROID, 10, 0, 20)),
                FACTS).size() == 1);
    }

    @Test
    @DisplayName("two instruments on one object give its deepest reading once")
    void bestOfInstruments() {
        SpaceSurveyPass.Eye search = SpaceSurveyPass.Eye.searchArray(HERE, EAST, 240, 1200, ComponentGrade.STANDARD);
        SpaceSurveyPass.Eye survey = SpaceSurveyPass.Eye.surveyArray(HERE, EAST, 70, 3200, ComponentGrade.STANDARD);
        List<SurveyReading> readings = pass(true).observe(List.of(search, survey),
                List.of(object("rock", ContentClass.ASTEROID, 300, 0, 20)), FACTS);
        assertEquals(1, readings.size());
        assertEquals(SurveyState.SURVEYED, readings.get(0).state());
    }
}
