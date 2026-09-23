package dev.voidcraft.contract.tactical;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.launcher.LauncherFaultCode;
import dev.voidcraft.model.power.ThermalAlarmLevel;
import dev.voidcraft.model.projectile.MunitionKind;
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
}
