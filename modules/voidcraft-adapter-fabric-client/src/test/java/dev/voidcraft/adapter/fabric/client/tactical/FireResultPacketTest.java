package dev.voidcraft.adapter.fabric.client.tactical;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.adapter.fabric.tactical.FireResultPacket;
import dev.voidcraft.contract.tactical.FireResultCodec;
import dev.voidcraft.contract.tactical.FireResultProjection;
import dev.voidcraft.model.firecontrol.BankSelector;
import dev.voidcraft.model.firecontrol.FireMount;
import dev.voidcraft.model.firecontrol.FireOutcome;
import dev.voidcraft.model.firecontrol.FireRefusal;
import dev.voidcraft.model.firecontrol.FireResult;
import dev.voidcraft.model.firecontrol.FireTargetRelation;
import dev.voidcraft.model.firecontrol.SalvoResult;
import dev.voidcraft.model.firecontrol.WeaponBank;
import dev.voidcraft.model.sensor.ContactToken;
import dev.voidcraft.model.shield.ShieldRegion;
import io.netty.buffer.Unpooled;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import net.minecraft.network.FriendlyByteBuf;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** The fire-result channel's wire contract (ADR-0067). */
class FireResultPacketTest {

    private static FireResult hit() {
        return hit(12L);
    }

    private static FireResult hit(long sequence) {
        return new FireResult(sequence, FireMount.WEAPON, 1, FireOutcome.HIT_SHIELD, Optional.empty(), 0,
                FireTargetRelation.DESIGNATED, Optional.of(new ContactToken(4L)), Optional.of(ShieldRegion.AFT),
                250, false, 0, 0, 0, Optional.empty(), -1, -1, 128);
    }

    @Test
    void theTableReceivesEveryNewResultBetweenDrawsWithoutReplayingTheInitialHistory() {
        var cursor = new FireResultClientState.Cursor();
        long ship = 704;
        try {
            FireResultClientState.accept(ship, new FireResultProjection(List.of(hit(41))), 50);
            assertTrue(cursor.read(ship, 50).isEmpty());
            var pair = new FireResultProjection(List.of(hit(41), hit(42), hit(43)));
            FireResultClientState.accept(ship, pair, 51);
            FireResultClientState.accept(ship, pair, 51);
            FireResultClientState.accept(ship, new FireResultProjection(List.of(hit(43), hit(44))), 52);
            assertEquals(List.of(hit(42), hit(43), hit(44)), cursor.read(ship, 52));
            assertTrue(cursor.read(ship, 52).isEmpty());
            assertEquals(Optional.of(hit(44)), FireResultClientState.latest(ship));
            FireResultClientState.accept(ship, new FireResultProjection(List.of(hit(45))), 53);
            FireResultClientState.clear(ship);
            assertTrue(cursor.read(ship, 53).isEmpty());
        } finally {
            FireResultClientState.clear(ship);
        }
    }

    @Test
    void aReopenedSeatDoesNotReplayOldShotsOrCrossShipBoundaries() {
        var cursor = new FireResultClientState.Cursor();
        try {
            FireResultClientState.accept(706, new FireResultProjection(List.of(hit(1))), 100);
            assertTrue(cursor.read(706, 100).isEmpty());
            FireResultClientState.accept(706, new FireResultProjection(List.of(hit(2))), 101);
            assertTrue(cursor.read(706, 122).isEmpty());
            FireResultClientState.accept(707, new FireResultProjection(List.of(hit(3))), 123);
            assertTrue(cursor.read(707, 123).isEmpty());
            FireResultClientState.clear(707);
            FireResultClientState.accept(707, new FireResultProjection(List.of(hit(4))), 124);
            assertTrue(cursor.read(707, 124).isEmpty());
            FireResultClientState.accept(707, new FireResultProjection(List.of(hit(5))), 125);
            assertEquals(List.of(hit(5)), cursor.read(707, 125));
        } finally {
            FireResultClientState.clear(706);
            FireResultClientState.clear(707);
        }
    }

