package dev.voidcraft.client.schematic;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.gson.JsonObject;
import dev.voidcraft.client.bridge.ConsoleState;
import dev.voidcraft.client.bridge.ConsoleText;
import dev.voidcraft.client.hud.OverlayFixtures;
import dev.voidcraft.client.schematic.SensorFitReport.Fault;
import dev.voidcraft.client.schematic.SensorFitReport.Fit;
import dev.voidcraft.client.schematic.SensorFitReport.Kind;
import dev.voidcraft.client.schematic.SensorFitReport.Picture;
import dev.voidcraft.client.schematic.SystemsDisplayPresentation.Row;
import dev.voidcraft.client.schematic.SystemsDisplayPresentation.Section;
import dev.voidcraft.client.schematic.SystemsDisplayPresentation.TextRow;
import dev.voidcraft.contract.bridge.ScienceStationProjection;
import dev.voidcraft.contract.sensor.ScienceProjection;
import dev.voidcraft.contract.systems.ShipSystemsProjection;
import dev.voidcraft.contract.systems.SystemsComponentRow;
import dev.voidcraft.contract.systems.SystemsPowerFeed;
import dev.voidcraft.contract.systems.SystemsPowerSummary;
import dev.voidcraft.model.component.ComponentGrade;
import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.component.ComponentOperatingState;
import dev.voidcraft.model.power.PowerShedReason;
import dev.voidcraft.model.sensor.ContactState;
import dev.voidcraft.model.sensor.Provenance;
import dev.voidcraft.model.sensor.SensorMode;
import dev.voidcraft.model.shield.ShieldColour;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.survey.SurveyInstrumentClasses;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * The Captain's sensor readout follows the server's own rules for which sensors work, and never reads a blind ship's
 * empty picture as an empty sky.
 */
class SensorFitReportTest {

    private static final String SEARCH = Kind.SEARCH_ARRAY.typeId();
    private static final String SURVEY = Kind.SURVEY_ARRAY.typeId();
    private static final String WARP = Kind.WARP_SCANNER.typeId();
    private static final String PLANET = Kind.PLANET_SCANNER.typeId();
    private static final String REACTOR = "voidcraft:power/generator";

    @Test
    @DisplayName("every sensor type the game builds has a kind, and nothing else does")
    void kindsNameTheSensorTypes() {
        assertEquals("voidcraft:sensor/search_array", Kind.SEARCH_ARRAY.typeId());
        assertEquals("voidcraft:sensor/deep_planet_scanner", Kind.DEEP_PLANET_SCANNER.typeId());
        assertEquals("voidcraft:sensor/warp_scanner", Kind.WARP_SCANNER.typeId());
        assertEquals(Optional.of(Kind.SPACE_SENSOR), Kind.ofType("voidcraft:sensor/space_sensor"));
        assertEquals(Optional.empty(), Kind.ofType("voidcraft:ewar/jammer_array"));
        assertEquals(Optional.empty(), Kind.ofType("voidcraft:viewscreen/camera"));
        for (Kind kind : Kind.values()) {
            assertTrue(SystemsDisplayPresentation.familyOfType(kind.typeId()) == SchematicPalette.Family.SENSORS,
                    kind + " is drawn with the sensors");
        }
    }

    @Test
    @DisplayName("a survey instrument's least health is its class's own, from the shared table")
    void surveyHealthIsTheClassTable() {
        for (ComponentGrade grade : ComponentGrade.values()) {
            assertEquals(SurveyInstrumentClasses.Kind.SPACE_SENSOR.tuning(grade).minimumHealthPermille(),
                    Kind.SPACE_SENSOR.leastHealthPermille(grade));
            assertEquals(SurveyInstrumentClasses.Kind.STELLAR_SCANNER.tuning(grade).minimumHealthPermille(),
                    Kind.STELLAR_SCANNER.leastHealthPermille(grade));
        }
        assertEquals(500, Kind.WARP_SCANNER.leastHealthPermille(ComponentGrade.CAPITAL));
    }

