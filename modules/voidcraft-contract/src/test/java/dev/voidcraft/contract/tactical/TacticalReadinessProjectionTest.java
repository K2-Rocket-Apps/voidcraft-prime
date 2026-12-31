package dev.voidcraft.contract.tactical;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.component.ComponentGrade;
import dev.voidcraft.model.firecontrol.BankFamily;
import dev.voidcraft.model.firecontrol.BankSector;
import dev.voidcraft.model.firecontrol.FireTargetRelation;
import dev.voidcraft.model.firecontrol.WeaponBank;
import dev.voidcraft.model.launcher.LauncherFaultCode;
import dev.voidcraft.model.power.ThermalAlarmLevel;
import dev.voidcraft.model.projectile.MunitionKind;
import dev.voidcraft.model.sensor.ContactToken;
import dev.voidcraft.model.tractor.TractorMode;
import dev.voidcraft.model.weapon.WeaponFaultCode;
import dev.voidcraft.model.weapon.WeaponKind;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** Issue #162: the readiness records refuse every shape that is not a real report. */
class TacticalReadinessProjectionTest {

    @Test
    @DisplayName("a mount is ready exactly when nothing blocks it")
    void readyMeansUnblocked() {
        assertTrue(TacticalReadinessFixtures.readyBeam(1).ready());
        assertFalse(TacticalReadinessFixtures.chargingSpinal(1).ready());
        assertTrue(TacticalReadinessFixtures.torpedoTube(1).ready());
        assertFalse(TacticalReadinessFixtures.unwiredRack(1).ready());
    }

    @Test
    @DisplayName("a refusal that depends on the request is never predicted")
    void requestDependentRefusalsRefused() {
        assertThrows(IllegalArgumentException.class, () -> new WeaponMountReadiness(1, WeaponKind.BEAM,
                Optional.of(WeaponFaultCode.OUT_OF_ARC), 0, 250, PowerFeed.IDLE, ThermalAlarmLevel.NOMINAL, 0, 0));
        assertThrows(IllegalArgumentException.class, () -> new LauncherReadiness(1, MunitionKind.MISSILE,
                Optional.of(LauncherFaultCode.NO_TARGET_FOR_GUIDED_ROUND), PowerFeed.IDLE,
                ThermalAlarmLevel.NOMINAL, 0, 0,
                Optional.of(new MagazineReadiness(MunitionKind.MISSILE, 1, 12, 0, true))));
    }

    @Test
    @DisplayName("a launcher with no magazine is never ready and never merely empty")
    void magazinelessLauncherIsBlocked() {
        assertThrows(IllegalArgumentException.class, () -> new LauncherReadiness(1, MunitionKind.MISSILE,
                Optional.empty(), PowerFeed.IDLE, ThermalAlarmLevel.NOMINAL, 0, 0, Optional.empty()));
        assertThrows(IllegalArgumentException.class, () -> new LauncherReadiness(1, MunitionKind.MISSILE,
                Optional.of(LauncherFaultCode.MAGAZINE_EMPTY), PowerFeed.IDLE, ThermalAlarmLevel.NOMINAL,
                0, 0, Optional.empty()));
    }

    @Test
    @DisplayName("a magazine cannot hold more rounds than it has room for")
    void magazineBounded() {
        assertThrows(IllegalArgumentException.class,
                () -> new MagazineReadiness(MunitionKind.TORPEDO, 5, 4, 0, true));
    }

    @Test
    @DisplayName("lists are bounded, omit only once full, and keep mount order")
    void listsBounded() {
        assertThrows(IllegalArgumentException.class, () -> new TacticalReadinessProjection(
                List.of(TacticalReadinessFixtures.readyBeam(1)), 1, List.of(), 0, List.of(), 0));
        assertThrows(IllegalArgumentException.class, () -> new TacticalReadinessProjection(
                List.of(TacticalReadinessFixtures.readyBeam(2), TacticalReadinessFixtures.readyBeam(1)), 0,
                List.of(), 0, List.of(), 0));
        java.util.List<WeaponMountReadiness> tooMany = new java.util.ArrayList<>();
        for (int slot = 1; slot <= TacticalReadinessProjection.MAXIMUM_WEAPONS + 1; slot++) {
            tooMany.add(TacticalReadinessFixtures.readyBeam(slot));
        }
        assertThrows(IllegalArgumentException.class,
                () -> new TacticalReadinessProjection(tooMany, 0, List.of(), 0, List.of(), 0));
    }

