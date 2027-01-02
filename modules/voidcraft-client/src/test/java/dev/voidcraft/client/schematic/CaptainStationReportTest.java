package dev.voidcraft.client.schematic;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.gson.JsonObject;
import dev.voidcraft.client.bridge.ConsoleState;
import dev.voidcraft.client.bridge.ConsoleText;
import dev.voidcraft.client.schematic.CaptainStationReport.Crew;
import dev.voidcraft.client.schematic.CaptainStationReport.Row;
import dev.voidcraft.client.schematic.CaptainStationReport.Station;
import dev.voidcraft.contract.bridge.BridgeAlertProjection;
import dev.voidcraft.contract.bridge.BridgeReadoutProjection;
import dev.voidcraft.contract.bridge.DamageControlStationProjection;
import dev.voidcraft.contract.bridge.EngineeringStationProjection;
import dev.voidcraft.contract.bridge.HelmStationProjection;
import dev.voidcraft.contract.bridge.ScienceStationProjection;
import dev.voidcraft.contract.bridge.TacticalStationProjection;
import dev.voidcraft.contract.station.ControlLeaseProjection;
import dev.voidcraft.contract.station.StationSessionProjection;
import dev.voidcraft.contract.systems.ShipSystemsProjection;
import dev.voidcraft.contract.systems.SystemsComponentRow;
import dev.voidcraft.contract.systems.SystemsPowerSummary;
import dev.voidcraft.contract.systems.SystemsReactorRow;
import dev.voidcraft.contract.systems.SystemsShieldFace;
import dev.voidcraft.model.component.ComponentGrade;
import dev.voidcraft.model.component.ComponentOperatingState;
import dev.voidcraft.model.helm.HelmStatus;
import dev.voidcraft.model.power.ReactorMode;
import dev.voidcraft.model.power.ThermalAlarmLevel;
import dev.voidcraft.model.shield.ShieldColour;
import dev.voidcraft.model.shield.ShieldRegion;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.station.SessionState;
import dev.voidcraft.model.station.StationAccessMode;
import dev.voidcraft.model.station.StationRole;
import dev.voidcraft.model.station.StationRoles;
import dev.voidcraft.model.transporter.TransporterShipStatus;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * AT EVERY STATION reads only what the Captain's seat is sent: its roster, the whole-ship systems feed, and a station's
 * own detail only when the server lent the seat that station's domain.
 */
class CaptainStationReportTest {

    private static final List<String> TYPES = List.of("voidcraft:propulsion/thruster", "voidcraft:weapon/beam_mount",
            "voidcraft:sensor/search_array", "voidcraft:power/generator");
    private static final int THRUSTER = 0;
    private static final int BEAM = 1;
    private static final int SEARCH = 2;

    @Test
    @DisplayName("before anything arrives every station says NO REPORT, and the roster is not guessed")
    void nothingArrived() {
        CaptainStationReport report = CaptainStationReport.of(Optional.empty(), Optional.empty(),
                SensorFitReport.of(Optional.empty(), Optional.empty(), Optional.empty()), Optional.empty());
        assertEquals(List.of(Station.HELM, Station.TACTICAL, Station.ENGINEERING, Station.SCIENCE,
                Station.DAMAGE_CONTROL), stations(report));
        for (Row row : report.rows()) {
            assertEquals(Crew.NO_REPORT, row.crew(), row.station().name());
            if (row.station() != Station.SCIENCE) {
                assertEquals("voidcraft.captain.station.no_report", row.value().key(), row.station().name());
            }
        }
        assertEquals("voidcraft.systems.no_feed", row(report, Station.SCIENCE).value().key());
    }

