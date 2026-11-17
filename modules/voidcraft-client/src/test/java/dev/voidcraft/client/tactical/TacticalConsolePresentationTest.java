package dev.voidcraft.client.tactical;

import static dev.voidcraft.client.tactical.TacticalFixtures.TACTICAL;
import static dev.voidcraft.client.tactical.TacticalFixtures.TARGET;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.client.bridge.ConsoleState;
import dev.voidcraft.client.bridge.ConsoleText;
import dev.voidcraft.client.lock.LockIndicatorPresentation.Readout;
import dev.voidcraft.client.tactical.TacticalSection.Cell;
import dev.voidcraft.contract.bridge.TacticalStationProjection;
import dev.voidcraft.contract.pointdefense.PointDefenseProjection;
import dev.voidcraft.contract.sensor.ContactProjection;
import dev.voidcraft.contract.sensor.ScienceProjection;
import dev.voidcraft.contract.tactical.LauncherReadiness;
import dev.voidcraft.contract.tactical.MagazineReadiness;
import dev.voidcraft.contract.tactical.PointDefenseMountReadiness;
import dev.voidcraft.contract.tactical.PowerFeed;
import dev.voidcraft.contract.tactical.TacticalReadinessProjection;
import dev.voidcraft.contract.tactical.WeaponMountReadiness;
import dev.voidcraft.model.bridge.AlertLevel;
import dev.voidcraft.model.ewar.InterferenceBand;
import dev.voidcraft.model.launcher.LauncherFaultCode;
import dev.voidcraft.model.lock.LockCause;
import dev.voidcraft.model.lock.LockState;
import dev.voidcraft.model.pointdefense.PointDefenseMode;
import dev.voidcraft.model.power.ThermalAlarmLevel;
import dev.voidcraft.model.projectile.MunitionKind;
import dev.voidcraft.model.sensor.Confidence;
import dev.voidcraft.model.sensor.ContactState;
import dev.voidcraft.model.sensor.ContactToken;
import dev.voidcraft.model.sensor.KnowledgeField;
import dev.voidcraft.model.sensor.Provenance;
import dev.voidcraft.model.sensor.ScanTier;
import dev.voidcraft.model.shield.ShieldRegion;
import dev.voidcraft.model.weapon.WeaponFaultCode;
import dev.voidcraft.model.weapon.WeaponKind;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Issue #162: the Tactical console's derivations, section by section, with the negative case for
 * every one — the console must say {@code UNKNOWN} for what the seat has not earned, and never a
 * blank or a zero.
 */
class TacticalConsolePresentationTest {

    private static TacticalConsoleView view(
            Optional<ScienceProjection> science,
            List<Readout> locks,
            Optional<dev.voidcraft.contract.bridge.BridgeReadoutProjection> readout,
            Optional<TacticalReadinessProjection> readiness) {
        return TacticalConsolePresentation.viewOf(science, locks, readout, readiness);
    }

    private static TacticalConsoleView scienceOnly(ScienceProjection report) {
        return view(Optional.of(report), List.of(), Optional.empty(), Optional.empty());
    }

    private static TacticalReading value(TacticalSection section, String labelKey) {
        return section.cells().stream()
                .filter(cell -> cell.label().key().equals(labelKey))
                .map(Cell::value)
                .findFirst()
                .orElseThrow(() -> new AssertionError(section.id() + " has no " + labelKey + ": " + section));
    }

    private static void assertUnknown(UnknownReason reason, TacticalReading reading) {
        TacticalReading.Unknown unknown = assertInstanceOf(TacticalReading.Unknown.class, reading);
        assertEquals(reason, unknown.reason());
        assertEquals(TacticalReading.UNKNOWN_KEY, reading.text().key(), "an unknown renders as UNKNOWN");
    }

    private static String keyOf(TacticalReading reading) {
        return assertInstanceOf(TacticalReading.Known.class, reading).text().key();
    }

    // ------------------------------------------------------------------------------ no reports

    @Test
    @DisplayName("with nothing received, every section reads UNKNOWN (no report) rather than a blank or zero")
    void nothingReceivedIsUnknownEverywhere() {
        TacticalConsoleView view = view(Optional.empty(), List.of(), Optional.empty(), Optional.empty());
        for (TacticalSection section : view.sections()) {
            for (Cell cell : section.cells()) {
                assertUnknown(UnknownReason.NO_REPORT, cell.value());
            }
        }
        assertEquals(List.of(TacticalSection.Id.values()),
                view.sections().stream().map(TacticalSection::id).toList(), "sections in operator order");
    }