    @Test
    @DisplayName("version 2: the bearing rows lead, each group in slot order, and nothing bears without a target")
    void bearingRowsLead() {
        WeaponMountReadiness port3 = TacticalReadinessFixtures.phaser(3, ComponentGrade.LIGHT, BankSector.PORT, true);
        WeaponMountReadiness port5 = TacticalReadinessFixtures.phaser(5, ComponentGrade.LIGHT, BankSector.PORT, true);
        WeaponMountReadiness bow1 = TacticalReadinessFixtures.phaser(1, ComponentGrade.LIGHT, BankSector.BOW, false);
        WeaponMountReadiness bow2 = TacticalReadinessFixtures.phaser(2, ComponentGrade.LIGHT, BankSector.BOW, false);
        TacticalReadinessProjection report = new TacticalReadinessProjection(
                List.of(port3, port5, bow1, bow2), 0, List.of(), 0, List.of(), 0, true, List.of());
        assertTrue(report.weapons().get(0).bearing());
        assertThrows(IllegalArgumentException.class, () -> new TacticalReadinessProjection(
                List.of(bow1, port3), 0, List.of(), 0, List.of(), 0, true, List.of()),
                "a bearing row after a trailing one");
        assertThrows(IllegalArgumentException.class, () -> new TacticalReadinessProjection(
                List.of(port5, port3), 0, List.of(), 0, List.of(), 0, true, List.of()),
                "out of slot order in a group");
        assertThrows(IllegalArgumentException.class, () -> new TacticalReadinessProjection(
                List.of(port3, bow1), 0, List.of(), 0, List.of(), 0, false, List.of()), "bearing on no target");
        BankReadiness bearingBank = new BankReadiness(new WeaponBank(BankFamily.PHASER, BankSector.PORT), 2, 2, 2, 2,
                ComponentGrade.LIGHT, BankHold.NONE, 0, 0, 0);
        assertThrows(IllegalArgumentException.class, () -> new TacticalReadinessProjection(
                List.of(), 0, List.of(), 0, List.of(), 0, false, List.of(bearingBank)), "a bank bearing on nothing");
    }

    @Test
    @DisplayName("version 2: bank rows are unique, in bank order, and at most one per bank")
    void bankRowsOrdered() {
        List<BankReadiness> every = TacticalReadinessFixtures.everyBank();
        assertEquals(WeaponBank.COUNT, every.size());
        List<BankReadiness> reversed = new java.util.ArrayList<>(every.subList(0, 2));
        java.util.Collections.reverse(reversed);
        assertThrows(IllegalArgumentException.class, () -> new TacticalReadinessProjection(
                List.of(), 0, List.of(), 0, List.of(), 0, true, reversed));
        assertThrows(IllegalArgumentException.class, () -> new TacticalReadinessProjection(
                List.of(), 0, List.of(), 0, List.of(), 0, true, List.of(every.get(0), every.get(0))));
        TacticalReadinessProjection report = TacticalReadinessFixtures.fullComplement();
        assertEquals(Optional.of(every.get(5)), report.bank(every.get(5).bank()));
    }

    @Test
    @DisplayName("a bank row holds for a reason exactly when a mount is not ready, and only launchers rack rounds")
    void bankRowInvariants() {
        WeaponBank phasers = new WeaponBank(BankFamily.PHASER, BankSector.BOW);
        WeaponBank tubes = new WeaponBank(BankFamily.LAUNCHER, BankSector.BOW);
        new BankReadiness(phasers, 4, 3, 2, 2, ComponentGrade.STANDARD, BankHold.COOLING, 100, 3, 0);
        new BankReadiness(tubes, 2, 2, 1, 1, ComponentGrade.CAPITAL, BankHold.NONE, 0, 0, 6);
        assertThrows(IllegalArgumentException.class, () -> new BankReadiness(
                phasers, 4, 4, 0, 0, ComponentGrade.STANDARD, BankHold.COOLING, 0, 0, 0), "held with all ready");
        assertThrows(IllegalArgumentException.class, () -> new BankReadiness(
                phasers, 4, 3, 0, 0, ComponentGrade.STANDARD, BankHold.NONE, 0, 0, 0), "not held with one down");
        assertThrows(IllegalArgumentException.class, () -> new BankReadiness(
                phasers, 4, 4, 0, 0, ComponentGrade.STANDARD, BankHold.NONE, 0, 0, 2), "a phaser bank racks nothing");
        assertThrows(IllegalArgumentException.class, () -> new BankReadiness(
                phasers, 4, 2, 4, 3, ComponentGrade.STANDARD, BankHold.NO_POWER, 0, 0, 0),
                "more ready-bearing than ready");
        assertThrows(IllegalArgumentException.class, () -> new BankReadiness(
                phasers, 4, 4, 0, 0, ComponentGrade.STANDARD, BankHold.NONE, 75, 0, 0), "heat off the display step");
        assertThrows(IllegalArgumentException.class, () -> new BankReadiness(
                phasers, 0, 0, 0, 0, ComponentGrade.STANDARD, BankHold.NONE, 0, 0, 0), "an empty bank is not a row");
        assertThrows(IllegalArgumentException.class, () -> new BankReadiness(
                phasers, 4, 3, 0, 0, ComponentGrade.STANDARD, BankHold.COOLING, 0, 256, 0), "past a byte of seconds");
    }

