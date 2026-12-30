package dev.voidcraft.adapter.fabric.client.bridge;

import static org.junit.jupiter.api.Assertions.assertEquals;

import dev.voidcraft.model.firecontrol.BankFamily;
import dev.voidcraft.model.firecontrol.BankSector;
import dev.voidcraft.model.firecontrol.SalvoCount;
import dev.voidcraft.model.firecontrol.SalvoResult;
import dev.voidcraft.model.firecontrol.WeaponBank;
import dev.voidcraft.model.targeting.AimSpec;
import dev.voidcraft.model.targeting.TargetGroup;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;

class TacticalVolleyTest {
    @Test
    void aConfirmedMissionKillCompletesOnlyTheWholeShipDisableOrder() {
        var disable = new AimSpec.Salvo(AimSpec.Salvo.SHIP);
        var destroy = new AimSpec.Salvo(AimSpec.Salvo.SHIP | AimSpec.Salvo.DESTROY);
        var weapons = AimSpec.Salvo.panel(TargetGroup.WEAPONS, null);
        assertEquals(true, TacticalVolley.disableComplete(disable, true));
        assertEquals(false, TacticalVolley.disableComplete(disable, false));
        assertEquals(false, TacticalVolley.disableComplete(destroy, true));
        assertEquals(false, TacticalVolley.disableComplete(weapons, true));
        assertEquals(false, TacticalVolley.disableComplete(null, true));
    }

    @Test
    void hitCameraRequiresTheBeamToEndNearTheDisclosedContact() {
        var hit = new dev.voidcraft.model.space.WorldPoint(17, 12, -35);
        assertEquals(true, BridgeTactical.nearHull(hit, 10, 10, -30, 9));
        assertEquals(false, BridgeTactical.nearHull(hit, 10, 10, -30, 4));
        assertEquals(false, BridgeTactical.nearHull(hit, 10, 10, -30, Double.NaN));
        assertEquals(false, BridgeTactical.nearHull(hit, 17, 12, -35, 0));
    }

    @Test
    void oneLateRefreshHoldsFireAndTwoMissedReportsDisarm() {
        assertEquals(TacticalVolley.Report.CURRENT, TacticalVolley.freshness(20));
        assertEquals(TacticalVolley.Report.WAIT, TacticalVolley.freshness(21));
        assertEquals(TacticalVolley.Report.WAIT, TacticalVolley.freshness(40));
        assertEquals(TacticalVolley.Report.EXPIRED, TacticalVolley.freshness(41));
    }

    @Test
    void cyclingIsTemporaryButOtherRefusalsEndFire() {
        var bank = new WeaponBank(BankFamily.PHASER, BankSector.BOW);
        var cooling = SalvoResult.Bank.empty(bank).plus(SalvoCount.COOLING);
        var broadside = SalvoResult.Bank.empty(new WeaponBank(BankFamily.PHASER, BankSector.PORT))
                .plus(SalvoCount.NOT_BEARING);
        var result = new SalvoResult(1, Optional.empty(), Optional.empty(), List.of(cooling, broadside));
        org.junit.jupiter.api.Assertions.assertTrue(TacticalVolley.cycling(result));
        for (var reason : List.of(SalvoCount.HELD, SalvoCount.OUT_OF_RANGE, SalvoCount.NO_POWER)) {
            var refused = new SalvoResult(2, Optional.empty(), Optional.empty(), List.of(cooling.plus(reason)));
            org.junit.jupiter.api.Assertions.assertFalse(TacticalVolley.cycling(refused));
        }
    }

    @Test
    void outOfRangeCannotTriggerOrdersWhileTheOtherBankReloads() {
        var phaser = new WeaponBank(BankFamily.PHASER, BankSector.BOW);
        var launcher = new WeaponBank(BankFamily.LAUNCHER, BankSector.BOW);
        var refused = SalvoResult.Bank.empty(phaser).plus(SalvoCount.OUT_OF_RANGE);
        var fired = SalvoResult.Bank.empty(launcher).plus(SalvoCount.FIRED);
        var volley = new SalvoResult(1, Optional.empty(), Optional.empty(), List.of(refused, fired));
        assertEquals(1 << phaser.index(), TacticalVolley.refusedBanks(volley));
        var mixed = new SalvoResult(2, Optional.empty(), Optional.empty(),
                List.of(refused.plus(SalvoCount.FIRED), fired.plus(SalvoCount.HIT)));
        assertEquals(0, TacticalVolley.refusedBanks(mixed));
    }
}
