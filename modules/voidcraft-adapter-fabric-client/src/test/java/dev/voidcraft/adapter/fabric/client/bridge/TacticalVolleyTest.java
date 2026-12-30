package dev.voidcraft.adapter.fabric.client.bridge;

import static org.junit.jupiter.api.Assertions.assertEquals;

import dev.voidcraft.model.firecontrol.BankFamily;
import dev.voidcraft.model.firecontrol.BankSector;
import dev.voidcraft.model.firecontrol.SalvoCount;
import dev.voidcraft.model.firecontrol.SalvoResult;
import dev.voidcraft.model.firecontrol.WeaponBank;
import dev.voidcraft.model.sensor.PowerNetworkReading;
import dev.voidcraft.model.sensor.SubsystemClass;
import dev.voidcraft.model.targeting.AimSpec;
import dev.voidcraft.model.targeting.TargetGroup;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;

class TacticalVolleyTest {
    @Test
    void movingToTheNextReactorWaitsForTheClearArrayEvenWhenTheOtherSeesOwnHull() {
        var phaser = new WeaponBank(BankFamily.PHASER, BankSector.BOW);
        var beam = new WeaponBank(BankFamily.BEAM, BankSector.BOW);
        var launcher = new WeaponBank(BankFamily.LAUNCHER, BankSector.BOW);
        var mixed = SalvoResult.Bank.empty(phaser).plus(SalvoCount.COOLING).plus(SalvoCount.OWN_HULL);
        var distant = SalvoResult.Bank.empty(beam).plus(SalvoCount.OUT_OF_RANGE);
        var cycling = SalvoResult.Bank.empty(launcher).plus(SalvoCount.COOLING);
        var result = new SalvoResult(9, Optional.empty(), Optional.empty(), List.of(mixed, distant, cycling));
        assertEquals(true, TacticalVolley.cycling(result));
        var volley = new TacticalVolley();
        volley.observeBanks(result);
        assertEquals(false, volley.canTrigger(phaser, 1));
        assertEquals(true, volley.canTrigger(phaser, 2));
        assertEquals(false, volley.canTrigger(beam, 1));
        assertEquals(true, volley.canTrigger(launcher, 1));
        assertEquals(false, volley.canTrigger(launcher, 0));
        volley.hold();
        assertEquals(true, volley.canTrigger(phaser, 1));
        assertEquals(true, volley.canTrigger(beam, 1));
    }

    @Test
    void noCoolingMountAndExplicitHoldsStillDisarm() {
        var phaser = new WeaponBank(BankFamily.PHASER, BankSector.BOW);
        var blocked = SalvoResult.Bank.empty(phaser).plus(SalvoCount.OWN_HULL);
        assertEquals(false, TacticalVolley.cycling(new SalvoResult(1, Optional.empty(),
                Optional.empty(), List.of(blocked))));
        for (var reason : List.of(SalvoCount.CLOAKED, SalvoCount.HELD, SalvoCount.OFFLINE,
                SalvoCount.NO_TARGET, SalvoCount.NO_POWER)) {
            var held = blocked.plus(SalvoCount.COOLING).plus(reason);
            assertEquals(false, TacticalVolley.cycling(new SalvoResult(1, Optional.empty(),
                    Optional.empty(), List.of(held))));
        }
    }

    @Test
    void aNetworkIncludesCurrentSurveyMembersAndIgnoresStaleRowsAndUnrelatedPower() {
        var bus = new PowerNetworkReading(2, 17, 1);
        var order = AimSpec.Salvo.network(2, 17, false, false);
        var parts = List.of(
                new TargetDesk.Part(0, SubsystemClass.POWER_PLANT, 0, null),
                new TargetDesk.Part(1, SubsystemClass.POWER_PLANT, 100, null),
                new TargetDesk.Part(16, SubsystemClass.POWER_STORAGE, 75, null, null,
                        TargetGroup.Function.STANDARD, 2, 17),
                new TargetDesk.Part(17, SubsystemClass.POWER_PLANT, 100, null, null,
                        TargetGroup.Function.STANDARD, 2, 16),
                new TargetDesk.Part(18, SubsystemClass.POWER, 100, null, null,
                        TargetGroup.Function.STANDARD, 2, 17));
        var count = TacticalVolley.progress(order, parts, List.of(bus));
        assertEquals(1, count.left());
        assertEquals(1, count.down());
        assertEquals(2, count.total());
        assertEquals(0, TacticalVolley.progress(order, parts, List.of()).total());
        var destroy = AimSpec.Salvo.network(2, 17, true, false);
        assertEquals(2, TacticalVolley.progress(destroy, parts, List.of(bus)).left());
    }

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
    void cameraOffersANewPickAfterDisableButAlwaysKeepsHoldAvailable() {
        var disable = new AimSpec.Salvo(AimSpec.Salvo.SHIP);
        var destroy = new AimSpec.Salvo(AimSpec.Salvo.SHIP | AimSpec.Salvo.DESTROY);
        assertEquals(false, BridgeTactical.cameraFire(false, disable, true));
        assertEquals(false, BridgeTactical.cameraFire(false, null, false));
        assertEquals(true, BridgeTactical.cameraFire(false, disable, false));
        assertEquals(true, BridgeTactical.cameraFire(false, destroy, true));
        assertEquals(true, BridgeTactical.cameraFire(true, disable, true));
        assertEquals(true, BridgeTactical.cameraFire(true, null, true));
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
