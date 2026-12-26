package dev.voidcraft.model.survey;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.celestial.CelestialKey;
import dev.voidcraft.model.component.ComponentGrade;
import dev.voidcraft.model.content.ContentClass;
import dev.voidcraft.model.space.WorldPoint;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** Phase 7 (plan 8.2): what one look at a space object says, and how a later look adds to an earlier one. */
class SurveyEntryTest {

    private static final CelestialKey ROCK = new CelestialKey("voidcraft", "rock/a1");

    private static SurveyReading detected(double x, double uncertainty) {
        return SurveyReading.detected(ROCK, ContentClass.ASTEROID, new WorldPoint(x, 0, 0), uncertainty,
                SurveyInstrument.SEARCH_ARRAY, ComponentGrade.STANDARD);
    }

    private static SurveyReading surveyed(double x, long radius, SurveyFact realized, SurveyFact life) {
        return new SurveyReading(ROCK, ContentClass.ASTEROID, SurveyState.SURVEYED, new WorldPoint(x, 0, 0), 0.0,
                radius, realized, life, 0, false, SurveyInstrument.SURVEY_ARRAY, ComponentGrade.STANDARD);
    }

    @Test
    @DisplayName("a detection carries no size, no facts and no anomaly reading")
    void detectionsSayLittle() {
        SurveyReading reading = detected(100, 22);
        assertEquals(SurveyState.DETECTED, reading.state());
        assertEquals(0, reading.radiusMetres());
        assertEquals(SurveyFact.UNKNOWN, reading.realized());
        assertEquals(SurveyFact.UNKNOWN, reading.lifeSigns());
        assertThrows(IllegalArgumentException.class, () -> new SurveyReading(ROCK, ContentClass.ASTEROID,
                SurveyState.DETECTED, WorldPoint.ORIGIN, 10, 40, SurveyFact.UNKNOWN, SurveyFact.UNKNOWN, 0, false,
                SurveyInstrument.SEARCH_ARRAY, ComponentGrade.STANDARD));
    }

    @Test
    @DisplayName("a survey is never undone by a later, shallower look")
    void surveysAreKept() {
        SurveyEntry entry = SurveyEntry.first(surveyed(100, 40, SurveyFact.YES, SurveyFact.NO), 20);
        SurveyEntry later = entry.merge(detected(130, 22), 40);
        assertEquals(SurveyState.SURVEYED, later.reading().state());
        assertEquals(100.0, later.reading().position().x());
        assertEquals(40, later.reading().radiusMetres());
        assertEquals(SurveyInstrument.SURVEY_ARRAY, later.reading().instrument());
        assertEquals(20, later.firstTick());
        assertEquals(40, later.lastTick());
    }

    @Test
    @DisplayName("a deeper look replaces a detection, and a known fact replaces an unknown one")
    void deeperLooksReplace() {
        SurveyEntry entry = SurveyEntry.first(detected(130, 22), 20);
        SurveyEntry later = entry.merge(surveyed(100, 40, SurveyFact.UNKNOWN, SurveyFact.YES), 60);
        assertEquals(SurveyState.SURVEYED, later.reading().state());
        assertEquals(100.0, later.reading().position().x());
        assertEquals(0.0, later.reading().uncertaintyMetres());
        SurveyEntry again = later.merge(surveyed(100, 40, SurveyFact.YES, SurveyFact.UNKNOWN), 80);
        assertEquals(SurveyFact.YES, again.reading().realized());
        assertEquals(SurveyFact.YES, again.reading().lifeSigns(), "an unknown does not erase a known fact");
        SurveyEntry gone = again.merge(surveyed(100, 40, SurveyFact.YES, SurveyFact.NO), 100);
        assertEquals(SurveyFact.NO, gone.reading().lifeSigns(), "a newer known fact replaces an older one");
    }

    @Test
    @DisplayName("of two detections the tighter estimate stands")
    void tighterDetectionsWin() {
        SurveyEntry entry = SurveyEntry.first(detected(130, 22), 20);
        assertEquals(22.0, entry.merge(detected(140, 60), 40).reading().uncertaintyMetres());
        assertEquals(10.0, entry.merge(detected(105, 10), 40).reading().uncertaintyMetres());
        assertTrue(entry.merge(detected(105, 10), 40).reading().position().x() == 105.0);
    }

    @Test
    @DisplayName("age is measured from the last look")
    void age() {
        assertEquals(30, SurveyEntry.first(detected(1, 1), 20).ageTicks(50));
        assertEquals(0, SurveyEntry.first(detected(1, 1), 20).ageTicks(10));
    }
}
