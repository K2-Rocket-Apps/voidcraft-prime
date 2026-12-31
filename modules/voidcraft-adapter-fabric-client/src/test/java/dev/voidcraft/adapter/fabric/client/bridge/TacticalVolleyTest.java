package dev.voidcraft.adapter.fabric.client.bridge;

import static org.junit.jupiter.api.Assertions.assertEquals;

import dev.voidcraft.model.firecontrol.BankFamily;
import dev.voidcraft.model.firecontrol.BankSector;
import dev.voidcraft.model.firecontrol.SalvoCount;
import dev.voidcraft.model.firecontrol.SalvoResult;
import dev.voidcraft.model.firecontrol.WeaponBank;
import dev.voidcraft.model.sensor.DisclosedValue;
import dev.voidcraft.model.sensor.PowerNetworkReading;
import dev.voidcraft.model.sensor.SubsystemClass;
import dev.voidcraft.model.targeting.AimSpec;
import dev.voidcraft.model.targeting.TargetGroup;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;

class TacticalVolleyTest {
    @Test
    void aPartialOrderOnlyFinishesOnConfirmedZeroForTheSameSelectedCells() {
        var order = AimSpec.Salvo.panel(TargetGroup.WEAPONS, null);
        var gun = SubsystemClass.WEAPON;
        var a = new DisclosedValue.Vector(1, 2, 3, 1);
        var b = new DisclosedValue.Vector(1, 2, 4, 1);
        var one = new TargetDesk.Part(0, gun, 38, a);
        var two = new TargetDesk.Part(1, gun, 100, b);
        var off = new TargetDesk.Part(0, gun, 0, a);
        var out = new TargetDesk.Part(1, gun, 0, b);
        var picks = TacticalVolley.Picks.capture(order, List.of(one, two), List.of());
        assertEquals(true, picks.confirmed(List.of(off, out), List.of()));
        assertEquals(false, picks.confirmed(List.of(one, out), List.of()));
        assertEquals(false, picks.confirmed(List.of(off), List.of()));
        assertEquals(false, picks.confirmed(List.of(off, new TargetDesk.Part(1, gun, -1, b)), List.of()));
        assertEquals(false, picks.confirmed(List.of(off, new TargetDesk.Part(1, gun, 0, a)), List.of()));
        assertEquals(false, picks.confirmed(List.of(off, out, new TargetDesk.Part(2, gun, 80, a)), List.of()));
        var empty = TacticalVolley.Picks.capture(order, List.of(off, out), List.of());
        assertEquals(false, empty.confirmed(List.of(off, out), List.of()));
        var whole = TacticalVolley.Picks.capture(new AimSpec.Salvo(AimSpec.Salvo.SHIP), List.of(one), List.of());
        assertEquals(false, whole.confirmed(List.of(off), List.of()));
    }

    @Test
    void offlineRequiresTheOriginalBusRevisionAndMembership() {
        var bus = new PowerNetworkReading(2, 17, 1);
        var order = AimSpec.Salvo.network(2, 17, false, false);
        var cell = new DisclosedValue.Vector(1, 2, 3, 1);
        var plant = SubsystemClass.POWER_PLANT;
        var live = List.of(new TargetDesk.Part(0, plant, 1, cell));
        var down = List.of(new TargetDesk.Part(0, plant, 0, cell));
        var picks = TacticalVolley.Picks.capture(order, live, List.of(bus));
        assertEquals(true, picks.confirmed(down, List.of(bus)));
        assertEquals(false, picks.confirmed(down, List.of(new PowerNetworkReading(2, 18, 1))));
        assertEquals(false, picks.confirmed(down, List.of(new PowerNetworkReading(2, 17, 2))));
        assertEquals(false, picks.confirmed(down, List.of()));
    }

    @Test
    void aSinglePressOnlyAnimatesANewerSuccessfulServerReply() {
        var phaser = new WeaponBank(BankFamily.PHASER, BankSector.BOW);
        var fired = SalvoResult.Bank.empty(phaser).plus(SalvoCount.FIRED);
        var result = new SalvoResult(9, Optional.empty(), Optional.empty(), List.of(fired));
        assertEquals(false, TacticalVolley.firedAfter(9, result));
        assertEquals(false, TacticalVolley.firedAfter(10, result));
        assertEquals(true, TacticalVolley.firedAfter(8, result));
        for (var reason : List.of(SalvoCount.OWN_HULL, SalvoCount.NO_TARGET, SalvoCount.NO_POWER,
                SalvoCount.HELD, SalvoCount.COOLING, SalvoCount.CLOAKED, SalvoCount.OUT_OF_RANGE)) {
            var bank = SalvoResult.Bank.empty(phaser).plus(reason);
            var blocked = new SalvoResult(9, Optional.empty(), Optional.empty(), List.of(bank));
            assertEquals(false, TacticalVolley.firedAfter(8, blocked));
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
    void aLateReadingCannotConfirmASelectedPartIsOffline() {
        assertEquals(TacticalVolley.Report.CURRENT, TacticalVolley.freshness(20));
        assertEquals(TacticalVolley.Report.WAIT, TacticalVolley.freshness(21));
        assertEquals(TacticalVolley.Report.WAIT, TacticalVolley.freshness(40));
        assertEquals(TacticalVolley.Report.EXPIRED, TacticalVolley.freshness(41));
    }
}
