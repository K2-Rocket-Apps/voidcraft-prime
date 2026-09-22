package dev.voidcraft.contract.tactical;

import dev.voidcraft.model.launcher.LauncherFaultCode;
import dev.voidcraft.model.pointdefense.PointDefenseMode;
import dev.voidcraft.model.power.ThermalAlarmLevel;
import dev.voidcraft.model.projectile.MunitionKind;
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

    /** A hull carrying every row the report can hold and more, so every list is full and omits. */
    static TacticalReadinessProjection fullComplement() {
        List<WeaponMountReadiness> weapons = new ArrayList<>();
        for (int slot = 1; slot <= TacticalReadinessProjection.MAXIMUM_WEAPONS; slot++) {
            weapons.add(slot % 2 == 0 ? chargingSpinal(slot) : readyBeam(slot));
        }
        List<LauncherReadiness> launchers = new ArrayList<>();
        for (int slot = 1; slot <= TacticalReadinessProjection.MAXIMUM_LAUNCHERS; slot++) {
            launchers.add(slot % 2 == 0 ? unwiredRack(slot) : torpedoTube(slot));
        }
        List<PointDefenseMountReadiness> pointDefense = new ArrayList<>();
        for (int slot = 1; slot <= TacticalReadinessProjection.MAXIMUM_POINT_DEFENSE; slot++) {
            pointDefense.add(pointDefense(slot, PointDefenseMode.values()[slot % 3], slot % 2 == 0));
        }
        return new TacticalReadinessProjection(weapons, 4, launchers, 2, pointDefense, 7);
    }
}
