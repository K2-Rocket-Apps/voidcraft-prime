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
        return new FireResult(12L, FireMount.WEAPON, 1, FireOutcome.HIT_SHIELD, Optional.empty(), 0,
                FireTargetRelation.DESIGNATED, Optional.of(new ContactToken(4L)), Optional.of(ShieldRegion.AFT),
                250, false, 0, 0, 0, Optional.empty(), -1, -1, 128);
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