    @Test
    @DisplayName("a sweep array works while served, in service and at its least health or more")
    void sweepRule() {
        assertEquals(Optional.empty(), SensorFitReport.faultOf(Kind.SEARCH_ARRAY, row(0, 1_000, fed(1_000))));
        // Any share of power at all serves it: the sweep asks whether it was served, not whether in full.
        assertEquals(Optional.empty(), SensorFitReport.faultOf(Kind.SEARCH_ARRAY, row(0, 1_000, fed(20))));
        assertEquals(Optional.of(Fault.UNPOWERED), SensorFitReport.faultOf(Kind.SEARCH_ARRAY, row(0, 1_000, fed(0))));
        // A row the last solve did not serve at all carries no feed.
        assertEquals(Optional.of(Fault.UNPOWERED),
                SensorFitReport.faultOf(Kind.SEARCH_ARRAY, row(0, 1_000, Optional.empty())));
        // The search array sweeps down to a fifth of its health, the survey array down to three tenths.
        assertEquals(Optional.empty(), SensorFitReport.faultOf(Kind.SEARCH_ARRAY, row(0, 210, fed(1_000))));
        assertEquals(Optional.of(Fault.AT_LIMIT), SensorFitReport.faultOf(Kind.SEARCH_ARRAY, row(0, 200, fed(1_000))));
        assertEquals(Optional.of(Fault.DAMAGED), SensorFitReport.faultOf(Kind.SEARCH_ARRAY, row(0, 190, fed(1_000))));
        assertEquals(Optional.of(Fault.DAMAGED), SensorFitReport.faultOf(Kind.SURVEY_ARRAY, row(0, 290, fed(1_000))));
        assertEquals(Optional.of(Fault.OFF_LINE), SensorFitReport.faultOf(Kind.SEARCH_ARRAY,
                new SystemsComponentRow(0, cell(0), 1_000, ComponentOperatingState.INOPERATIVE, fed(1_000))));
        assertEquals(Optional.of(Fault.DESTROYED), SensorFitReport.faultOf(Kind.SEARCH_ARRAY,
                new SystemsComponentRow(0, cell(0), 0, ComponentOperatingState.DESTROYED, Optional.empty())));
        // Degraded still sweeps: the return is weaker, not gone.
        assertEquals(Optional.empty(), SensorFitReport.faultOf(Kind.SEARCH_ARRAY,
                new SystemsComponentRow(0, cell(0), 600, ComponentOperatingState.DEGRADED, fed(1_000))));
    }

    @Test
    @DisplayName("a warp scanner reads at half its health or more, and a wreck of none is destroyed")
    void warpRule() {
        assertEquals(Optional.empty(), SensorFitReport.faultOf(Kind.WARP_SCANNER, row(0, 510, fed(1_000))));
        assertEquals(Optional.of(Fault.AT_LIMIT), SensorFitReport.faultOf(Kind.WARP_SCANNER, row(0, 500, fed(1_000))));
        assertEquals(Optional.of(Fault.DAMAGED), SensorFitReport.faultOf(Kind.WARP_SCANNER, row(0, 490, fed(1_000))));
        assertEquals(Optional.of(Fault.DESTROYED), SensorFitReport.faultOf(Kind.WARP_SCANNER, row(0, 0, fed(1_000))));
    }

    @Test
    @DisplayName("a health fed exactly at the least is at its limit in every kind and class, a step off it is not")
    void atTheLimit() {
        for (Kind kind : Kind.values()) {
            for (ComponentGrade grade : ComponentGrade.values()) {
                int least = kind.leastHealthPermille(grade);
                String name = kind + " " + grade;
                assertEquals(Optional.of(Fault.AT_LIMIT), SensorFitReport.faultOf(kind, graded(least, grade)), name);
                assertEquals(Optional.empty(), SensorFitReport.faultOf(kind, graded(least + 10, grade)), name);
                assertEquals(Optional.of(Fault.DAMAGED), SensorFitReport.faultOf(kind, graded(least - 10, grade)),
                        name);
                // Unpowered is certain, so it is named before a health that only may be too little.
                assertEquals(Optional.of(Fault.UNPOWERED), SensorFitReport.faultOf(kind,
                        new SystemsComponentRow(0, cell(0), least, ComponentOperatingState.OPERATIONAL, fed(0),
                                grade)), name);
            }
        }
    }

