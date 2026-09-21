package dev.voidcraft.adapter.fabric.damage;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.netty.buffer.Unpooled;
import net.minecraft.network.FriendlyByteBuf;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** The hull impact channel's wire contract: what it costs, what round-trips, what is refused. */
class HullImpactPacketTest {

    private static HullImpactPacket.Payload visual() {
        return new HullImpactPacket.Payload(
                42L, 3, 200, 10.5, 0.5, 0.5, false, "", "");
    }

    private static HullImpactPacket.Payload withSystem() {
        return new HullImpactPacket.Payload(
                42L, 3, 200, 10.5, 0.5, 0.5, true, "voidcraft", "reactor");
    }

    private static HullImpactPacket.Payload overTheWire(HullImpactPacket.Payload sent) {
        FriendlyByteBuf buf = new FriendlyByteBuf(Unpooled.buffer());
        HullImpactPacket.write(buf, sent);
        HullImpactPacket.Payload received = HullImpactPacket.read(buf);
        assertEquals(0, buf.readableBytes(), "the reader must consume exactly what was written");
        return received;
    }

    @Test
    @DisplayName("a payload with no system costs exactly the documented minimum")
    void visualPayloadCostsTheDocumentedMinimum() {
        FriendlyByteBuf buf = new FriendlyByteBuf(Unpooled.buffer());
        HullImpactPacket.write(buf, visual());
        assertEquals(HullImpactPacket.MIN_ENCODED_BYTES, buf.readableBytes());
    }

    @Test
    @DisplayName("a payload with a system costs more than the minimum, for the two extra strings")
    void systemPayloadCostsMoreThanTheMinimum() {
        FriendlyByteBuf buf = new FriendlyByteBuf(Unpooled.buffer());
        HullImpactPacket.write(buf, withSystem());
        assertTrue(buf.readableBytes() > HullImpactPacket.MIN_ENCODED_BYTES);
    }

    @Test
    @DisplayName("a visual-only payload round-trips exactly, with an empty system")
    void visualPayloadRoundTrips() {
        HullImpactPacket.Payload received = overTheWire(visual());
        assertEquals(visual(), received);
        assertFalse(received.hasSystem());
        assertEquals("", received.systemNamespace());
        assertEquals("", received.systemPath());
    }

    @Test
    @DisplayName("a station payload round-trips exactly, system included")
    void stationPayloadRoundTrips() {
        HullImpactPacket.Payload received = overTheWire(withSystem());
        assertEquals(withSystem(), received);
        assertTrue(received.hasSystem());
        assertEquals("voidcraft", received.systemNamespace());
        assertEquals("reactor", received.systemPath());
    }

    @Test
    @DisplayName("intensity is bounded to one unsigned byte")
    void intensityIsBoundedToOneByte() {
        assertThrows(IllegalArgumentException.class,
                () -> new HullImpactPacket.Payload(1L, 0, -1, 0, 0, 0, false, "", ""));
        assertThrows(IllegalArgumentException.class,
                () -> new HullImpactPacket.Payload(1L, 0, 256, 0, 0, 0, false, "", ""));
        assertEquals(255, overTheWire(
                new HullImpactPacket.Payload(1L, 0, 255, 0, 0, 0, false, "", "")).intensity());
        assertEquals(0, overTheWire(
                new HullImpactPacket.Payload(1L, 0, 0, 0, 0, 0, false, "", "")).intensity());
    }

    @Test
    @DisplayName("a payload without a system cannot smuggle a namespace or path")
    void noSystemMeansNoSystemStrings() {
        assertThrows(IllegalArgumentException.class,
                () -> new HullImpactPacket.Payload(1L, 0, 0, 0, 0, 0, false, "voidcraft", ""));
        assertThrows(IllegalArgumentException.class,
                () -> new HullImpactPacket.Payload(1L, 0, 0, 0, 0, 0, false, "", "reactor"));
    }

    @Test
    @DisplayName("every region ordinal round-trips verbatim")
    void everyRegionOrdinalRoundTrips() {
        for (int region = 0; region < 6; region++) {
            HullImpactPacket.Payload sent =
                    new HullImpactPacket.Payload(1L, region, 10, 0, 0, 0, false, "", "");
            assertEquals(region, overTheWire(sent).regionOrdinal());
        }
    }

    @Test
    @DisplayName("a shipyard-scale local position survives the wire exactly")
    void aShipyardScalePositionSurvivesTheWire() {
        HullImpactPacket.Payload sent = new HullImpactPacket.Payload(
                1L, 0, 10, 123_456.5, -654.25, 0.5, false, "", "");
        HullImpactPacket.Payload received = overTheWire(sent);
        assertEquals(123_456.5, received.localX());
        assertEquals(-654.25, received.localY());
        assertEquals(0.5, received.localZ());
    }
}
