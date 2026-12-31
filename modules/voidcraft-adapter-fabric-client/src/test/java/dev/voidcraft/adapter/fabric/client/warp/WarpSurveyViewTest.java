package dev.voidcraft.adapter.fabric.client.warp;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.contract.warp.WarpSurveyProjection;
import dev.voidcraft.model.celestial.CelestialKey;
import dev.voidcraft.model.component.ComponentGrade;
import dev.voidcraft.model.navigation.ChartLevel;
import dev.voidcraft.model.survey.SurveyAheadStatus;
import dev.voidcraft.model.survey.SurveyInstrument;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** ADR-0193: the client holds the survey-ahead picture it was sent, whole, and forgets it on a new connection. */
class WarpSurveyViewTest {

    @AfterEach
    void forget() {
        WarpSurveyView.forget();
    }

    @Test
    @DisplayName("it holds the last picture whole, ages a find by the server's tick and the time held, and forgets it")
    void holdsAgesAndForgets() {
        assertTrue(WarpSurveyView.current().isEmpty(), "nothing before any picture");
        WarpSurveyProjection.Place sol = new WarpSurveyProjection.Place(new CelestialKey("voidcraft", "sol"), "Sol");
        WarpSurveyProjection.Find mars = new WarpSurveyProjection.Find(
                new WarpSurveyProjection.Place(new CelestialKey("voidcraft", "sol/mars"), "Mars"), ChartLevel.RESOLVED,
                SurveyInstrument.PLANET_SCANNER, ComponentGrade.STRATEGIC, 140, true);
        WarpSurveyProjection picture = new WarpSurveyProjection(Optional.of(new WarpSurveyProjection.Toward(
                new CelestialKey("voidcraft", "lane/sol-centauri"), sol, sol, true, List.of())), List.of(mars), 0,
                200, SurveyAheadStatus.READING);
        WarpSurveyView.received(picture, 1_000_000_000L);
        assertEquals(picture, WarpSurveyView.current());
        assertEquals("Sol", WarpSurveyView.survey().orElseThrow().toward().name());
        assertEquals(List.of(mars), WarpSurveyView.finds());
        assertEquals(60, WarpSurveyView.ageTicks(mars, 1_000_000_000L));
        assertEquals(80, WarpSurveyView.ageTicks(mars, 2_000_000_000L), "a second held is 20 ticks older");
        WarpSurveyView.received(WarpSurveyProjection.NONE, 3_000_000_000L);
        assertTrue(WarpSurveyView.survey().isEmpty(), "the empty picture replaces it whole");
        WarpSurveyView.received(picture, 3_000_000_000L);
        WarpSurveyView.forget();
        assertTrue(WarpSurveyView.current().isEmpty(), "a new connection forgets it");
    }
}