    @Test
    @DisplayName("an array at its limit is said so, is not counted as seeing, and leaves her uncertain, not blind")
    void atTheLimitIsNeverProof() {
        SensorFitReport edge = report(List.of(SEARCH), List.of(row(0, 200, fed(1_000))), 0, report());
        assertEquals(Picture.UNCERTAIN, edge.picture());
        assertEquals(Optional.empty(), edge.blindBy(), "she may see, so she is not called blind");
        assertEquals(ConsoleState.WARNING, edge.headline().state());
        assertEquals("voidcraft.captain.sensors.uncertain", edge.headline().text().key());
        assertEquals(0, fit(edge, Kind.SEARCH_ARRAY).working());
        assertEquals(1, fit(edge, Kind.SEARCH_ARRAY).faults().get(Fault.AT_LIMIT));
        assertTrue(rowKeys(edge.sections()).contains("voidcraft.captain.sensors.fault.at_limit"));
        assertEquals(ConsoleState.WARNING, Fault.AT_LIMIT.state());
        assertFalse(saysNoContacts(edge));
        assertEquals("voidcraft.systems.chip.dash", edge.chip().value().key());

        SensorFitReport oneSure = report(List.of(SEARCH, SURVEY),
                List.of(row(0, 200, fed(1_000)), row(1, 1_000, fed(1_000))), 0, report());
        assertEquals(Picture.SEEING, oneSure.picture());
        assertEquals(List.of(1, 2), oneSure.headline().text().args(), "the one at its limit is not counted working");
        assertEquals(ConsoleState.WARNING, oneSure.headline().state());
        assertEquals(0, fit(oneSure, Kind.SEARCH_ARRAY).weakened(), "an array at its limit is not a weakened sweep");

        SensorFitReport limitAndDead = report(List.of(SEARCH), List.of(row(0, 200, fed(1_000)),
                new SystemsComponentRow(0, cell(0), 0, ComponentOperatingState.DESTROYED, Optional.empty())), 0,
                report());
        assertEquals(Picture.UNCERTAIN, limitAndDead.picture(), "one that may work keeps her from reading blind");
    }

    @Test
    @DisplayName("an uncertain or unlisted picture with nothing held never reads as an empty sky, in rows or chip")
    void uncertainIsNotAnEmptySky() {
        SensorFitReport capped = report(List.of(SEARCH), List.of(row(0, 1_000, fed(0))), 40, report());
        SensorFitReport edge = report(List.of(SEARCH), List.of(row(0, 200, fed(1_000))), 0, report());
        SensorFitReport unlisted = report(List.of(REACTOR), List.of(row(0, 1_000, fed(1_000))), 40, report());
        for (SensorFitReport report : List.of(capped, edge, unlisted)) {
            String name = report.picture().name();
            Set<String> rows = keys(report.contactRows());
            assertFalse(rows.contains("voidcraft.systems.contacts.none"), name + " says the sky is empty: " + rows);
            assertTrue(rows.contains("voidcraft.captain.sensors.holds_none"), name + ": " + rows);
            assertTrue(report.contactRows().stream().noneMatch(row -> row.state() == ConsoleState.NORMAL),
                    name + " draws nothing held as all well");
            assertEquals("voidcraft.systems.chip.dash", report.chip().value().key(), name + " shows a figure");
            assertFalse(report.chip().state() == ConsoleState.NORMAL, name);
        }
        assertEquals(Picture.UNCERTAIN, capped.picture());
        assertEquals(Picture.NOT_LISTED, unlisted.picture());

        // What the report holds is still said, as the report's own figure.
        ScienceProjection one = OverlayFixtures.report().with(OverlayFixtures.contact(1).build()).build();
        SensorFitReport unlistedHolding = report(List.of(REACTOR), List.of(row(0, 1_000, fed(1_000))), 40,
                Optional.of(one));
        assertEquals(List.of(1), unlistedHolding.chip().value().args());
        assertTrue(keys(unlistedHolding.contactRows()).contains("voidcraft.captain.sensors.held"));
        SensorFitReport cappedHolding = report(List.of(SEARCH), List.of(row(0, 1_000, fed(0))), 40, Optional.of(one));
        assertTrue(keys(cappedHolding.contactRows()).contains("voidcraft.captain.sensors.held"));
        assertEquals("voidcraft.systems.chip.dash", cappedHolding.chip().value().key(),
                "no listed array works, so the chip makes no count of what she watches");
    }