    // -------------------------------------------------------------------------------- target

    @Test
    @DisplayName("negative: an observer with a BASIC scan sees UNKNOWN for classification, never a real value")
    void shallowScanIsUnknown() {
        ContactProjection contact = TacticalFixtures.basic(TARGET, TACTICAL);
        TacticalConsoleView view = scienceOnly(TacticalFixtures.designated(contact));
        TacticalSection target = view.section(TacticalSection.Id.TARGET);
        assertUnknown(UnknownReason.NEEDS_SCAN, value(target, "voidcraft.tactical.target.iff"));
        assertEquals("voidcraft.tactical.band", keyOf(value(target, "voidcraft.tactical.target.range")));
        TacticalSection shields = view.section(TacticalSection.Id.TARGET_SHIELDS);
        assertUnknown(UnknownReason.NEEDS_SCAN, value(shields, "voidcraft.tactical.target_shields.presence"));
        assertUnknown(UnknownReason.NEEDS_SCAN, value(shields, "voidcraft.tactical.target_shields.strength"));
        assertUnknown(UnknownReason.NOT_ENTITLED, value(shields, "voidcraft.tactical.target_shields.regions"));
        assertUnknown(UnknownReason.NOT_ENTITLED, value(shields, "voidcraft.tactical.target_shields.frequency"));
    }

    @Test
    @DisplayName("negative: a contact with no scan depth at all discloses nothing, so every field is UNKNOWN")
    void noDepthIsUnknownForEveryField() {
        ContactProjection unscanned = new ContactProjection(new ContactToken(TARGET), ContactState.ACQUIRING,
                ScanTier.NONE, new Confidence(300), 5, Provenance.OWN_SENSORS, TACTICAL, List.of());
        for (KnowledgeField field : KnowledgeField.values()) {
            TacticalReading reading = TacticalConsolePresentation.fieldReading(
                    unscanned, field, value -> Optional.of(ConsoleText.of("unused")));
            TacticalReading.Unknown unknown = assertInstanceOf(TacticalReading.Unknown.class, reading, field.name());
            assertTrue(unknown.reason() == UnknownReason.NEEDS_SCAN || unknown.reason() == UnknownReason.NOT_ENTITLED,
                    field + " is " + unknown.reason());
        }
    }

    @Test
    @DisplayName("a partially scanned target shows the bands it earned and still withholds role-gated fields")
    void partiallyScannedTarget() {
        ContactProjection contact = TacticalFixtures.better(TARGET, TACTICAL, true);
        TacticalConsoleView view = scienceOnly(TacticalFixtures.designated(contact));
        TacticalSection target = view.section(TacticalSection.Id.TARGET);
        // The same "> #n" label every surface uses for the designated contact.
        assertEquals("voidcraft.overlay.tag.label.selected",
                keyOf(value(target, "voidcraft.tactical.target.contact")));
        TacticalReading iff = value(target, "voidcraft.tactical.target.iff");
        assertEquals("voidcraft.overlay.relation.friendly",
                assertInstanceOf(TacticalReading.Known.class, iff).text().key(),
                "bucket 3 of 4 is FRIENDLY in ADR-0052's order, said as a word rather than a band");
        TacticalReading bearing = value(target, "voidcraft.tactical.target.bearing");
        assertEquals(List.of(90L, 113L), bearing.text().args(), "sector 4 of 16 is 90 to 112.5 degrees");
        assertEquals("voidcraft.tactical.target.scan_progress", keyOf(value(target, "voidcraft.tactical.target.scan")));
        TacticalSection shields = view.section(TacticalSection.Id.TARGET_SHIELDS);
        assertEquals("voidcraft.tactical.target_shields.raised",
                keyOf(value(shields, "voidcraft.tactical.target_shields.presence")));
        assertEquals(List.of(10, 16), value(shields, "voidcraft.tactical.target_shields.strength").text().args());
        assertUnknown(UnknownReason.NOT_ENTITLED, value(shields, "voidcraft.tactical.target_shields.regions"));
    }