    @Test
    @DisplayName("tractor rows are slots 1 up, twelve at most, and name the held hull only by the seat's own token")
    void tractorRowInvariants() {
        TractorEmitterReadiness designated = TacticalReadinessFixtures.pulling(1, FireTargetRelation.DESIGNATED, 7L);
        TractorEmitterReadiness idle = TacticalReadinessFixtures.idleTractor(2);
        TacticalReadinessProjection report =
                TacticalReadinessProjection.unarmed().withTractors(List.of(designated, idle), 4);
        assertEquals(4, report.omittedTractors());
        assertThrows(IllegalArgumentException.class, () -> TacticalReadinessProjection.unarmed()
                .withTractors(List.of(TacticalReadinessFixtures.idleTractor(2)), 0), "a gap before slot 2");
        assertThrows(IllegalArgumentException.class, () -> TacticalReadinessProjection.unarmed()
                .withTractors(List.of(designated), 1), "an omitted count on a list that is not full");
        assertThrows(IllegalArgumentException.class, () -> TacticalReadinessProjection.unarmed()
                .withTractors(List.of(designated, idle), 256), "past a byte of omitted emitters");
        assertEquals(3, TacticalReadinessProjection.unarmed().withTractors(List.of(designated, idle), 4, 3)
                .omittedTractorsHolding());
        assertThrows(IllegalArgumentException.class, () -> TacticalReadinessProjection.unarmed()
                .withTractors(List.of(designated, idle), 4, 5), "more omitted emitters holding than omitted");
        assertThrows(IllegalArgumentException.class, () -> TacticalReadinessProjection.unarmed()
                .withTractors(List.of(designated, idle), 4, -1), "a negative holding count");
        assertEquals(3, TacticalReadinessFixtures.idleTractor(3).slot(),
                "Operations may display the third emitter");
        assertEquals(12, TacticalReadinessFixtures.idleTractor(12).slot(),
                "the twelfth emitter is the last supported slot (tractor v2)");
        assertThrows(IllegalArgumentException.class, () -> TacticalReadinessFixtures.idleTractor(13),
                "no thirteenth row");
        assertThrows(IllegalArgumentException.class, () -> new TractorEmitterReadiness(1, ComponentGrade.STANDARD,
                true, false, Optional.of(TractorMode.HOLD), 500, PowerFeed.FED, ThermalAlarmLevel.NOMINAL,
                FireTargetRelation.UNIDENTIFIED, Optional.of(new ContactToken(3L)), 10, 0, Optional.empty()),
                "a token for a hull the seat holds no contact on");
        assertThrows(IllegalArgumentException.class, () -> new TractorEmitterReadiness(1, ComponentGrade.STANDARD,
                true, false, Optional.empty(), 500, PowerFeed.FED, ThermalAlarmLevel.NOMINAL,
                FireTargetRelation.OTHER_CONTACT, Optional.of(new ContactToken(3L)), 0, 0, Optional.empty()),
                "a held hull on a beam that holds nothing");
        assertThrows(IllegalArgumentException.class, () -> new TractorEmitterReadiness(1, ComponentGrade.STANDARD,
                true, false, Optional.of(TractorMode.RELEASE), 500, PowerFeed.FED, ThermalAlarmLevel.NOMINAL,
                FireTargetRelation.UNIDENTIFIED, Optional.empty(), 0, 0, Optional.empty()),
                "a beam holding by RELEASE");
        assertThrows(IllegalArgumentException.class, () -> new TractorEmitterReadiness(1, ComponentGrade.STANDARD,
                true, false, Optional.empty(), 505, PowerFeed.FED, ThermalAlarmLevel.NOMINAL,
                FireTargetRelation.NONE, Optional.empty(), 0, 0, Optional.empty()), "strength off its step");
        assertThrows(IllegalArgumentException.class, () -> new TractorEmitterReadiness(1, ComponentGrade.STANDARD,
                true, false, Optional.empty(), 500, PowerFeed.FED, ThermalAlarmLevel.NOMINAL,
                FireTargetRelation.NONE, Optional.empty(), 12, 0, Optional.empty()),
                "a length on a beam holding nothing");
        assertEquals(560, TractorEmitterReadiness.quantiseStrength(557));
        assertEquals(100, TractorEmitterReadiness.quantiseStrength(20));
        assertEquals(300, TractorEmitterReadiness.quantiseStrain(0.26));
        assertEquals(1000, TractorEmitterReadiness.quantiseStrain(Double.NaN));
        assertEquals(255, TractorEmitterReadiness.quantiseMetres(400.0));
    }
}
