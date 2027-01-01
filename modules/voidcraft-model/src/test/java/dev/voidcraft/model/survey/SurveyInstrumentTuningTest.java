package dev.voidcraft.model.survey;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.component.ComponentGrade;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** Plan 8.4: the survey instruments' one small tuning record, and the duty-cycle invariant every array obeys. */
class SurveyInstrumentTuningTest {

    @Test
    @DisplayName("a pass is sustainable exactly when the interval between passes sheds its heat")
    void sustainability() {
        SurveyInstrumentTuning tuning = new SurveyInstrumentTuning(10_000, 1_000, 80, 20, 1, 60, 300);
        assertTrue(tuning.sustainable(20));
        assertFalse(tuning.sustainable(19));
    }

    @Test
    @DisplayName("nonsense is refused")
    void validation() {
        assertThrows(IllegalArgumentException.class, () -> new SurveyInstrumentTuning(0, 0, 80, 20, 1, 60, 300));
        assertThrows(IllegalArgumentException.class, () -> new SurveyInstrumentTuning(1, -1, 80, 20, 1, 60, 300));
        assertThrows(IllegalArgumentException.class, () -> new SurveyInstrumentTuning(1, 0, -1, 20, 1, 60, 300));
        assertThrows(IllegalArgumentException.class, () -> new SurveyInstrumentTuning(1, 0, 80, 20, 0, 60, 300));
        assertThrows(IllegalArgumentException.class, () -> new SurveyInstrumentTuning(1, 0, 80, 20, 1, 0, 300));
        assertThrows(IllegalArgumentException.class, () -> new SurveyInstrumentTuning(1, 0, 80, 20, 1, 60, 1001));
    }

    @Test
    @DisplayName("from supercapital up a class pays four and ten times the power and twice and three times the heat")
    void classCosts() {
        SurveyInstrumentTuning standard = new SurveyInstrumentTuning(10_000, 1_000, 80, 20, 1, 60, 300);
        SurveyInstrumentTuning strategic = standard.costedIn(ComponentGrade.STRATEGIC);
        assertEquals(800, strategic.powerDrawWatts());
        assertEquals(60, strategic.heatPerPass());
        assertEquals(3, strategic.coolingPerTick());
        assertEquals(180, strategic.heatLimit());
        assertEquals(320, standard.costedIn(ComponentGrade.SUPERCAPITAL).powerDrawWatts());
        assertEquals(standard, standard.costedIn(ComponentGrade.LIGHT));
        assertEquals(standard, standard.costedIn(ComponentGrade.CAPITAL));
        assertTrue(strategic.sustainable(20));
    }
}