    @Test
    @DisplayName("a fully scanned target still withholds per-region charge and frequency from Tactical")
    void fullyScannedTargetForTactical() {
        ContactProjection contact = TacticalFixtures.deep(TARGET, TACTICAL);
        ScienceProjection report = TacticalFixtures.report(List.of(contact),
                Optional.of(TacticalFixtures.subsystemSolution(contact)), List.of(), InterferenceBand.NONE,
                Optional.empty());
        TacticalConsoleView view = scienceOnly(report);
        TacticalSection shields = view.section(TacticalSection.Id.TARGET_SHIELDS);
        assertUnknown(UnknownReason.NOT_ENTITLED, value(shields, "voidcraft.tactical.target_shields.regions"));
        assertUnknown(UnknownReason.NOT_ENTITLED, value(shields, "voidcraft.tactical.target_shields.frequency"));
        TacticalReading solution = value(view.section(TacticalSection.Id.TARGET), "voidcraft.tactical.target.solution");
        assertEquals("voidcraft.tactical.target.solution_stale_value", keyOf(solution));
        assertEquals(ConsoleState.STALE, solution.state());
        assertEquals("voidcraft.tactical.target.scan_max",
                keyOf(value(view.section(TacticalSection.Id.TARGET), "voidcraft.tactical.target.scan")));
    }

    @Test
    @DisplayName("the same derivation shows region charge and frequency when the seat's role has earned them")
    void entitledSeatSeesGatedShieldFields() {
        ContactProjection contact = TacticalFixtures.deep(TARGET, TacticalFixtures.SCIENCE);
        TacticalConsoleView view = scienceOnly(TacticalFixtures.designated(contact));
        TacticalSection shields = view.section(TacticalSection.Id.TARGET_SHIELDS);
        TacticalReading weakest = value(shields, "voidcraft.tactical.target_shields.regions");
        assertEquals(List.of(40L, 6), weakest.text().args(), "the weakest face, as a percentage");
        assertEquals(List.of(12.5), value(shields, "voidcraft.tactical.target_shields.frequency").text().args());
    }

    @Test
    @DisplayName("at a depth that discloses shield presence, its absence reads as none detected")
    void unshieldedTargetReadsNoneDetected() {
        ContactProjection contact = TacticalFixtures.better(TARGET, TACTICAL, false);
        TacticalSection shields = scienceOnly(TacticalFixtures.designated(contact))
                .section(TacticalSection.Id.TARGET_SHIELDS);
        assertEquals("voidcraft.tactical.target_shields.none_detected",
                keyOf(value(shields, "voidcraft.tactical.target_shields.presence")));
        assertUnknown(UnknownReason.NO_DATA, value(shields, "voidcraft.tactical.target_shields.strength"));
    }

    @Test
    @DisplayName("no designation reads as none designated, with the contacts the seat could designate")
    void noDesignation() {
        ScienceProjection report = TacticalFixtures.report(List.of(TacticalFixtures.basic(3, TACTICAL),
                TacticalFixtures.basic(4, TACTICAL)), Optional.empty(), List.of(), InterferenceBand.NONE,
                Optional.empty());
        TacticalConsoleView view = scienceOnly(report);
        TacticalSection target = view.section(TacticalSection.Id.TARGET);
        assertEquals("voidcraft.tactical.target.none", keyOf(value(target, "voidcraft.tactical.target.contact")));
        assertEquals(List.of(2), value(target, "voidcraft.tactical.target.held").text().args());
        assertEquals(Optional.empty(), view.target());
        // NO TARGET in words, with the number of contacts Next target could designate.
        TacticalReading noTarget = value(view.section(TacticalSection.Id.LOCK), "voidcraft.tactical.lock.state");
        assertEquals("voidcraft.target_status.no_target.held", keyOf(noTarget));
        assertEquals(List.of(2), noTarget.text().args());
    }

    @Test
    @DisplayName("a designation whose contact has left the disclosed set keeps no stale values")
    void designatedButDropped() {
        ContactProjection contact = TacticalFixtures.better(TARGET, TACTICAL, true);
        ScienceProjection report = TacticalFixtures.report(List.of(), Optional.of(TacticalFixtures.solution(contact)),
                List.of(), InterferenceBand.NONE, Optional.empty());
        TacticalConsoleView view = scienceOnly(report);
        assertUnknown(UnknownReason.NO_DATA,
                value(view.section(TacticalSection.Id.TARGET), "voidcraft.tactical.target.range"));
        assertUnknown(UnknownReason.NO_DATA,
                value(view.section(TacticalSection.Id.TARGET_SHIELDS), "voidcraft.tactical.target_shields.presence"));
    }

