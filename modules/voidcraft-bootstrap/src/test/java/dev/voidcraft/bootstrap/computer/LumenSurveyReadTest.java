package dev.voidcraft.bootstrap.computer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.application.computer.ComputerTool;
import dev.voidcraft.application.computer.LumenCaller;
import dev.voidcraft.application.computer.ToolReply;
import dev.voidcraft.bootstrap.survey.SurveyLumenRead;
import dev.voidcraft.domain.navigation.InstrumentReach;
import dev.voidcraft.domain.survey.SurveyReport;
import dev.voidcraft.model.actor.ActorKey;
import dev.voidcraft.model.celestial.CelestialKey;
import dev.voidcraft.model.component.ComponentGrade;
import dev.voidcraft.model.computer.ComputerStatus;
import dev.voidcraft.model.content.ContentClass;
import dev.voidcraft.model.json.JsonValue;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.station.CommandDomain;
import dev.voidcraft.model.survey.SurveyEntry;
import dev.voidcraft.model.survey.SurveyInstrument;
import dev.voidcraft.model.survey.SurveyReading;
import dev.voidcraft.model.time.TickStamp;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** ADR-0184 D6: Lumen reads her own ship's survey log, as the inspection prints it, and never a coordinate. */
class LumenSurveyReadTest {

    private static final ShipKey SHIP = new ShipKey(8);

    @AfterEach
    void clear() {
        SurveyLumenRead.clear();
    }

    private static ComputerTool tool() {
        return new ReadTools(new SeatProjections(), ship -> null, ship -> null).all().stream()
                .filter(tool -> tool.descriptor().name().equals("survey_log")).findFirst().orElseThrow();
    }

    private static String read(ComputerTool tool, ShipKey ship) {
        LumenCaller caller = new LumenCaller(new ActorKey(1), "Ana", Optional.of(ship), ComputerStatus.NO_CORE,
                Optional.empty());
        ToolReply reply = tool.invoke(caller, JsonValue.object().put("limit", 5).build(), new TickStamp(1L));
        return reply.toString();
    }

    @Test
    @DisplayName("the survey_log tool reads her own log by bearing and distance, at a sensors seat")
    void readsHerOwnLog() {
        List<ShipKey> asked = new ArrayList<>();
        SurveyLumenRead.install((ship, limit) -> {
            asked.add(ship);
            SurveyEntry rock = SurveyEntry.first(SurveyReading.detected(new CelestialKey("voidcraft", "rock"),
                    ContentClass.ASTEROID, new WorldPoint(123_457, 100, 987_654 - 2_000), 250,
                    SurveyInstrument.SEARCH_ARRAY, ComponentGrade.STANDARD), 40);
            return Optional.of(SurveyReport.of(List.of(rock), Optional.of(new WorldPoint(123_457, 100, 987_654)),
                    InstrumentReach.NONE.withBodySurvey(100_000, false), 0, limit));
        });
        ComputerTool tool = tool();
        assertEquals(java.util.Set.of(CommandDomain.SENSORS), tool.descriptor().anyOf());
        String body = read(tool, SHIP);
        assertEquals(List.of(SHIP), asked, "only her own ship's log");
        assertTrue(body.contains("voidcraft") && body.contains("rock"), body);
        assertTrue(body.contains("2000"), "the distance: " + body);
        assertTrue(body.contains("bodies 100 km"), body);
        assertFalse(body.contains("123457") || body.contains("987654") || body.contains("985654"),
                "no coordinate: " + body);
    }

    @Test
    @DisplayName("with scanning in space off the tool says so instead of guessing")
    void off() {
        assertTrue(read(tool(), SHIP).contains("Scanning in space is off"));
    }

    @Test
    @DisplayName("her survey ahead in warp is shown by the same tool, with the sensor that found each chart")
    void showsTheSurveyAheadByItself() {
        CelestialKey lane = new CelestialKey("voidcraft", "lane/sol-centauri");
        CelestialKey sol = new CelestialKey("voidcraft", "sol");
        dev.voidcraft.model.survey.WarpSurvey survey = new dev.voidcraft.model.survey.WarpSurvey(lane, sol, 100, 300,
                List.of(new dev.voidcraft.model.survey.WarpSurvey.Track(SurveyInstrument.DEEP_PLANET_SCANNER,
                        ComponentGrade.CAPITAL, 300)));
        dev.voidcraft.model.survey.ChartFind mars = new dev.voidcraft.model.survey.ChartFind(
                new CelestialKey("voidcraft", "sol/mars"), dev.voidcraft.model.navigation.ChartLevel.SURVEYED,
                SurveyInstrument.DEEP_PLANET_SCANNER, ComponentGrade.CAPITAL, 140, lane, sol);
        SurveyLumenRead.install((ship, limit) -> Optional.of(SurveyReport.of(List.of(), Optional.empty(),
                InstrumentReach.NONE, 0, limit, SurveyReport.Ahead.of(Optional.of(survey), List.of(mars), limit))));
        String body = read(tool(), SHIP);
        assertTrue(body.contains("ahead"), body);
        assertTrue(body.contains("sol/mars") && body.contains("DEEP_PLANET_SCANNER") && body.contains("CAPITAL")
                && body.contains("140"), "the chart, the sensor, its class and when: " + body);
        assertTrue(body.contains("500"), "how far the far planet scanner has got: " + body);
    }
}
