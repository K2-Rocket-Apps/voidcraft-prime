package dev.voidcraft.adapter.fabric.client.weapon;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.adapter.fabric.weapon.WeaponFirePacket;
import io.netty.buffer.Unpooled;
import net.minecraft.network.FriendlyByteBuf;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** The fire event's wire contract: exactly what it costs and exactly what it round-trips. */
class WeaponFirePacketTest {

    private static WeaponFirePacket.Payload payload() {
        return new WeaponFirePacket.Payload(
                981_733L, 0, true, 3.0, 2.0, 9.0, 12.5, 2.0, 9.0);
    }

    @Test
    @DisplayName("one fire event costs exactly the documented number of bytes")
    void encodedSizeIsTheDocumentedBudget() {
        FriendlyByteBuf buf = new FriendlyByteBuf(Unpooled.buffer());
        WeaponFirePacket.write(buf, payload());
        assertEquals(WeaponFirePacket.ENCODED_BYTES, buf.readableBytes());
    }

    @Test
    @DisplayName("a burst of shots costs bytes proportional to shots, not to ships")
    void burstThroughputStaysInsideItsBudget() {
        int shots = 48;
        FriendlyByteBuf buf = new FriendlyByteBuf(Unpooled.buffer());
        for (int i = 0; i < shots; i++) {
            WeaponFirePacket.write(buf, payload());
        }
        assertEquals(shots * WeaponFirePacket.ENCODED_BYTES, buf.readableBytes());
        // ADR-0067 doubled the geometry to carry a world-space fallback; 48 shots in one burst is
        // still a few kilobytes, far under ADR-0003's 16 KiB per-observer tick ceiling.
        assertTrue(buf.readableBytes() < 8192,
                "a sustained combat-rate burst must stay well under the per-tick budget, got "
                        + buf.readableBytes() + " bytes");
    }

    @Test
    @DisplayName("the world-space fallback round-trips, and an absent one reads as absent")
    void worldSpanRoundTrips() {
        WeaponFirePacket.Payload sent = new WeaponFirePacket.Payload(
                7L, 0, true, 1.0, 2.0, 3.0, 4.0, 5.0, 6.0, 100.5, 70.5, 3.5, 100.5, 70.5, 38.5);
        FriendlyByteBuf buf = new FriendlyByteBuf(Unpooled.buffer());
        WeaponFirePacket.write(buf, sent);
        WeaponFirePacket.Payload received = WeaponFirePacket.read(buf);
        assertEquals(sent, received);
        assertTrue(received.hasWorldSpan());
        FriendlyByteBuf none = new FriendlyByteBuf(Unpooled.buffer());
        WeaponFirePacket.write(none, payload());
        assertEquals(false, WeaponFirePacket.read(none).hasWorldSpan());
    }

    @Test
    @DisplayName("a payload round-trips exactly")
    void roundTrips() {
        WeaponFirePacket.Payload sent = payload();
        FriendlyByteBuf buf = new FriendlyByteBuf(Unpooled.buffer());
        WeaponFirePacket.write(buf, sent);

        WeaponFirePacket.Payload received = WeaponFirePacket.read(buf);

        assertEquals(0, buf.readableBytes(), "the reader must consume exactly what was written");
        assertEquals(sent.shipId(), received.shipId());
        assertEquals(sent.weaponKindOrdinal(), received.weaponKindOrdinal());
        assertEquals(sent.hit(), received.hit());
        assertEquals(sent.originX(), received.originX());
        assertEquals(sent.originY(), received.originY());
        assertEquals(sent.originZ(), received.originZ());
        assertEquals(sent.endpointX(), received.endpointX());
        assertEquals(sent.endpointY(), received.endpointY());
        assertEquals(sent.endpointZ(), received.endpointZ());
    }

    @Test
    @DisplayName("a miss round-trips its hit flag and its max-range endpoint")
    void missRoundTrips() {
        WeaponFirePacket.Payload sent = new WeaponFirePacket.Payload(
                1L, 1, false, 0.0, 0.0, 0.0, 500.0, 0.0, 0.0);
        FriendlyByteBuf buf = new FriendlyByteBuf(Unpooled.buffer());
        WeaponFirePacket.write(buf, sent);

        WeaponFirePacket.Payload received = WeaponFirePacket.read(buf);

        assertEquals(false, received.hit());
        assertEquals(500.0, received.endpointX());
    }

    @Test
    @DisplayName("model-space coordinates survive the far-from-origin shipyard placements VS uses")
    void farFromOriginCoordinatesSurviveTheWire() {
        WeaponFirePacket.Payload sent = new WeaponFirePacket.Payload(
                1L, 0, true,
                12_345_678.5, -9_876_543.25, 4_194_304.125,
                12_345_690.5, -9_876_543.25, 4_194_304.125);
        FriendlyByteBuf buf = new FriendlyByteBuf(Unpooled.buffer());
        WeaponFirePacket.write(buf, sent);

        WeaponFirePacket.Payload received = WeaponFirePacket.read(buf);

        assertEquals(sent.originX(), received.originX());
        assertEquals(sent.originY(), received.originY());
        assertEquals(sent.originZ(), received.originZ());
        assertEquals(sent.endpointX(), received.endpointX());
    }
}