    // ---------------------------------------------------------------------------------- lock

    @Test
    @DisplayName("the target's lock reads its state and quality from the shared lock readout")
    void targetLockHeld() {
        ContactProjection contact = TacticalFixtures.better(TARGET, TACTICAL, true);
        Readout held = TacticalFixtures.lock(TARGET, LockState.LOCKED, LockCause.ACQUIRED, 800, InterferenceBand.NONE);
        Readout other = TacticalFixtures.lock(9, LockState.ACQUIRING, LockCause.PROGRESS, 0, InterferenceBand.NONE);
        TacticalConsoleView view = view(Optional.of(TacticalFixtures.designated(contact)), List.of(other, held),
                Optional.empty(), Optional.empty());
        assertEquals(Optional.of(held), view.targetLock());
        TacticalSection lock = view.section(TacticalSection.Id.LOCK);
        assertEquals(held.stateKey(), keyOf(value(lock, "voidcraft.tactical.lock.state")));
        assertEquals(ConsoleState.LOCKED, value(lock, "voidcraft.tactical.lock.state").state());
        assertEquals(List.of(1L), value(lock, "voidcraft.tactical.lock.others").text().args());
    }

    @Test
    @DisplayName("a jammed, degraded lock names its committed cause, and EWAR counts it")
    void jammedLockNamesItsCause() {
        ContactProjection contact = TacticalFixtures.better(TARGET, TACTICAL, true);
        Readout jammed = TacticalFixtures.lock(
                TARGET, LockState.DEGRADED, LockCause.INTERFERENCE, 300, InterferenceBand.SEVERE);
        ScienceProjection report = TacticalFixtures.report(List.of(contact),
                Optional.of(TacticalFixtures.solution(contact)), List.of(), InterferenceBand.SEVERE, Optional.empty());
        TacticalConsoleView view = view(Optional.of(report), List.of(jammed), Optional.empty(), Optional.empty());
        TacticalSection lock = view.section(TacticalSection.Id.LOCK);
        assertEquals(jammed.causeKey(), keyOf(value(lock, "voidcraft.tactical.lock.cause")));
        TacticalSection ewar = view.section(TacticalSection.Id.EWAR);
        assertEquals("voidcraft.ewar.band.severe", keyOf(value(ewar, "voidcraft.tactical.ewar.interference")));
        assertEquals(ConsoleState.CRITICAL, value(ewar, "voidcraft.tactical.ewar.interference").state());
        assertEquals(List.of(1L, 1), value(ewar, "voidcraft.tactical.ewar.jammed_locks").text().args());
    }

    @Test
    @DisplayName("negative: a designated target with no lock reads no lock, not a zero-quality lock")
    void designatedWithoutLock() {
        ContactProjection contact = TacticalFixtures.better(TARGET, TACTICAL, true);
        TacticalSection lock = scienceOnly(TacticalFixtures.designated(contact)).section(TacticalSection.Id.LOCK);
        assertEquals("voidcraft.lock.state.unlocked", keyOf(value(lock, "voidcraft.tactical.lock.state")));
        // One cell naming the contact the lock would be on, and one saying there is no lock: no quality or
        // progress is invented for a lock that does not exist.
        assertEquals(2, lock.cells().size(), "no quality or progress is invented for a lock that does not exist");
        assertEquals("voidcraft.overlay.tag.label.selected", keyOf(value(lock, "voidcraft.tactical.lock.on")));
    }

    // ------------------------------------------------------------------------------- weapons