    @Test
    void anInFlightResultCanResolveOnceAndTheFirstShotWorksOnAnEmptySeat() {
        var cursor = new FireResultClientState.Cursor();
        var launch = new FireResult(7, FireMount.LAUNCHER, 1, FireOutcome.LAUNCHED, Optional.empty(), 0,
                FireTargetRelation.NONE, Optional.empty(), Optional.empty(), 0, false, 0, 0, 0,
                Optional.empty(), -1, -1, 128);
        var landed = new FireResult(7, FireMount.LAUNCHER, 1, FireOutcome.HIT_SHIELD, Optional.empty(), 0,
                FireTargetRelation.DESIGNATED, Optional.of(new ContactToken(4)), Optional.of(ShieldRegion.AFT),
                250, false, 0, 0, 0, Optional.empty(), -1, -1, 128);
        try {
            assertTrue(cursor.read(708, 10).isEmpty());
            FireResultClientState.accept(708, new FireResultProjection(List.of(launch)), 11);
            FireResultClientState.accept(708, new FireResultProjection(List.of(landed)), 11);
            FireResultClientState.accept(708, new FireResultProjection(List.of(landed)), 12);
            assertEquals(List.of(launch, landed), cursor.read(708, 12));
            assertEquals(1, FireResultClientState.ageOfLatest(708, 12));
        } finally {
            FireResultClientState.clear(708);
        }
    }

    @Test
    void aBankImpactOmittedFromAFullPacketDoesNotPlayTwiceWhenItFitsAgain() {
        var cursor = new FireResultClientState.Cursor();
        long ship = 705;
        var banks = WeaponBank.all().stream().map(SalvoResult.Bank::empty).toList();
        var salvo = Optional.of(new SalvoResult(8, Optional.of(BankSelector.ALL_BEARING), Optional.empty(), banks));
        var singles = List.of(hit(1), hit(2), hit(3), hit(4));
        var small = Optional.of(new SalvoResult(9, Optional.of(BankSelector.ALL_BEARING), Optional.empty(),
                banks.subList(0, 1)));
        var packet = new FireResultProjection(singles, small, Optional.of(hit(8)));
        try {
            FireResultClientState.accept(ship, new FireResultProjection(singles), 100);
            assertTrue(cursor.read(ship, 100).isEmpty());
            FireResultClientState.accept(ship, packet, 101);
            assertEquals(List.of(hit(8)), cursor.read(ship, 101));
            FireResultClientState.accept(ship, new FireResultProjection(singles, salvo), 102);
            assertTrue(cursor.read(ship, 102).isEmpty());
            FireResultClientState.accept(ship, packet, 103);
            assertTrue(cursor.read(ship, 103).isEmpty());
        } finally {
            FireResultClientState.clear(ship);
        }
    }

    @Test
    @DisplayName("a seat's results round-trip exactly, and a removal round-trips as a removal")
    void roundTrips() {
        FireResultProjection results = new FireResultProjection(List.of(
                FireResult.refused(11L, FireMount.WEAPON, 1, FireRefusal.OUT_OF_ARC, 0), hit()));
        FriendlyByteBuf buf = new FriendlyByteBuf(Unpooled.buffer());
        FireResultPacket.write(buf, FireResultPacket.Payload.results(99L, results));
        FireResultPacket.Payload read = FireResultPacket.read(buf);
        assertEquals(99L, read.shipId());
        assertEquals(Optional.of(results), read.results());

        FriendlyByteBuf clear = new FriendlyByteBuf(Unpooled.buffer());
        FireResultPacket.write(clear, FireResultPacket.Payload.clear(99L));
        assertEquals(Optional.empty(), FireResultPacket.read(clear).results());
    }

    @Test
    @DisplayName("the widest projection fits the channel's byte bound, and trailing bytes are refused")
    void boundedAndStrict() {
        List<SalvoResult.Bank> banks = new ArrayList<>();
        for (WeaponBank bank : WeaponBank.all()) {
            banks.add(SalvoResult.Bank.empty(bank));
        }
        FireResultProjection widest = new FireResultProjection(List.of(hit(), hit(), hit(), hit()),
                Optional.of(new SalvoResult(8L, Optional.of(BankSelector.ALL_BEARING), Optional.empty(), banks)));
        assertEquals(FireResultPacket.MAX_ENCODED_BYTES, new FireResultCodec().encode(widest).length,
                "the bound is exactly the widest projection, a salvo naming every bank included");
        FriendlyByteBuf buf = new FriendlyByteBuf(Unpooled.buffer());
        FireResultPacket.write(buf, FireResultPacket.Payload.results(1L, widest));
        buf.writeByte(0);
        assertThrows(IllegalArgumentException.class, () -> FireResultPacket.read(buf));
    }
}