    @Test
    @DisplayName("on a capped list the seeing figure says it is of the listed arrays")
    void seeingOfTheListed() {
        SensorFitReport whole = report(List.of(SEARCH), List.of(row(0, 1_000, fed(1_000))), 0, report());
        assertEquals("voidcraft.captain.sensors.seeing", whole.headline().text().key());
        SensorFitReport capped = report(List.of(SEARCH), List.of(row(0, 1_000, fed(1_000)), row(0, 1_000, fed(0))),
                12, report());
        assertEquals(Picture.SEEING, capped.picture());
        assertEquals("voidcraft.captain.sensors.seeing_listed", capped.headline().text().key());
        assertEquals(List.of(1, 2), capped.headline().text().args());
    }

    @Test
    @DisplayName("the display's chips keep their order and only the Sensors chip is this report's")
    void onChips() {
        ShipSystemsProjection systems = projection(List.of(SEARCH), List.of(row(0, 1_000, fed(0))), 0);
        List<SystemsDisplayChips.Chip> display = SystemsDisplayChips.of(systems, new int[0], Optional.of(0));
        SensorFitReport blind = SensorFitReport.of(Optional.of(systems), Optional.empty(), report());
        List<SystemsDisplayChips.Chip> shown = blind.onChips(display);
        assertEquals(display.size(), shown.size());
        int sensors = 0;
        for (int i = 0; i < display.size(); i++) {
            assertEquals(display.get(i).mode(), shown.get(i).mode());
            if (display.get(i).mode() == SystemsDisplayMode.SENSORS) {
                sensors++;
                assertEquals("voidcraft.systems.chip.count", display.get(i).value().key(),
                        "the display's own chip counts contacts, which reads 0 for a blind ship");
                assertEquals(blind.chip(), shown.get(i));
                assertEquals("voidcraft.systems.chip.dash", shown.get(i).value().key());
            } else {
                assertEquals(display.get(i), shown.get(i));
            }
        }
        assertEquals(1, sensors);
    }

    @Test
    @DisplayName("no sensor of any kind: NO SENSORS FITTED")
    void noneFitted() {
        SensorFitReport report = report(List.of(REACTOR), List.of(row(0, 1_000, fed(1_000))), 0, report());
        assertEquals(Picture.NO_SENSORS, report.picture());
        assertEquals("voidcraft.captain.sensors.none_fitted", report.headline().text().key());
        assertFalse(saysNoContacts(report), "a ship with nothing to see with never says there is nothing to see");
        assertEquals("voidcraft.systems.chip.dash", report.chip().value().key());
    }

    @Test
    @DisplayName("every array unpowered: BLIND, and why, never a plain zero")
    void blindUnpowered() {
        SensorFitReport report = report(List.of(SEARCH, SURVEY),
                List.of(row(0, 1_000, fed(0)), row(1, 1_000, Optional.empty())), 0, report());
        assertEquals(Picture.BLIND, report.picture());
        assertEquals(Optional.of(Fault.UNPOWERED), report.blindBy());
        assertEquals(ConsoleState.CRITICAL, report.headline().state());
        assertEquals("voidcraft.captain.sensors.blind_by", report.headline().text().key());
        assertEquals("voidcraft.captain.sensors.reason.unpowered",
                ((ConsoleText) report.headline().text().args().get(0)).key());
        assertFalse(saysNoContacts(report));
        assertTrue(keys(report.contactRows()).contains("voidcraft.captain.sensors.sees_no_ships"));
        assertEquals("voidcraft.systems.chip.dash", report.chip().value().key());
        assertEquals(ConsoleState.CRITICAL, report.chip().state());
    }