    @Test
    @DisplayName("each weapon mount reads why it will not fire, in the fire path's own vocabulary")
    void weaponStatuses() {
        TacticalReadinessProjection readiness = new TacticalReadinessProjection(List.of(
                weapon(1, Optional.empty(), PowerFeed.IDLE, ThermalAlarmLevel.NOMINAL),
                weapon(2, Optional.of(WeaponFaultCode.ON_COOLDOWN), PowerFeed.FED, ThermalAlarmLevel.NOMINAL),
                weapon(3, Optional.of(WeaponFaultCode.INSUFFICIENT_CHARGE), PowerFeed.UNFED, ThermalAlarmLevel.NOMINAL),
                weapon(4, Optional.of(WeaponFaultCode.OVERHEATED), PowerFeed.FED, ThermalAlarmLevel.CRITICAL),
                weapon(5, Optional.of(WeaponFaultCode.INOPERATIVE), PowerFeed.IDLE, ThermalAlarmLevel.NOMINAL)),
                0, List.of(), 0, List.of(), 0);
        TacticalSection weapons = TacticalConsolePresentation.weaponsSection(Optional.of(readiness));
        List<String> statuses = new ArrayList<>();
        for (TacticalSection.Line line : weapons.lines()) {
            statuses.add(keyOf(line.cells().get(0).value()));
        }
        assertEquals(List.of("voidcraft.tactical.status.ready", "voidcraft.tactical.status.cycling",
                "voidcraft.tactical.status.unpowered", "voidcraft.tactical.status.overheated",
                "voidcraft.tactical.status.offline"), statuses);
        assertEquals(List.of(3), weapons.lines().get(1).cells().get(0).value().text().args(), "cooldown seconds");
    }

    @Test
    @DisplayName("an unarmed hull says so, a missing report is UNKNOWN, and omitted mounts are counted")
    void weaponEdges() {
        assertEquals("voidcraft.tactical.weapons.none", keyOf(TacticalConsolePresentation
                .weaponsSection(Optional.of(TacticalReadinessProjection.unarmed())).cells().get(0).value()));
        assertUnknown(UnknownReason.NO_REPORT,
                TacticalConsolePresentation.weaponsSection(Optional.empty()).cells().get(0).value());
        List<WeaponMountReadiness> full = new ArrayList<>();
        for (int slot = 1; slot <= TacticalReadinessProjection.MAXIMUM_WEAPONS; slot++) {
            full.add(weapon(slot, Optional.empty(), PowerFeed.IDLE, ThermalAlarmLevel.NOMINAL));
        }
        TacticalSection section = TacticalConsolePresentation.weaponsSection(Optional.of(
                new TacticalReadinessProjection(full, 5, List.of(), 0, List.of(), 0)));
        assertEquals(5, section.hidden());
    }

    // ------------------------------------------------------------------------------ ordnance

    @Test
    @DisplayName("each launcher reads its magazine: rounds, reload, empty, or none wired")
    void ordnance() {
        TacticalReadinessProjection readiness = new TacticalReadinessProjection(List.of(), 0, List.of(
                launcher(1, Optional.empty(), Optional.of(new MagazineReadiness(MunitionKind.TORPEDO, 3, 4, 10, true))),
                launcher(2, Optional.of(LauncherFaultCode.MAGAZINE_EMPTY),
                        Optional.of(new MagazineReadiness(MunitionKind.TORPEDO, 0, 4, 10, true))),
                launcher(3, Optional.of(LauncherFaultCode.LAUNCHER_UNKNOWN), Optional.empty()),
                launcher(4, Optional.of(LauncherFaultCode.INOPERATIVE),
                        Optional.of(new MagazineReadiness(MunitionKind.TORPEDO, 4, 4, 0, false)))), 0, List.of(), 0);
        TacticalSection section = TacticalConsolePresentation.ordnanceSection(Optional.of(readiness));
        assertEquals("voidcraft.tactical.status.armed", keyOf(section.lines().get(0).cells().get(0).value()),
                "ARMED, not READY: the console's own Launch sends no target yet (#211)");
        assertEquals("voidcraft.tactical.ordnance.rounds_reloading",
                keyOf(section.lines().get(0).cells().get(1).value()));
        assertEquals(List.of(3, 4, 10), section.lines().get(0).cells().get(1).value().text().args());
        assertEquals("voidcraft.tactical.status.magazine_empty", keyOf(section.lines().get(1).cells().get(0).value()));
        assertEquals("voidcraft.tactical.status.no_magazine", keyOf(section.lines().get(2).cells().get(0).value()));
        assertEquals("voidcraft.tactical.ordnance.unwired", keyOf(section.lines().get(2).cells().get(1).value()));
        assertEquals("voidcraft.tactical.status.magazine_offline",
                keyOf(section.lines().get(3).cells().get(0).value()));
        assertUnknown(UnknownReason.NO_REPORT,
                TacticalConsolePresentation.ordnanceSection(Optional.empty()).cells().get(0).value());
    }