    @Test
    @DisplayName("the Captain's own readout brings the roster and no station's detail: lines are the systems feed's")
    void captainsReadout() {
        ShipSystemsProjection systems = projection(List.of(
                row(THRUSTER, ComponentOperatingState.OPERATIONAL),
                row(THRUSTER, ComponentOperatingState.DESTROYED),
                row(BEAM, ComponentOperatingState.OPERATIONAL),
                row(SEARCH, ComponentOperatingState.OPERATIONAL)), 0,
                faces(1), 3, 1);
        BridgeReadoutProjection readout = readout(List.of(
                seat(StationRoles.HELM, SessionState.OPEN, true),
                seat(StationRoles.TACTICAL, SessionState.OPEN, false),
                seat(StationRoles.SCIENCE, SessionState.SUSPENDED, false)), 0);
        CaptainStationReport report = report(readout, systems, Optional.empty());

        Row helm = row(report, Station.HELM);
        assertEquals("voidcraft.captain.station.helm.engines", helm.value().key());
        assertEquals(List.of(1, 2), helm.value().args());
        assertEquals(ConsoleState.CRITICAL, helm.state(), "a lost engine is critical, not a dimmed count");
        assertEquals(Crew.AT_CONTROLS, helm.crew());

        Row tactical = row(report, Station.TACTICAL);
        assertEquals("voidcraft.captain.station.tactical.both", tactical.value().key());
        assertEquals(List.of(5, 6, 1, 1), tactical.value().args());
        assertEquals(ConsoleState.WARNING, tactical.state());
        assertEquals(Crew.MANNED, tactical.crew());

        assertEquals(Crew.UNMANNED, row(report, Station.ENGINEERING).crew());
        assertEquals("voidcraft.captain.station.engineering.unsolved", row(report, Station.ENGINEERING).value().key());
        assertEquals(Crew.SUSPENDED, row(report, Station.SCIENCE).crew());
        assertEquals("voidcraft.captain.sensors.seeing", row(report, Station.SCIENCE).value().key());

        Row damage = row(report, Station.DAMAGE_CONTROL);
        assertEquals("voidcraft.captain.station.damage.hull", damage.value().key());
        assertEquals(List.of(3, 1), damage.value().args());
        assertEquals(ConsoleState.CRITICAL, damage.state());
    }

    @Test
    @DisplayName("a capped roster, or a seat it could not name, never proves a station empty")
    void cappedRoster() {
        BridgeReadoutProjection capped = readout(List.of(), 2);
        assertEquals(Crew.NOT_LISTED, CaptainStationReport.crewOf(Optional.of(capped), StationRoles.HELM));
        BridgeReadoutProjection unnamed = readout(List.of(new StationSessionProjection(true, Optional.empty(),
                Optional.of(SessionState.OPEN), Optional.of(StationAccessMode.PHYSICAL), false, Optional.empty())), 0);
        assertEquals(Crew.NOT_LISTED, CaptainStationReport.crewOf(Optional.of(unnamed), StationRoles.HELM));
        assertEquals(Crew.UNMANNED, CaptainStationReport.crewOf(Optional.of(readout(List.of(), 0)), StationRoles.HELM));
        assertEquals(Crew.NO_REPORT, CaptainStationReport.crewOf(Optional.empty(), StationRoles.HELM));
    }

    @Test
    @DisplayName("a feed that could not list her engines says NO REPORT rather than that she has none")
    void omittedEquipment() {
        ShipSystemsProjection listed = projection(List.of(row(SEARCH, ComponentOperatingState.OPERATIONAL)), 0,
                List.of(), 0, 0);
        assertEquals("voidcraft.captain.station.helm.no_engines",
                row(report(readout(List.of(), 0), listed, Optional.empty()), Station.HELM).value().key());
        ShipSystemsProjection capped = projection(List.of(row(SEARCH, ComponentOperatingState.OPERATIONAL)), 5,
                List.of(), 0, 0);
        assertEquals("voidcraft.captain.station.no_report",
                row(report(readout(List.of(), 0), capped, Optional.empty()), Station.HELM).value().key());
    }

