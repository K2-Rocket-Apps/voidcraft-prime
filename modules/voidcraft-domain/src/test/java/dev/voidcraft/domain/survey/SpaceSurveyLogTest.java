package dev.voidcraft.domain.survey;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.celestial.CelestialKey;
import dev.voidcraft.model.component.ComponentGrade;
import dev.voidcraft.model.content.ContentClass;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.survey.SurveyEntry;
import dev.voidcraft.model.survey.SurveyFact;
import dev.voidcraft.model.survey.SurveyInstrument;
import dev.voidcraft.model.survey.SurveyReading;
import dev.voidcraft.model.survey.SurveyState;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** Plan 8.2 and 8.3: a ship's survey log, beside her charts. */
class SpaceSurveyLogTest {

    private static final ShipKey SHIP = new ShipKey(3);
    private static final ShipKey OTHER = new ShipKey(4);

    private static SurveyReading detected(String path) {
        return SurveyReading.detected(new CelestialKey("voidcraft", path), ContentClass.ASTEROID,
                new WorldPoint(1, 2, 3), 20, SurveyInstrument.SEARCH_ARRAY, ComponentGrade.STANDARD);
    }

    private static SurveyReading surveyed(String path) {
        return new SurveyReading(new CelestialKey("voidcraft", path), ContentClass.STATION, SurveyState.SURVEYED,
                new WorldPoint(1, 2, 3), 0, 40, SurveyFact.YES, SurveyFact.NO, 0, false,
                SurveyInstrument.SURVEY_ARRAY, ComponentGrade.STANDARD);
    }

    @Test
    @DisplayName("a first look is recorded, a deeper one deepens it, and a repeat only refreshes it")
    void recording() {
        SpaceSurveyLog log = new SpaceSurveyLog(16, 64);
        assertEquals(SpaceSurveyLog.Outcome.NEW, log.record(SHIP, detected("a"), 20));
        long version = log.version();
        assertEquals(SpaceSurveyLog.Outcome.REFRESHED, log.record(SHIP, detected("a"), 40));
        assertEquals(version, log.version(), "a refresh changes nothing the file holds but the age");
        assertEquals(40, log.entry(SHIP, new CelestialKey("voidcraft", "a")).orElseThrow().lastTick());
        assertEquals(SpaceSurveyLog.Outcome.DEEPENED, log.record(SHIP, surveyedAs("a"), 60));
        assertNotEquals(version, log.version());
        assertEquals(SurveyState.SURVEYED, log.entry(SHIP, new CelestialKey("voidcraft", "a")).orElseThrow()
                .reading().state());
        assertTrue(log.entries(OTHER).isEmpty(), "one ship's log is not another's");
    }

    private static SurveyReading surveyedAs(String path) {
        return new SurveyReading(new CelestialKey("voidcraft", path), ContentClass.ASTEROID, SurveyState.SURVEYED,
                new WorldPoint(1, 2, 3), 0, 40, SurveyFact.UNKNOWN, SurveyFact.UNKNOWN, 0, false,
                SurveyInstrument.SURVEY_ARRAY, ComponentGrade.STANDARD);
    }

    @Test
    @DisplayName("each ship's log and the whole log are bounded, and a refusal is counted")
    void bounded() {
        SpaceSurveyLog log = new SpaceSurveyLog(2, 3);
        assertEquals(SpaceSurveyLog.Outcome.NEW, log.record(SHIP, detected("a"), 1));
        assertEquals(SpaceSurveyLog.Outcome.NEW, log.record(SHIP, detected("b"), 1));
        assertEquals(SpaceSurveyLog.Outcome.REFUSED, log.record(SHIP, detected("c"), 1));
        assertEquals(SpaceSurveyLog.Outcome.REFRESHED, log.record(SHIP, detected("a"), 2), "known rows need no room");
        assertEquals(SpaceSurveyLog.Outcome.NEW, log.record(OTHER, detected("a"), 1));
        assertEquals(SpaceSurveyLog.Outcome.REFUSED, log.record(OTHER, detected("b"), 1), "the whole log is full");
        assertEquals(2, log.refused());
        assertEquals(3, log.size());
    }

    @Test
    @DisplayName("entries are listed in key order, and a ship that is retired takes her log with her")
    void listingAndForgetting() {
        SpaceSurveyLog log = new SpaceSurveyLog(16, 64);
        log.record(SHIP, detected("b"), 1);
        log.record(SHIP, surveyed("a"), 1);
        assertEquals(List.of("a", "b"), log.entries(SHIP).stream().map(e -> e.reading().object().path()).toList());
        long version = log.version();
        assertTrue(log.forget(SHIP));
        assertTrue(log.entries(SHIP).isEmpty());
        assertNotEquals(version, log.version());
        assertEquals(0, log.size());
    }

    @Test
    @DisplayName("a snapshot restores to the same log")
    void snapshotRestore() {
        SpaceSurveyLog log = new SpaceSurveyLog(16, 64);
        log.record(SHIP, detected("b"), 5);
        log.record(OTHER, surveyed("a"), 9);
        List<SpaceSurveyLog.Row> snapshot = log.snapshot();
        SpaceSurveyLog restored = new SpaceSurveyLog(16, 64);
        restored.restore(snapshot);
        assertEquals(snapshot, restored.snapshot());
        SurveyEntry entry = restored.entry(OTHER, new CelestialKey("voidcraft", "a")).orElseThrow();
        assertEquals(9, entry.firstTick());
        assertEquals(2, restored.size());
    }
}
