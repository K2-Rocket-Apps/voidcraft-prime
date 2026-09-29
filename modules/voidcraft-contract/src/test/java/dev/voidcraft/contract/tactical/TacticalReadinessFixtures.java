package dev.voidcraft.contract.tactical;

import dev.voidcraft.model.component.ComponentGrade;
import dev.voidcraft.model.firecontrol.BankFamily;
import dev.voidcraft.model.firecontrol.BankSector;
import dev.voidcraft.model.firecontrol.FireTargetRelation;
import dev.voidcraft.model.firecontrol.WeaponBank;
import dev.voidcraft.model.launcher.LauncherFaultCode;
import dev.voidcraft.model.pointdefense.PointDefenseMode;
import dev.voidcraft.model.power.ThermalAlarmLevel;
import dev.voidcraft.model.projectile.MunitionKind;
import dev.voidcraft.model.sensor.ContactToken;
import dev.voidcraft.model.tractor.TractorFaultCode;
import dev.voidcraft.model.tractor.TractorMode;
import dev.voidcraft.model.weapon.WeaponFaultCode;
import dev.voidcraft.model.weapon.WeaponKind;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/** Reports shared by the contract's tactical readiness tests. */
final class TacticalReadinessFixtures {

    private TacticalReadinessFixtures() {
    }

    static WeaponMountReadiness readyBeam(int slot) {
        return new WeaponMountReadiness(slot, WeaponKind.BEAM, Optional.empty(), 1000, 250,
                PowerFeed.IDLE, ThermalAlarmLevel.NOMINAL, 0, 0);
    }

    static WeaponMountReadiness chargingSpinal(int slot) {
        return new WeaponMountReadiness(slot, WeaponKind.SPINAL,
                Optional.of(WeaponFaultCode.INSUFFICIENT_CHARGE), 350, 1000,
                PowerFeed.SHORT, ThermalAlarmLevel.WARNING, 650, 3);
    }

    static LauncherReadiness torpedoTube(int slot) {
        return new LauncherReadiness(slot, MunitionKind.TORPEDO, Optional.empty(), PowerFeed.FED,
                ThermalAlarmLevel.NOMINAL, 100, 0,
                Optional.of(new MagazineReadiness(MunitionKind.TORPEDO, 3, 4, 10, true)));
    }

    static LauncherReadiness unwiredRack(int slot) {
        return new LauncherReadiness(slot, MunitionKind.MISSILE,
                Optional.of(LauncherFaultCode.LAUNCHER_UNKNOWN), PowerFeed.UNFED,
                ThermalAlarmLevel.NOMINAL, 0, 0, Optional.empty());
    }

    static PointDefenseMountReadiness pointDefense(int slot, PointDefenseMode mode, boolean engaging) {
        return new PointDefenseMountReadiness(slot, mode, true, engaging, PowerFeed.FED,
                ThermalAlarmLevel.NOMINAL, 150);
    }

    /** A phaser array of one class on one sector, ready, bearing or not. */
    static WeaponMountReadiness phaser(int slot, ComponentGrade grade, BankSector sector, boolean bearing) {
        return new WeaponMountReadiness(slot, WeaponKind.PHASER_ARRAY, Optional.empty(), 1000, 200,
                PowerFeed.FED, ThermalAlarmLevel.NOMINAL, 0, 0, grade, sector, bearing);
    }

    /** A cooling torpedo tube on one sector. */
    static LauncherReadiness coolingTube(int slot, BankSector sector, boolean bearing) {
        return new LauncherReadiness(slot, MunitionKind.TORPEDO, Optional.of(LauncherFaultCode.ON_COOLDOWN),
                PowerFeed.FED, ThermalAlarmLevel.NOMINAL, 250, 4,
                Optional.of(new MagazineReadiness(MunitionKind.TORPEDO, 3, 4, 10, true)),
                ComponentGrade.CAPITAL, sector, bearing);
    }

    /**
     * A hull carrying every row the report can hold and more, so every list is full and omits; the
     * seat holds a target, the bearing rows lead, and every one of the 24 banks is reported.
     */
    static TacticalReadinessProjection fullComplement() {
        List<WeaponMountReadiness> weapons = new ArrayList<>();
        for (int slot = 9; slot <= TacticalReadinessProjection.MAXIMUM_WEAPONS; slot++) {
            weapons.add(phaser(slot, ComponentGrade.values()[slot % 3], BankSector.PORT, true));
        }
        for (int slot = 1; slot <= 8; slot++) {
            weapons.add(slot % 2 == 0 ? chargingSpinal(slot) : readyBeam(slot));
        }
        List<LauncherReadiness> launchers = new ArrayList<>();
        launchers.add(coolingTube(7, BankSector.BOW, true));
        launchers.add(coolingTube(8, BankSector.BOW, true));
        for (int slot = 1; slot <= 6; slot++) {
            launchers.add(slot % 2 == 0 ? unwiredRack(slot) : torpedoTube(slot));
        }
        List<PointDefenseMountReadiness> pointDefense = new ArrayList<>();
        for (int slot = 1; slot <= TacticalReadinessProjection.MAXIMUM_POINT_DEFENSE; slot++) {
            pointDefense.add(new PointDefenseMountReadiness(slot, PointDefenseMode.values()[slot % 3], true,
                    slot % 2 == 0, PowerFeed.FED, ThermalAlarmLevel.NOMINAL, 150, ComponentGrade.values()[slot % 3]));
        }
        return new TacticalReadinessProjection(weapons, 4, launchers, 2, pointDefense, 7, true, everyBank(),
                List.of(pulling(1, FireTargetRelation.DESIGNATED, 7L), idleTractor(2)), 3, 1);
    }

    /** A capital emitter pulling a hull the seat knows by its own token, or holds no contact on. */
    static TractorEmitterReadiness pulling(int slot, FireTargetRelation relation, long token) {
        boolean named = relation == FireTargetRelation.DESIGNATED || relation == FireTargetRelation.OTHER_CONTACT;
        return new TractorEmitterReadiness(slot, ComponentGrade.CAPITAL, true, false, Optional.of(TractorMode.PULL),
                600, PowerFeed.SHORT, ThermalAlarmLevel.WARNING, relation,
                named ? Optional.of(new ContactToken(token)) : Optional.empty(), 42, 300, Optional.empty());
    }

    /** A standard emitter holding nothing, last refused for want of a lock. */
    static TractorEmitterReadiness idleTractor(int slot) {
        return new TractorEmitterReadiness(slot, ComponentGrade.STANDARD, true, false, Optional.empty(), 1000,
                PowerFeed.IDLE, ThermalAlarmLevel.NOMINAL, FireTargetRelation.NONE, Optional.empty(), 0, 0,
                Optional.of(TractorFaultCode.NO_LOCK));
    }

    /** One row for each of the 24 banks, with every hold reason and class represented. */
    static List<BankReadiness> everyBank() {
        List<BankReadiness> banks = new ArrayList<>();
        for (WeaponBank bank : WeaponBank.all()) {
            int index = bank.index();
            BankHold hold = BankHold.values()[index % BankHold.values().length];
            int mounts = 3 + index;
            int ready = hold == BankHold.NONE ? mounts : index % 3;
            int bearing = index % 4;
            banks.add(new BankReadiness(bank, mounts, ready, bearing, Math.min(ready, bearing),
                    ComponentGrade.values()[index % 3], hold, (index % 5) * 50, hold == BankHold.NONE ? 0 : index,
                    bank.family() == BankFamily.LAUNCHER ? 2 * index : 0));
        }
        return banks;
    }
}