    @Test
    @DisplayName("on a capped component list every count taken from it says it is of the listed parts only")
    void cappedCounts() {
        ShipSystemsProjection capped = projection(List.of(
                row(THRUSTER, ComponentOperatingState.OPERATIONAL),
                row(THRUSTER, ComponentOperatingState.OPERATIONAL),
                row(BEAM, ComponentOperatingState.OPERATIONAL),
                row(SEARCH, ComponentOperatingState.OPERATIONAL)), 7, faces(0), 0, 0);
        CaptainStationReport report = report(readout(List.of(), 0), capped, Optional.empty());
        Row helm = row(report, Station.HELM);
        assertEquals("voidcraft.captain.station.helm.engines_listed", helm.value().key());
        assertEquals(List.of(2, 2), helm.value().args());
        Row tactical = row(report, Station.TACTICAL);
        assertEquals("voidcraft.captain.station.tactical.both_listed", tactical.value().key());
        assertEquals(List.of(6, 6, 1, 1), tactical.value().args());
        Row science = row(report, Station.SCIENCE);
        assertEquals("voidcraft.captain.sensors.seeing_listed", science.value().key());
        assertEquals(List.of(1, 1), science.value().args());

        ShipSystemsProjection whole = projection(capped.components(), 0, faces(0), 0, 0);
        CaptainStationReport listed = report(readout(List.of(), 0), whole, Optional.empty());
        assertEquals("voidcraft.captain.station.helm.engines", row(listed, Station.HELM).value().key());
        assertEquals("voidcraft.captain.station.tactical.both", row(listed, Station.TACTICAL).value().key());
        assertEquals("voidcraft.captain.sensors.seeing", row(listed, Station.SCIENCE).value().key());
    }

    @Test
    @DisplayName("no weapon on a capped list is not proof she is unarmed")
    void cappedArms() {
        List<SystemsComponentRow> thrusters = List.of(row(THRUSTER, ComponentOperatingState.OPERATIONAL));
        Row shielded = row(report(readout(List.of(), 0), projection(thrusters, 3, faces(2), 0, 0), Optional.empty()),
                Station.TACTICAL);
        assertEquals("voidcraft.captain.station.tactical.shields_unlisted", shielded.value().key());
        assertEquals(List.of(4, 6), shielded.value().args());
        assertEquals(ConsoleState.WARNING, shielded.state(), "two faces down");
        Row bare = row(report(readout(List.of(), 0), projection(thrusters, 3, List.of(), 0, 0), Optional.empty()),
                Station.TACTICAL);
        assertEquals("voidcraft.captain.station.tactical.no_shields_unlisted", bare.value().key());
        List<SystemsComponentRow> gun = List.of(row(BEAM, ComponentOperatingState.DESTROYED));
        Row armed = row(report(readout(List.of(), 0), projection(gun, 3, List.of(), 0, 0), Optional.empty()),
                Station.TACTICAL);
        assertEquals("voidcraft.captain.station.tactical.arms_only_listed", armed.value().key());
        assertEquals(List.of(0, 1), armed.value().args());
        assertEquals(ConsoleState.CRITICAL, armed.state());
    }

    @Test
    @DisplayName("who is at a station: the controls over a seat, a seat over a suspended one, and never a guess")
    void crewWords() throws IOException {
        StationRole helm = StationRoles.HELM;
        assertEquals(Crew.AT_CONTROLS, crew(List.of(seat(helm, SessionState.OPEN, false),
                seat(helm, SessionState.OPEN, true)), 0));
        assertEquals(Crew.MANNED, crew(List.of(seat(helm, SessionState.SUSPENDED, false),
                seat(helm, SessionState.OPEN, false)), 0));
        assertEquals(Crew.SUSPENDED, crew(List.of(seat(helm, SessionState.SUSPENDED, true)), 0),
                "a suspended seat does not hold the controls, whatever it last held");
        assertEquals(Crew.UNMANNED, crew(List.of(seat(StationRoles.TACTICAL, SessionState.OPEN, true)), 0),
                "another station's crew is not at this one");
        assertEquals(Crew.MANNED, crew(List.of(seat(helm, SessionState.OPEN, false)), 4),
                "a seat the capped roster did list still proves the station manned");
        assertEquals(Crew.NOT_LISTED, crew(List.of(seat(StationRoles.TACTICAL, SessionState.OPEN, false)), 4));
        JsonObject lang = SystemsFixtures.lang();
        assertEquals("At the controls", lang.get(Crew.AT_CONTROLS.key()).getAsString());
        assertEquals("Manned", lang.get(Crew.MANNED.key()).getAsString());
        assertEquals("Seat suspended", lang.get(Crew.SUSPENDED.key()).getAsString());
        assertEquals("Unmanned", lang.get(Crew.UNMANNED.key()).getAsString());
        assertEquals("Crew not listed", lang.get(Crew.NOT_LISTED.key()).getAsString());
        assertEquals("No report", lang.get(Crew.NO_REPORT.key()).getAsString());
    }

