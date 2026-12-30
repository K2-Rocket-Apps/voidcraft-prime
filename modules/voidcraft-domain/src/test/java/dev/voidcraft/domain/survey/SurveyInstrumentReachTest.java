package dev.voidcraft.domain.survey;

import static org.junit.jupiter.api.Assertions.assertEquals;

import dev.voidcraft.domain.navigation.InstrumentReach;
import dev.voidcraft.model.component.ComponentGrade;
import dev.voidcraft.model.component.ComponentTypeId;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** ADR-0184 D5: what each class of each charting instrument adds to a ship's charts. */
class SurveyInstrumentReachTest {

    private static InstrumentReach reach(ComponentTypeId type, ComponentGrade grade) {
        return SurveyInstrumentTypes.reachOf(type, SurveyInstrumentTypes.rowOf(type, grade).orElseThrow());
    }

    @Test
    @DisplayName("a planet scanner surveys bodies within its range; capital and larger resolve them")
    void planetScanner() {
        assertEquals(InstrumentReach.NONE.withBodySurvey(100_000, false),
                reach(SurveyInstrumentTypes.PLANET_SCANNER, ComponentGrade.LIGHT));
        assertEquals(InstrumentReach.NONE.withBodySurvey(400_000, true),
                reach(SurveyInstrumentTypes.PLANET_SCANNER, ComponentGrade.CAPITAL));
    }

    @Test
    @DisplayName("a far planet scanner reads near bodies, then the whole system, then one and two lanes out")
    void farPlanetScanner() {
        ComponentTypeId deep = SurveyInstrumentTypes.DEEP_PLANET_SCANNER;
        assertEquals(InstrumentReach.NONE.withBodySurvey(1_000_000, false), reach(deep, ComponentGrade.LIGHT));
        assertEquals(InstrumentReach.NONE.withBodySurvey(3_000_000, false).withWholeSystem(),
                reach(deep, ComponentGrade.CAPITAL));
        assertEquals(2, reach(deep, ComponentGrade.STRATEGIC).chartLanes());
        assertEquals(1, reach(deep, ComponentGrade.SUPERCAPITAL).chartLanes());
    }

    @Test
    @DisplayName("a solar system scanner surveys the lanes' stars, then their systems one and two lanes out")
    void solarSystemScanner() {
        ComponentTypeId stellar = SurveyInstrumentTypes.STELLAR_SCANNER;
        assertEquals(InstrumentReach.NONE, reach(stellar, ComponentGrade.STANDARD));
        assertEquals(InstrumentReach.NONE.withLanes(0, 0, true), reach(stellar, ComponentGrade.CAPITAL));
        assertEquals(InstrumentReach.NONE.withLanes(0, 2, true), reach(stellar, ComponentGrade.STRATEGIC));
    }

    @Test
    @DisplayName("a space sensor adds nothing to the charts")
    void spaceSensor() {
        assertEquals(InstrumentReach.NONE, reach(SurveyInstrumentTypes.SPACE_SENSOR, ComponentGrade.STRATEGIC));
    }
}