    @Test
    @DisplayName("blind, with an ally's shared contacts and old tracks: each said for what it is")
    void blindButShared() {
        ScienceProjection science = OverlayFixtures.report()
                .with(OverlayFixtures.contact(1).provenance(Provenance.ALLY_SHARED).build(),
                        OverlayFixtures.contact(2).state(ContactState.STALE).build(),
                        OverlayFixtures.contact(3).build(),
                        OverlayFixtures.contact(4).state(ContactState.LOST).build())
                .build();
        SensorFitReport report = report(List.of(SEARCH),
                List.of(new SystemsComponentRow(0, cell(0), 0, ComponentOperatingState.DESTROYED, Optional.empty())),
                0, Optional.of(science));
        assertEquals(Picture.BLIND, report.picture());
        assertEquals(Optional.of(Fault.DESTROYED), report.blindBy());
        assertEquals(new SensorFitReport.Contacts(1, 1, 1), report.contacts().orElseThrow());
        Set<String> rows = keys(report.contactRows());
        assertTrue(rows.contains("voidcraft.captain.sensors.fading"), rows.toString());
        assertTrue(rows.contains("voidcraft.captain.sensors.shared"), rows.toString());
        assertTrue(rows.contains("voidcraft.captain.sensors.stale"), rows.toString());
        assertFalse(rows.contains("voidcraft.captain.sensors.held"), "a blind ship holds nothing of her own");
    }

    @Test
    @DisplayName("one array of three working: seeing, the count of what holds the picture, and why the others do not")
    void seeing() {
        ScienceProjection science = OverlayFixtures.report().with(OverlayFixtures.contact(1).build()).build();
        SensorFitReport report = report(List.of(SEARCH, SURVEY),
                List.of(row(0, 900, fed(1_000)), row(0, 100, fed(1_000)), row(1, 1_000, fed(0))), 0,
                Optional.of(science));
        assertEquals(Picture.SEEING, report.picture());
        assertEquals(ConsoleState.WARNING, report.headline().state());
        assertEquals(List.of(1, 3), report.headline().text().args());
        Fit search = fit(report, Kind.SEARCH_ARRAY);
        assertEquals(2, search.fitted());
        assertEquals(1, search.working());
        assertEquals(1, search.weakened(), "a working array below full health sweeps weaker");
        assertEquals(1, search.faults().get(Fault.DAMAGED));
        assertEquals(1, fit(report, Kind.SURVEY_ARRAY).faults().get(Fault.UNPOWERED));
        assertTrue(keys(report.contactRows()).contains("voidcraft.captain.sensors.held"));
        assertEquals(List.of(1), report.chip().value().args());
    }

    @Test
    @DisplayName("seeing with nothing held is an empty sky, and only then")
    void emptySky() {
        SensorFitReport report = report(List.of(SEARCH), List.of(row(0, 1_000, fed(1_000))), 0, report());
        assertEquals(Picture.SEEING, report.picture());
        assertTrue(saysNoContacts(report));
    }

    @Test
    @DisplayName("a capped component list never claims she carries no sensors, nor that she is blind")
    void omittedComponents() {
        SensorFitReport none = report(List.of(REACTOR), List.of(row(0, 1_000, fed(1_000))), 40, report());
        assertEquals(Picture.NOT_LISTED, none.picture());
        assertTrue(rowKeys(none.sections()).contains("voidcraft.captain.sensors.omitted"));
        SensorFitReport down = report(List.of(SEARCH), List.of(row(0, 1_000, fed(0))), 40, report());
        assertEquals(Picture.UNCERTAIN, down.picture());
        assertEquals(Optional.empty(), down.blindBy());
    }

    @Test
    @DisplayName("survey instruments and warp scanners are sensors, but not ones that see ships")
    void noShipSensors() {
        SensorFitReport report = report(List.of(PLANET, WARP),
                List.of(row(0, 1_000, fed(1_000)), row(1, 1_000, fed(1_000))), 0, report());
        assertEquals(Picture.NO_SHIP_SENSORS, report.picture());
        Set<String> titles = new TreeSet<>();
        report.sections().forEach(section -> titles.add(section.title().key()));
        assertTrue(titles.contains("voidcraft.captain.sensors.section.survey"));
        assertTrue(titles.contains("voidcraft.captain.sensors.section.warp"));
        assertFalse(titles.contains("voidcraft.captain.sensors.section.ship"));
        assertFalse(saysNoContacts(report));
    }