    @Test
    @DisplayName("a scrammed reactor on the systems feed is Engineering's line, before the supply")
    void scram() {
        ShipSystemsProjection systems = new ShipSystemsProjection(TYPES, List.of(), 0, List.of(),
                new SystemsPowerSummary(true, 1, 0, 1_000, 0, 500, 0, 0, 0),
                List.of(new SystemsReactorRow(new BlockCell(0, 0, 0), ReactorMode.SCRAMMED, 1_000, 0, 100,
                        ThermalAlarmLevel.NOMINAL)),
                0, List.of(), 0, List.of(), 0, List.of(), 0, ShieldColour.DEFAULT);
        Row row = row(report(readout(List.of(), 0), systems, Optional.empty()), Station.ENGINEERING);
        assertEquals("voidcraft.captain.station.engineering.scrammed", row.value().key());
        assertEquals(ConsoleState.CRITICAL, row.state());
    }

    @Test
    @DisplayName("a solved supply reads as the share of demand served")
    void supply() {
        ShipSystemsProjection systems = new ShipSystemsProjection(TYPES, List.of(), 0, List.of(),
                new SystemsPowerSummary(true, 1, 0, 1_000, 500, 1_000, 500, 0, 0), List.of(), 0, List.of(), 0,
                List.of(), 0, List.of(), 0, ShieldColour.DEFAULT);
        Row row = row(report(readout(List.of(), 0), systems, Optional.empty()), Station.ENGINEERING);
        assertEquals("voidcraft.captain.station.engineering.supply", row.value().key());
        assertEquals(List.of(50), row.value().args());
    }

    @Test
    @DisplayName("Damage Control's own detail, when lent, is read before the hull's figures")
    void damageControlDetail() {
        DamageControlStationProjection clear = new DamageControlStationProjection(true, List.of(), 0, List.of(), 0,
                List.of(), List.of(), 0);
        BridgeReadoutProjection lent = new BridgeReadoutProjection(true, 1L, BridgeAlertProjection.omitted(),
                HelmStationProjection.omitted(), EngineeringStationProjection.omitted(), List.of(), 0,
                ControlLeaseProjection.omitted(), TacticalStationProjection.omitted(),
                ScienceStationProjection.omitted(), clear);
        ShipSystemsProjection hurt = projection(List.of(), 0, List.of(), 4, 2);
        assertEquals("voidcraft.captain.station.damage.clear",
                row(report(lent, hurt, Optional.empty()), Station.DAMAGE_CONTROL).value().key());
        DamageControlStationProjection busy = new DamageControlStationProjection(true, List.of(), 3, List.of(), 2,
                List.of(), List.of(), 0);
        BridgeReadoutProjection working = new BridgeReadoutProjection(true, 1L, BridgeAlertProjection.omitted(),
                HelmStationProjection.omitted(), EngineeringStationProjection.omitted(), List.of(), 0,
                ControlLeaseProjection.omitted(), TacticalStationProjection.omitted(),
                ScienceStationProjection.omitted(), busy);
        Row row = row(report(working, hurt, Optional.empty()), Station.DAMAGE_CONTROL);
        assertEquals("voidcraft.captain.station.damage.tasks", row.value().key());
        assertEquals(List.of(3, 2), row.value().args());
        assertEquals(ConsoleState.CRITICAL, row.state());
    }

