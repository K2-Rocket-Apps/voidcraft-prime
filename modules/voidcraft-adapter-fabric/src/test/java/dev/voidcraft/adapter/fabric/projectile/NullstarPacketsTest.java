package dev.voidcraft.adapter.fabric.projectile;

import static org.junit.jupiter.api.Assertions.assertEquals;

import dev.voidcraft.model.component.ComponentGrade;
import dev.voidcraft.model.weapon.NullstarLedger;
import io.netty.buffer.Unpooled;
import java.util.List;
import net.minecraft.network.FriendlyByteBuf;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** Wire contract for the three Nullstar presentation packets. */
class NullstarPacketsTest {

    @Test
    @DisplayName("detonate packet round-trips and costs its documented budget")
    void detonateRoundTrips() {
        NullstarDetonatePacket.Payload sent = new NullstarDetonatePacket.Payload(
                42L, (byte) ComponentGrade.CAPITAL.wireCode(), 10.5, -20.25, 30.125, 0.0, 1.0, 0.0);
        FriendlyByteBuf buf = new FriendlyByteBuf(Unpooled.buffer());
        NullstarDetonatePacket.write(buf, sent);
        assertEquals(NullstarDetonatePacket.ENCODED_BYTES, buf.readableBytes());
        NullstarDetonatePacket.Payload received = NullstarDetonatePacket.read(buf);
        assertEquals(0, buf.readableBytes());
        assertEquals(sent, received);
    }

    @Test
    @DisplayName("wave progress packet round-trips sampled cells and its documented budget")
    void progressRoundTrips() {
        NullstarWaveProgressPacket.Payload sent = new NullstarWaveProgressPacket.Payload(
                99L, 48, 12, List.of(1, 2, 3, 4, 5, 6));
        FriendlyByteBuf buf = new FriendlyByteBuf(Unpooled.buffer());
        NullstarWaveProgressPacket.write(buf, sent);
        assertEquals(NullstarWaveProgressPacket.encodedBytes(sent), buf.readableBytes());
        NullstarWaveProgressPacket.Payload received = NullstarWaveProgressPacket.read(buf);
        assertEquals(0, buf.readableBytes());
        assertEquals(sent, received);
    }

    @Test
    @DisplayName("wave end packet round-trips ledger snapshot fields")
    void endRoundTrips() {
        NullstarWaveEndPacket.Payload sent = new NullstarWaveEndPacket.Payload(
                7L, 96, (byte) NullstarLedger.Bucket.DISSIPATED_RADIUS.ordinal(), 250_000L, 0L, 0L);
        FriendlyByteBuf buf = new FriendlyByteBuf(Unpooled.buffer());
        NullstarWaveEndPacket.write(buf, sent);
        assertEquals(NullstarWaveEndPacket.ENCODED_BYTES, buf.readableBytes());
        NullstarWaveEndPacket.Payload received = NullstarWaveEndPacket.read(buf);
        assertEquals(0, buf.readableBytes());
        assertEquals(sent, received);
    }
}