    // ------------------------------------------------------------------------- point defense

    @Test
    @DisplayName("point defense reads the array's mode from Science and its engagement from readiness")
    void pointDefense() {
        ScienceProjection report = TacticalFixtures.report(List.of(), Optional.empty(), List.of(),
                InterferenceBand.NONE, Optional.of(new PointDefenseProjection(0, 2, 0)));
        TacticalReadinessProjection readiness = new TacticalReadinessProjection(List.of(), 0, List.of(), 0, List.of(
                new PointDefenseMountReadiness(1, PointDefenseMode.AUTO, true, true, PowerFeed.FED,
                        ThermalAlarmLevel.NOMINAL, 100),
                new PointDefenseMountReadiness(2, PointDefenseMode.AUTO, true, false, PowerFeed.FED,
                        ThermalAlarmLevel.NOMINAL, 0)), 0);
        TacticalSection section = TacticalConsolePresentation.pointDefenseSection(
                Optional.of(report), Optional.of(readiness));
        assertEquals("voidcraft.tactical.point_defense.mode_value",
                keyOf(value(section, "voidcraft.tactical.point_defense.mode")));
        assertEquals(List.of(1L, 2), value(section, "voidcraft.tactical.point_defense.engaging").text().args());
        assertEquals("voidcraft.tactical.point_defense.nominal",
                keyOf(value(section, "voidcraft.tactical.point_defense.condition")));
    }

    @Test
    @DisplayName("negative: point defense with no reports is UNKNOWN, not an array switched off")
    void pointDefenseWithoutReports() {
        TacticalSection section = TacticalConsolePresentation.pointDefenseSection(Optional.empty(), Optional.empty());
        for (Cell cell : section.cells()) {
            assertUnknown(UnknownReason.NO_REPORT, cell.value());
        }
    }

    // --------------------------------------------------------------------------- own shields

    @Test
    @DisplayName("own shields read per region: charge, up or collapsed, and whether the region is fed")
    void ownShields() {
        TacticalStationProjection shields = TacticalFixtures.shields(
                new TacticalStationProjection.ShieldRegionRow(ShieldRegion.FORWARD, 0, true, true, 1000, 125, 0,
                        PowerFeed.FED, 1000),
                new TacticalStationProjection.ShieldRegionRow(ShieldRegion.AFT, 700, false, false, 1000, 125, 0,
                        PowerFeed.IDLE, 0),
                new TacticalStationProjection.ShieldRegionRow(ShieldRegion.PORT, 800, true, false, 1300, 125, 0,
                        PowerFeed.SHORT, 450));
        TacticalSection section = TacticalConsolePresentation.ownShieldSection(Optional.of(
                TacticalFixtures.readout(shields, AlertLevel.NOMINAL, List.of())));
        assertEquals("voidcraft.tactical.region_state.down", keyOf(section.lines().get(0).cells().get(0).value()));
        assertEquals("voidcraft.tactical.region_state.off", keyOf(section.lines().get(1).cells().get(0).value()));
        TacticalReading port = section.lines().get(2).cells().get(0).value();
        assertEquals(List.of(80), port.text().args());
        assertEquals(ConsoleState.WARNING, port.state(), "a short-fed region is a warning even at 80%");
        assertEquals("voidcraft.tactical.power.short_value", keyOf(section.lines().get(2).cells().get(1).value()));
        assertEquals(List.of(45), section.lines().get(2).cells().get(1).value().text().args());
    }

    @Test
    @DisplayName("negative: own shields with no readout are UNKNOWN; a hull with no banks says so")
    void ownShieldEdges() {
        assertUnknown(UnknownReason.NO_REPORT,
                TacticalConsolePresentation.ownShieldSection(Optional.empty()).cells().get(0).value());
        assertEquals("voidcraft.tactical.own_shields.none", keyOf(TacticalConsolePresentation.ownShieldSection(
                Optional.of(TacticalFixtures.readout(TacticalStationProjection.omitted(), AlertLevel.NOMINAL,
                        List.of()))).cells().get(0).value()));
    }

    // -------------------------------------------------------------------------------- alerts