    @Test
    @DisplayName("the transporter line is shown only for a ship that has one or a crew member at it")
    void transporterLine() {
        ShipSystemsProjection systems = projection(List.of(), 0, List.of(), 0, 0);
        BridgeReadoutProjection empty = readout(List.of(), 0);
        assertEquals(5, report(empty, systems, Optional.empty()).rows().size());
        assertEquals(5, report(empty, systems, Optional.of(TransporterShipStatus.NONE)).rows().size());

        TransporterShipStatus fitted = new TransporterShipStatus(List.of(), List.of(), false, List.of(
                load(TransporterShipStatus.LoadState.ONLINE, false),
                load(TransporterShipStatus.LoadState.OFFLINE, false)));
        Row online = row(report(empty, systems, Optional.of(fitted)), Station.TRANSPORTER);
        assertEquals("voidcraft.captain.station.transporter.online", online.value().key());
        assertEquals(List.of(1, 2), online.value().args());
        assertEquals(ConsoleState.WARNING, online.state());

        TransporterShipStatus tripped = new TransporterShipStatus(List.of(), List.of(), false, List.of(
                load(TransporterShipStatus.LoadState.OFFLINE, true)));
        assertEquals("voidcraft.captain.station.transporter.tripped",
                row(report(empty, systems, Optional.of(tripped)), Station.TRANSPORTER).value().key());

        BridgeReadoutProjection crewed = readout(List.of(seat(StationRoles.TRANSPORTER, SessionState.OPEN, false)), 0);
        Row unsent = row(report(crewed, systems, Optional.empty()), Station.TRANSPORTER);
        assertEquals("voidcraft.captain.station.no_report", unsent.value().key());
        assertEquals(Crew.MANNED, unsent.crew());
    }

    @Test
    @DisplayName("every Helm authority word has a state, and every word the report can say has an English string")
    void everyKeyHasAString() throws IOException {
        JsonObject lang = SystemsFixtures.lang();
        Set<String> missing = new TreeSet<>();
        for (HelmStatus status : HelmStatus.values()) {
            CaptainStationReport.stateOf(status);
            SystemsFixtures.collectMissing(ConsoleText.of(
                    "voidcraft.captain.station.helm.status." + status.name().toLowerCase(Locale.ROOT)),
                    lang, missing);
        }
        for (Station station : Station.values()) {
            SystemsFixtures.collectMissing(ConsoleText.of(station.nameKey()), lang,
                    missing);
        }
        for (Crew crew : Crew.values()) {
            SystemsFixtures.collectMissing(ConsoleText.of(crew.key()), lang, missing);
        }
        List<CaptainStationReport> reports = new ArrayList<>();
        reports.add(CaptainStationReport.of(Optional.empty(), Optional.empty(),
                SensorFitReport.of(Optional.empty(), Optional.empty(), Optional.empty()), Optional.empty()));
        reports.add(report(readout(List.of(), 0), projection(List.of(), 0, List.of(), 0, 0), Optional.empty()));
        reports.add(report(readout(List.of(), 0), projection(List.of(row(BEAM, ComponentOperatingState.OPERATIONAL)),
                0, List.of(), 0, 0), Optional.of(new TransporterShipStatus(List.of(),
                        List.of(new TransporterShipStatus.Request(1L, ShieldRegion.FORWARD, false, 40)), false,
                        List.of(load(TransporterShipStatus.LoadState.ONLINE, false))))));
        reports.add(report(readout(List.of(), 0), projection(List.of(row(THRUSTER,
                ComponentOperatingState.OPERATIONAL)), 0, faces(0), 0, 0),
                Optional.of(new TransporterShipStatus(
                        List.of(new TransporterShipStatus.Window(ShieldRegion.AFT, 40, true)), List.of(), false,
                        List.of(load(TransporterShipStatus.LoadState.ONLINE, false))))));
        reports.add(report(readout(List.of(seat(StationRoles.TRANSPORTER, SessionState.OPEN, true)), 0),
                projection(List.of(), 0, faces(0), 0, 0),
                Optional.of(TransporterShipStatus.NONE)));
        List<SystemsComponentRow> mixed = List.of(row(THRUSTER, ComponentOperatingState.OPERATIONAL),
                row(BEAM, ComponentOperatingState.OPERATIONAL), row(SEARCH, ComponentOperatingState.OPERATIONAL));
        reports.add(report(readout(List.of(), 0), projection(mixed, 2, faces(0), 0, 0), Optional.empty()));
        reports.add(report(readout(List.of(), 0), projection(mixed, 2, List.of(), 0, 0), Optional.empty()));
        reports.add(report(readout(List.of(), 0), projection(List.of(), 2, faces(0), 0, 0), Optional.empty()));
        reports.add(report(readout(List.of(), 0), projection(List.of(), 2, List.of(), 0, 0), Optional.empty()));
        for (CaptainStationReport report : reports) {
            for (Row row : report.rows()) {
                SystemsFixtures.collectMissing(row.value(), lang, missing);
            }
        }
        assertTrue(missing.isEmpty(), "keys with no English string: " + missing);
    }