    @Test
    @DisplayName("the arrays' modes are shown only when the seat is sent them")
    void modes() {
        List<String> types = List.of(SEARCH);
        List<SystemsComponentRow> rows = List.of(row(0, 1_000, fed(1_000)), row(0, 1_000, fed(1_000)));
        SensorFitReport unsent = SensorFitReport.of(Optional.of(projection(types, rows, 0)),
                Optional.of(ScienceStationProjection.omitted()), Optional.empty());
        assertEquals(Optional.empty(), unsent.modes());
        assertTrue(rowKeys(unsent.sections()).contains("voidcraft.captain.sensors.modes_not_sent"));
        ScienceStationProjection sent = new ScienceStationProjection(true, List.of(
                new ScienceStationProjection.SensorArrayRow(new ComponentKey(1), SensorMode.ACTIVE),
                new ScienceStationProjection.SensorArrayRow(new ComponentKey(2), SensorMode.PASSIVE)));
        SensorFitReport told = SensorFitReport.of(Optional.of(projection(types, rows, 0)), Optional.of(sent),
                Optional.empty());
        assertEquals(Optional.of(new SensorFitReport.Modes(1, 1, 0)), told.modes());
        Set<String> keys = rowKeys(told.sections());
        assertTrue(keys.contains("voidcraft.captain.sensors.mode.active"));
        assertTrue(keys.contains("voidcraft.captain.sensors.mode.passive"));
        assertFalse(keys.contains("voidcraft.captain.sensors.mode.focused"));
    }

    @Test
    @DisplayName("no feed says so, and nothing is guessed")
    void noFeed() {
        SensorFitReport report = SensorFitReport.of(Optional.empty(), Optional.empty(), Optional.empty());
        assertEquals(Picture.NO_FEED, report.picture());
        assertEquals("voidcraft.systems.no_feed", report.headline().text().key());
        assertEquals(1, report.sections().size());
    }

    @Test
    @DisplayName("every line the report can say has an English string")
    void everyKeyHasAString() throws IOException {
        JsonObject lang = SystemsFixtures.lang();
        Set<String> missing = new TreeSet<>();
        List<SensorFitReport> reports = new ArrayList<>();
        ScienceProjection busy = OverlayFixtures.report()
                .with(OverlayFixtures.contact(1).provenance(Provenance.CREW_SHARED).build(),
                        OverlayFixtures.contact(2).state(ContactState.STALE).build(),
                        OverlayFixtures.contact(3).build())
                .build();
        List<String> every = new ArrayList<>();
        for (Kind kind : Kind.values()) {
            every.add(kind.typeId());
        }
        List<SystemsComponentRow> rows = new ArrayList<>();
        for (int i = 0; i < every.size(); i++) {
            rows.add(row(i, 1_000, fed(1_000)));
            rows.add(row(i, 800, fed(1_000)));
            rows.add(row(i, 10, fed(1_000)));
            rows.add(row(i, 1_000, fed(0)));
            rows.add(new SystemsComponentRow(i, cell(i), 1_000, ComponentOperatingState.INOPERATIVE, fed(1_000)));
            rows.add(new SystemsComponentRow(i, cell(i), 0, ComponentOperatingState.DESTROYED, Optional.empty()));
        }
        ScienceStationProjection modes = new ScienceStationProjection(true, List.of(
                new ScienceStationProjection.SensorArrayRow(new ComponentKey(1), SensorMode.ACTIVE),
                new ScienceStationProjection.SensorArrayRow(new ComponentKey(2), SensorMode.PASSIVE),
                new ScienceStationProjection.SensorArrayRow(new ComponentKey(3), SensorMode.FOCUSED)));
        reports.add(SensorFitReport.of(Optional.of(projection(every, rows, 3)), Optional.of(modes), Optional.of(busy)));
        reports.add(SensorFitReport.of(Optional.of(projection(every, rows, 0)), Optional.empty(), Optional.empty()));
        reports.add(SensorFitReport.of(Optional.empty(), Optional.empty(), Optional.empty()));
        reports.add(report(List.of(REACTOR), List.of(row(0, 1_000, fed(1_000))), 0, report()));
        reports.add(report(List.of(REACTOR), List.of(row(0, 1_000, fed(1_000))), 1, Optional.of(busy)));
        reports.add(report(List.of(PLANET), List.of(row(0, 1_000, fed(1_000))), 0, Optional.of(busy)));
        reports.add(report(List.of(SEARCH), List.of(row(0, 1_000, fed(0))), 0, Optional.of(busy)));
        reports.add(report(List.of(SEARCH), List.of(row(0, 1_000, fed(0))), 2, Optional.of(busy)));
        reports.add(report(List.of(SEARCH), List.of(row(0, 1_000, fed(1_000))), 0, report()));
        reports.add(report(List.of(SEARCH), List.of(row(0, 1_000, fed(1_000))), 5, report()));
        reports.add(report(List.of(SEARCH), List.of(row(0, 200, fed(1_000))), 0, report()));
        reports.add(report(List.of(REACTOR), List.of(row(0, 1_000, fed(1_000))), 1, report()));
        for (SensorFitReport report : reports) {
            for (Section section : report.sections()) {
                SystemsFixtures.collectMissing(section.title(), lang, missing);
                for (Row row : section.rows()) {
                    SystemsFixtures.collectMissing(((TextRow) row).text(), lang, missing);
                }
            }
            SystemsFixtures.collectMissing(report.chip().value(), lang, missing);
            SystemsFixtures.collectMissing(report.chip().detail(), lang, missing);
        }
        for (Fault fault : Fault.values()) {
            SystemsFixtures.collectMissing(ConsoleText.of(fault.reasonKey()), lang, missing);
        }
        assertTrue(missing.isEmpty(), "keys with no English string: " + missing);
    }