    @Test
    @DisplayName("alerts read the ship's condition and each Tactical alert's region and cause")
    void alerts() {
        TacticalSection section = TacticalConsolePresentation.alertSection(Optional.of(TacticalFixtures.readout(
                TacticalFixtures.shields(), AlertLevel.CRITICAL,
                List.of(TacticalFixtures.shieldAlert(ShieldRegion.PORT, AlertLevel.CRITICAL, "collapse")))));
        assertEquals("voidcraft.alert.critical", keyOf(value(section, "voidcraft.tactical.alerts.condition")));
        Cell entry = section.lines().get(1).cells().get(0);
        assertEquals("voidcraft.shields.region.port", entry.label().key());
        assertEquals("voidcraft.tactical.alert_cause.shields.collapse", keyOf(entry.value()));
        assertEquals(ConsoleState.CRITICAL, entry.value().state());
    }

    @Test
    @DisplayName("negative: no readout means the alert section is UNKNOWN, not nominal")
    void alertsWithoutReadout() {
        assertUnknown(UnknownReason.NO_REPORT,
                TacticalConsolePresentation.alertSection(Optional.empty()).cells().get(0).value());
    }

    @Test
    @DisplayName("negative: EWAR with no report is UNKNOWN, not clear")
    void ewarWithoutReport() {
        assertUnknown(UnknownReason.NO_REPORT,
                TacticalConsolePresentation.ewarSection(Optional.empty(), List.of()).cells().get(0).value());
    }

    @Test
    @DisplayName("a clear suite reads none, with no locks jammed")
    void ewarClear() {
        TacticalSection section = TacticalConsolePresentation.ewarSection(Optional.of(TacticalFixtures.report(
                List.of(), Optional.empty(), List.of(), InterferenceBand.NONE, Optional.empty())), List.of());
        assertEquals("voidcraft.ewar.band.none", keyOf(value(section, "voidcraft.tactical.ewar.interference")));
        assertFalse(section.unknownReasons().contains(UnknownReason.NO_REPORT));
    }

    @Test
    @DisplayName("Issue #716: a flak cannon is named with its class, beside its cycle, feed and heat")
    void aFlakCannonShowsItsClassAndReadiness() {
        WeaponMountReadiness flak = new WeaponMountReadiness(3, WeaponKind.FLAK,
                Optional.of(WeaponFaultCode.ON_COOLDOWN), 600, 250, PowerFeed.SHORT, ThermalAlarmLevel.NOMINAL, 420,
                2, dev.voidcraft.model.component.ComponentGrade.CAPITAL,
                dev.voidcraft.model.firecontrol.BankSector.BOW, true);
        ConsoleText label = TacticalConsolePresentation.kindText(flak);
        assertEquals("voidcraft.tactical.weapon_kind.flak_class", label.key());
        assertEquals(TacticalBanksPresentation.glyph(dev.voidcraft.model.component.ComponentGrade.CAPITAL),
                label.args().get(0));
        TacticalReading status = TacticalConsolePresentation.weaponStatus(flak);
        assertEquals("voidcraft.tactical.status.cycling", keyOf(status));
        ConsoleText beam = TacticalConsolePresentation.kindText(weapon(1, Optional.empty(), PowerFeed.FED,
                ThermalAlarmLevel.NOMINAL));
        assertEquals("voidcraft.tactical.weapon_kind.beam", beam.key());
    }

    private static WeaponMountReadiness weapon(
            int slot, Optional<WeaponFaultCode> blocking, PowerFeed power, ThermalAlarmLevel alarm) {
        return new WeaponMountReadiness(slot, WeaponKind.BEAM, blocking,
                blocking.filter(WeaponFaultCode.INSUFFICIENT_CHARGE::equals).isPresent() ? 100 : 1000, 250, power,
                alarm, alarm == ThermalAlarmLevel.NOMINAL ? 0 : 1000,
                blocking.filter(WeaponFaultCode.ON_COOLDOWN::equals).isPresent() ? 3 : 0);
    }

    private static LauncherReadiness launcher(
            int slot, Optional<LauncherFaultCode> blocking, Optional<MagazineReadiness> magazine) {
        return new LauncherReadiness(slot, MunitionKind.TORPEDO, blocking, PowerFeed.FED, ThermalAlarmLevel.NOMINAL,
                0, 0, magazine);
    }
}