    // ---------------------------------------------------------------------------------------------

    private static CaptainStationReport report(BridgeReadoutProjection readout, ShipSystemsProjection systems,
            Optional<TransporterShipStatus> transporter) {
        return CaptainStationReport.of(Optional.of(readout), Optional.of(systems),
                SensorFitReport.of(Optional.of(systems), Optional.of(readout.science()), Optional.empty()),
                transporter);
    }

    /** The readout a Captain's seat is sent by default: the roster, and no station's detail. */
    private static BridgeReadoutProjection readout(List<StationSessionProjection> crew, int omittedCrew) {
        return new BridgeReadoutProjection(true, 1L, BridgeAlertProjection.omitted(),
                HelmStationProjection.omitted(), EngineeringStationProjection.omitted(), crew, omittedCrew,
                ControlLeaseProjection.omitted(), TacticalStationProjection.omitted(),
                ScienceStationProjection.omitted(), DamageControlStationProjection.omitted());
    }

    private static StationSessionProjection seat(StationRole role, SessionState state, boolean controls) {
        return new StationSessionProjection(true, Optional.of(role), Optional.of(state),
                Optional.of(StationAccessMode.PHYSICAL), controls, Optional.of("crew"));
    }

    private static ShipSystemsProjection projection(List<SystemsComponentRow> rows, int omitted,
            List<SystemsShieldFace> shields, int damagedBlocks, int breaches) {
        List<BlockCell> open = new ArrayList<>();
        for (int i = 0; i < breaches; i++) {
            open.add(new BlockCell(i, 1, 0));
        }
        return new ShipSystemsProjection(TYPES, rows, omitted, shields, SystemsPowerSummary.unavailable(), List.of(),
                0, List.of(), 0, open, 0, List.of(), damagedBlocks, ShieldColour.DEFAULT);
    }

    private static SystemsComponentRow row(int type, ComponentOperatingState state) {
        boolean destroyed = state == ComponentOperatingState.DESTROYED;
        return new SystemsComponentRow(type, new BlockCell(type, 0, 0), destroyed ? 0 : 1_000, state,
                destroyed ? Optional.empty() : SensorFitReportTest.fed(1_000));
    }

    /** A whole bank, as the feed always sends one, with its first {@code down} faces switched off. */
    private static List<SystemsShieldFace> faces(int down) {
        List<SystemsShieldFace> faces = new ArrayList<>();
        for (ShieldRegion region : ShieldRegion.values()) {
            boolean up = region.ordinal() >= down;
            faces.add(new SystemsShieldFace(region, up ? 800 : 0, 1_000, up, false, 1));
        }
        return faces;
    }

    private static TransporterShipStatus.Load load(TransporterShipStatus.LoadState state, boolean tripped) {
        return new TransporterShipStatus.Load(ComponentGrade.STANDARD, state, 100, 100, 0,
                ThermalAlarmLevel.NOMINAL, tripped);
    }

    private static Crew crew(List<StationSessionProjection> seats, int omitted) {
        return CaptainStationReport.crewOf(Optional.of(readout(seats, omitted)), StationRoles.HELM);
    }

    private static List<Station> stations(CaptainStationReport report) {
        return report.rows().stream().map(Row::station).toList();
    }

    private static Row row(CaptainStationReport report, Station station) {
        return report.rows().stream().filter(row -> row.station() == station).findFirst().orElseThrow();
    }
}
