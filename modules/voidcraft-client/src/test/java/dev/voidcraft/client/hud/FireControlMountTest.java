package dev.voidcraft.client.hud;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.contract.tactical.PowerFeed;
import dev.voidcraft.contract.tactical.TacticalReadinessProjection;
import dev.voidcraft.contract.tactical.WeaponMountReadiness;
import dev.voidcraft.model.power.ThermalAlarmLevel;
import dev.voidcraft.model.weapon.WeaponFaultCode;
import dev.voidcraft.model.weapon.WeaponKind;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** Issue #224: the pip leads for the mount fire control commands, and for nothing it would have to guess. */
class FireControlMountTest {

    private static WeaponMountReadiness mount(int slot, WeaponKind kind, Optional<WeaponFaultCode> blocking) {
        return new WeaponMountReadiness(
                slot, kind, blocking, 1000, 250, PowerFeed.FED, ThermalAlarmLevel.NOMINAL, 0, 0);
    }

    private static Optional<TacticalReadinessProjection> armed(WeaponMountReadiness... weapons) {
        return Optional.of(new TacticalReadinessProjection(List.of(weapons), 0, List.of(), 0, List.of(), 0));
    }

    @Test
    @DisplayName("a beam or spinal mount in slot one resolves in the tick it fires: its round speed is hitscan")
    void anEnergyWeaponIsHitscan() {
        assertEquals(LeadSolution.HITSCAN,
                FireControlMount.roundSpeed(armed(mount(1, WeaponKind.BEAM, Optional.empty()))));
        assertEquals(LeadSolution.HITSCAN, FireControlMount.roundSpeed(armed(
                mount(1, WeaponKind.SPINAL, Optional.empty()), mount(2, WeaponKind.BEAM, Optional.empty()))));
    }

    @Test
    @DisplayName("a mount that cannot fire this instant is still the one being aimed")
    void aChargingMountStillLeads() {
        assertEquals(LeadSolution.HITSCAN, FireControlMount.roundSpeed(
                armed(mount(1, WeaponKind.BEAM, Optional.of(WeaponFaultCode.ON_COOLDOWN)))));
    }

    @Test
    @DisplayName("an inoperative mount fires nothing, so there is nothing to lead for")
    void anInoperativeMountHasNoSpeed() {
        assertTrue(Double.isNaN(FireControlMount.roundSpeed(
                armed(mount(1, WeaponKind.BEAM, Optional.of(WeaponFaultCode.INOPERATIVE))))));
    }

    @Test
    @DisplayName("no report, an unarmed hull, or nothing in slot one is no round speed, never a guessed one")
    void noMountIsNoSpeed() {
        assertTrue(Double.isNaN(FireControlMount.roundSpeed(Optional.empty())));
        assertTrue(Double.isNaN(FireControlMount.roundSpeed(Optional.of(TacticalReadinessProjection.unarmed()))));
        assertTrue(Double.isNaN(FireControlMount.roundSpeed(armed(mount(2, WeaponKind.BEAM, Optional.empty())))),
                "slot two is not the mount fire control commands");
    }
}