    // ---------------------------------------------------------------------------------------------

    private static Optional<ScienceProjection> report() {
        return Optional.of(OverlayFixtures.report().build());
    }

    private static SensorFitReport report(List<String> types, List<SystemsComponentRow> rows, int omitted,
            Optional<ScienceProjection> science) {
        return SensorFitReport.of(Optional.of(projection(types, rows, omitted)), Optional.empty(), science);
    }

    static ShipSystemsProjection projection(List<String> types, List<SystemsComponentRow> rows, int omitted) {
        return new ShipSystemsProjection(types, rows, omitted, List.of(), SystemsPowerSummary.unavailable(),
                List.of(), 0, List.of(), 0, List.of(), 0, List.of(), 0, ShieldColour.DEFAULT);
    }

    static SystemsComponentRow row(int type, int health, Optional<SystemsPowerFeed> power) {
        return new SystemsComponentRow(type, cell(type), health, ComponentOperatingState.OPERATIONAL, power);
    }

    private static SystemsComponentRow graded(int health, ComponentGrade grade) {
        return new SystemsComponentRow(0, cell(0), health, ComponentOperatingState.OPERATIONAL, fed(1_000), grade);
    }

    static Optional<SystemsPowerFeed> fed(int servedPermille) {
        return Optional.of(new SystemsPowerFeed(1_000, servedPermille,
                servedPermille == 1_000 ? PowerShedReason.NONE : PowerShedReason.PRIORITY));
    }

    private static BlockCell cell(int i) {
        return new BlockCell(i, 0, 0);
    }

    private static Fit fit(SensorFitReport report, Kind kind) {
        return report.fits().stream().filter(fit -> fit.kind() == kind).findFirst().orElseThrow();
    }

    private static boolean saysNoContacts(SensorFitReport report) {
        return keys(report.contactRows()).contains("voidcraft.systems.contacts.none")
                || report.chip().detail().key().equals("voidcraft.systems.contacts.none");
    }

    private static Set<String> keys(List<TextRow> rows) {
        Set<String> keys = new TreeSet<>();
        rows.forEach(row -> keys.add(row.text().key()));
        return keys;
    }

    private static Set<String> rowKeys(List<Section> sections) {
        Set<String> keys = new TreeSet<>();
        for (Section section : sections) {
            for (Row row : section.rows()) {
                keys.add(((TextRow) row).text().key());
            }
        }
        return keys;
    }
}
