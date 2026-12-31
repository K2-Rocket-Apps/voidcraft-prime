package dev.voidcraft.domain.survey;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.navigation.InstrumentReach;
import dev.voidcraft.model.celestial.CelestialKey;
import dev.voidcraft.model.component.ComponentGrade;
import dev.voidcraft.model.content.ContentClass;
import dev.voidcraft.model.navigation.ChartLevel;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.survey.ChartFind;
import dev.voidcraft.model.survey.SurveyEntry;
import dev.voidcraft.model.survey.SurveyFact;
import dev.voidcraft.model.survey.SurveyInstrument;
import dev.voidcraft.model.survey.SurveyReading;
import dev.voidcraft.model.survey.SurveyState;
import dev.voidcraft.model.survey.WarpSurvey;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** ADR-0184 D6: the survey log as the crew read it, nearest first, by bearing and distance, never coordinates. */
class SurveyReportTest {

    private static final WorldPoint HERE = new WorldPoint(1_000, 100, 1_000);

    private static SurveyEntry detected(String path, double dx, double dz) {
        return SurveyEntry.first(SurveyReading.detected(new CelestialKey("voidcraft", path), ContentClass.ASTEROID,
                new WorldPoint(HERE.x() + dx, HERE.y(), HERE.z() + dz), 250, SurveyInstrument.SEARCH_ARRAY,
                ComponentGrade.STANDARD), 40);
    }

    private static SurveyEntry station() {
        return SurveyEntry.first(new SurveyReading(new CelestialKey("voidcraft", "cradle/station"),
                ContentClass.STATION, SurveyState.SURVEYED, new WorldPoint(HERE.x(), HERE.y(), HERE.z() - 3_000), 0,
                120, SurveyFact.YES, SurveyFact.NO, 0, false, SurveyInstrument.SPACE_SENSOR,
                ComponentGrade.CAPITAL), 60);
    }

    @Test
    @DisplayName("rows are nearest first, with a bearing (0 is north, 90 east) and a distance from the ship")
    void nearestFirst() {
        SurveyReport report = SurveyReport.of(List.of(detected("far", 8_000, 0), station()), Optional.of(HERE),
                InstrumentReach.NONE, 0, 10);
        assertEquals(List.of("voidcraft:cradle/station", "voidcraft:far"),
                report.rows().stream().map(row -> row.object().toString()).toList());
        assertEquals(0, report.rows().get(0).bearingDegrees());
        assertEquals(3_000, report.rows().get(0).distanceMetres());
        assertEquals(90, report.rows().get(1).bearingDegrees());
        assertEquals(SurveyFact.YES, report.rows().get(0).realized());
    }

    @Test
    @DisplayName("the limit cuts the list and says how many were left out")
    void limit() {
        SurveyReport report = SurveyReport.of(List.of(detected("a", 10, 0), detected("b", 20, 0),
                detected("c", 30, 0)), Optional.of(HERE), InstrumentReach.NONE, 0, 2);
        assertEquals(2, report.rows().size());
        assertEquals(1, report.omitted());
    }

    @Test
    @DisplayName("a ship nobody can place gets no bearing or distance at all")
    void unplaced() {
        SurveyReport report = SurveyReport.of(List.of(detected("a", 10, 0)), Optional.empty(), InstrumentReach.NONE,
                0, 5);
        assertEquals(-1, report.rows().get(0).distanceMetres());
        assertEquals(-1, report.rows().get(0).bearingDegrees());
    }

    @Test
    @DisplayName("the lines name the reach and the flare horizon, and never print a coordinate")
    void lines() {
        SurveyReport report = SurveyReport.of(List.of(station()), Optional.of(HERE),
                InstrumentReach.NONE.withBodySurvey(400_000, true).withLanes(0, 1, true), 12_000, 5);
        List<String> lines = report.lines();
        assertTrue(lines.get(0).contains("1 row"), lines.get(0));
        assertTrue(lines.stream().anyMatch(line -> line.contains("bodies 400 km, resolving")),
                String.join("\n", lines));
        assertTrue(lines.stream().anyMatch(line -> line.contains("flares 10 min ahead")), String.join("\n", lines));
        assertTrue(lines.stream().anyMatch(line -> line.contains("cradle/station") && line.contains("SURVEYED")
                && line.contains("3.0 km") && line.contains("built")), String.join("\n", lines));
        assertFalse(String.join("\n", lines).contains("1000"), "no coordinate is printed");
    }

    private static final CelestialKey LANE = new CelestialKey("voidcraft", "lane/sol-centauri");
    private static final CelestialKey SOL = new CelestialKey("voidcraft", "sol");

    @Test
    @DisplayName("her survey ahead in warp is in the report: each instrument's progress, and her finds newest first")
    void ahead() {
        WarpSurvey survey = new WarpSurvey(LANE, SOL, 100, 300, List.of(
                new WarpSurvey.Track(SurveyInstrument.PLANET_SCANNER, ComponentGrade.STRATEGIC, 300),
                new WarpSurvey.Track(SurveyInstrument.DEEP_PLANET_SCANNER, ComponentGrade.CAPITAL, 300)));
        List<ChartFind> finds = List.of(
                new ChartFind(new CelestialKey("voidcraft", "sol/earth"), ChartLevel.SURVEYED,
                        SurveyInstrument.PLANET_SCANNER, ComponentGrade.STRATEGIC, 120, LANE, SOL),
                new ChartFind(new CelestialKey("voidcraft", "sol/mars"), ChartLevel.RESOLVED,
                        SurveyInstrument.PLANET_SCANNER, ComponentGrade.STRATEGIC, 140, LANE, SOL));
        SurveyReport.Ahead ahead = SurveyReport.Ahead.of(Optional.of(survey), finds, 1);
        assertEquals(1, ahead.finds().size());
        assertEquals(1, ahead.omittedFinds());
        assertEquals("sol/mars", ahead.finds().get(0).destination().path(), "newest first");
        SurveyReport.Toward toward = ahead.survey().orElseThrow();
        assertEquals(SOL, toward.toward());
        assertEquals(List.of(new SurveyReport.Progress(SurveyInstrument.PLANET_SCANNER, ComponentGrade.STRATEGIC, 1000),
                new SurveyReport.Progress(SurveyInstrument.DEEP_PLANET_SCANNER, ComponentGrade.CAPITAL, 500)),
                toward.instruments());

        SurveyReport report = SurveyReport.of(List.of(), Optional.of(HERE), InstrumentReach.NONE, 0, 5, ahead);
        assertEquals(ahead, report.ahead());
        String text = String.join("\n", report.lines());
        assertTrue(text.contains("survey ahead in warp: toward voidcraft:sol by voidcraft:lane/sol-centauri"), text);
        assertTrue(text.contains("planet scanner STRATEGIC done") && text.contains("far planet scanner CAPITAL 50%"),
                text);
        assertTrue(text.contains("voidcraft:sol/mars RESOLVED by the planet scanner (STRATEGIC) at tick 140"), text);
        assertTrue(text.contains("1 older left out"), text);
        assertEquals(SurveyReport.Ahead.NONE, SurveyReport.of(List.of(), Optional.empty(), InstrumentReach.NONE, 0, 5)
                .ahead(), "a report without one has none");
        assertTrue(String.join("\n", SurveyReport.of(List.of(), Optional.empty(), InstrumentReach.NONE, 0, 5)
                .lines()).contains("survey ahead in warp: none"));
    }
}
