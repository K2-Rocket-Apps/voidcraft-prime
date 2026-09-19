package dev.voidcraft.adapter.fabric.pointdefense;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.pointdefense.InterceptOutcome;
import dev.voidcraft.model.pointdefense.PointDefenseTracerStyle;
import io.netty.buffer.Unpooled;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.network.FriendlyByteBuf;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * The point-defense fire channel's wire contract: exactly what it costs, exactly what it
 * round-trips, and that a reader on the network thread never throws.
 */
class PointDefenseFirePacketTest {

    private static PointDefenseFirePacket.Shot shot(int cell, InterceptOutcome outcome) {
        return new PointDefenseFirePacket.Shot(cell, 2 * cell, -cell, 12.25, -3.5, 40.0, outcome.ordinal());
    }

    private static PointDefenseFirePacket.Payload volley(int shots) {
        List<PointDefenseFirePacket.Shot> list = new ArrayList<>();
        for (int i = 0; i < shots; i++) {
            list.add(shot(i, InterceptOutcome.values()[i % InterceptOutcome.values().length]));
        }
        return new PointDefenseFirePacket.Payload(981_733L, list);
    }

    private static PointDefenseFirePacket.Payload overTheWire(PointDefenseFirePacket.Payload sent) {
        FriendlyByteBuf buf = new FriendlyByteBuf(Unpooled.buffer());
        PointDefenseFirePacket.write(buf, sent);
        PointDefenseFirePacket.Payload received = PointDefenseFirePacket.read(buf);
        assertEquals(0, buf.readableBytes(), "the reader must consume exactly what was written");
        return received;
    }

    @Test
    @DisplayName("a volley costs exactly the documented number of bytes, for every shot count")
    void encodedSizeIsTheDocumentedBudget() {
        for (int shots : new int[] {0, 1, 2, 7, PointDefenseFirePacket.MAX_SHOTS}) {
            FriendlyByteBuf buf = new FriendlyByteBuf(Unpooled.buffer());
            PointDefenseFirePacket.write(buf, volley(shots));

            assertEquals(PointDefenseFirePacket.encodedBytes(shots), buf.readableBytes(), shots + " shots");
            assertEquals(
                    PointDefenseFirePacket.HEADER_BYTES + shots * PointDefenseFirePacket.BYTES_PER_SHOT,
                    buf.readableBytes());
        }
    }

    @Test
    @DisplayName("the stated framing overhead is what Minecraft's custom-payload framing really adds")
    void theFramingOverheadIsWhatMinecraftReallyAdds() {
        FriendlyByteBuf channel = new FriendlyByteBuf(Unpooled.buffer());
        channel.writeUtf(PointDefenseFirePacket.CHANNEL.toString());

        // The packet id as a one-byte VarInt, then the channel as a length-prefixed string.
        assertEquals(1 + channel.readableBytes(), PointDefenseFirePacket.WIRE_OVERHEAD_BYTES);
        assertEquals(
                PointDefenseFirePacket.encodedBytes(5) + PointDefenseFirePacket.WIRE_OVERHEAD_BYTES,
                PointDefenseFirePacket.wireBytes(5));
    }

    @Test
    @DisplayName("the largest body is derived from the shot cap the domain and the client also use")
    void theLargestBodyIsDerivedFromTheSharedCap() {
        assertEquals(PointDefenseTracerStyle.MAX_SHOTS_PER_VOLLEY, PointDefenseFirePacket.MAX_SHOTS);
        assertEquals(
                PointDefenseFirePacket.encodedBytes(PointDefenseFirePacket.MAX_SHOTS),
                PointDefenseFirePacket.MAX_ENCODED_BYTES);
    }

    @Test
    @DisplayName("the shot cap fits the one unsigned byte the count rides as, so raising it cannot silently wrap")
    void theShotCapFitsTheCountByte() {
        assertTrue(PointDefenseFirePacket.MAX_SHOTS <= 255,
                "a count written as one byte past 255 would truncate a volley instead of refusing it");
    }

    @Test
    @DisplayName("every outcome round-trips to an equal payload")
    void everyOutcomeRoundTrips() {
        PointDefenseFirePacket.Payload sent = volley(6);

        assertEquals(sent, overTheWire(sent));
        for (InterceptOutcome outcome : InterceptOutcome.values()) {
            PointDefenseFirePacket.Payload one = new PointDefenseFirePacket.Payload(
                    1L, List.of(shot(3, outcome)));
            assertEquals(outcome.ordinal(), overTheWire(one).shots().get(0).outcomeOrdinal());
        }
    }

    @Test
    @DisplayName("an empty volley round-trips as an empty volley")
    void anEmptyVolleyRoundTrips() {
        assertEquals(new PointDefenseFirePacket.Payload(7L, List.of()),
                overTheWire(new PointDefenseFirePacket.Payload(7L, List.of())));
    }

    @Test
    @DisplayName("a shipyard-scale mount cell survives the wire exactly, because model space is not small")
    void aShipyardScaleCellSurvivesTheWire() {
        PointDefenseFirePacket.Shot sent = new PointDefenseFirePacket.Shot(
                -28_669_955, 64, 1_200, 0.25, 0.0, 30.0, InterceptOutcome.HIT.ordinal());

        PointDefenseFirePacket.Shot received =
                overTheWire(new PointDefenseFirePacket.Payload(1L, List.of(sent))).shots().get(0);

        assertEquals(-28_669_955, received.cellX());
        assertEquals(64, received.cellY());
        assertEquals(1_200, received.cellZ());
    }

    @Test
    @DisplayName("the target offset is quantised to the wire step, no further off than half of it")
    void theOffsetIsQuantisedToTheStep() {
        PointDefenseFirePacket.Shot sent = new PointDefenseFirePacket.Shot(
                0, 0, 0, 12.3, -7.61, 59.99, InterceptOutcome.MISS.ordinal());

        PointDefenseFirePacket.Shot received =
                overTheWire(new PointDefenseFirePacket.Payload(1L, List.of(sent))).shots().get(0);

        double half = PointDefenseFirePacket.OFFSET_STEP_METRES / 2.0 + 1e-9;
        assertTrue(Math.abs(received.offsetX() - sent.offsetX()) <= half);
        assertTrue(Math.abs(received.offsetY() - sent.offsetY()) <= half);
        assertTrue(Math.abs(received.offsetZ() - sent.offsetZ()) <= half);
    }

    @Test
    @DisplayName("an outcome ordinal from a newer server round-trips verbatim for the client to drop")
    void anUnknownOutcomeOrdinalSurvivesTheWire() {
        PointDefenseFirePacket.Shot sent =
                new PointDefenseFirePacket.Shot(1, 2, 3, 1.0, 2.0, 3.0, 200);

        PointDefenseFirePacket.Payload received = overTheWire(new PointDefenseFirePacket.Payload(1L, List.of(sent)));

        assertEquals(200, received.shots().get(0).outcomeOrdinal(),
                "the wire carries the byte as sent; deciding it names no outcome is the client's job");
    }

    @Test
    @DisplayName("a payload may carry no more shots than the cap, and no offset the wire cannot hold")
    void aPayloadIsRefusedPastItsBounds() {
        List<PointDefenseFirePacket.Shot> tooMany = new ArrayList<>();
        for (int i = 0; i <= PointDefenseFirePacket.MAX_SHOTS; i++) {
            tooMany.add(shot(i, InterceptOutcome.HIT));
        }
        assertThrows(IllegalArgumentException.class, () -> new PointDefenseFirePacket.Payload(1L, tooMany));
        assertThrows(IllegalArgumentException.class, () -> new PointDefenseFirePacket.Shot(
                0, 0, 0, PointDefenseFirePacket.MAX_OFFSET_METRES + 1.0, 0.0, 0.0, 0));
        assertThrows(IllegalArgumentException.class, () -> new PointDefenseFirePacket.Shot(
                0, 0, 0, Double.NaN, 0.0, 0.0, 0));
        assertThrows(IllegalArgumentException.class, () -> new PointDefenseFirePacket.Shot(
                0, 0, 0, 0.0, 0.0, 0.0, 256));
        assertThrows(IllegalArgumentException.class, () -> new PointDefenseFirePacket.Shot(
                0, 0, 0, 0.0, 0.0, 0.0, -1));
    }

    @Test
    @DisplayName("a buffer too short to hold the header decodes as an empty volley and is drained")
    void aShortBufferDecodesAsEmpty() {
        FriendlyByteBuf buf = new FriendlyByteBuf(Unpooled.buffer());
        buf.writeInt(42);

        PointDefenseFirePacket.Payload received = PointDefenseFirePacket.read(buf);

        assertEquals(0L, received.shipId());
        assertTrue(received.shots().isEmpty());
        assertEquals(0, buf.readableBytes());
    }

    @Test
    @DisplayName("a declared count past the cap is read only up to the cap, and never throws")
    void aCountPastTheCapIsBounded() {
        FriendlyByteBuf buf = new FriendlyByteBuf(Unpooled.buffer());
        buf.writeLong(5L);
        buf.writeByte(255);
        for (int i = 0; i < 255; i++) {
            buf.writeInt(i);
            buf.writeInt(0);
            buf.writeInt(0);
            buf.writeShort(4);
            buf.writeShort(4);
            buf.writeShort(4);
            buf.writeByte(0);
        }

        PointDefenseFirePacket.Payload received = PointDefenseFirePacket.read(buf);

        assertEquals(PointDefenseFirePacket.MAX_SHOTS, received.shots().size());
        assertEquals(0, buf.readableBytes(), "the rest is drained so it cannot be misread as the next packet");
    }

    @Test
    @DisplayName("a truncated shot is dropped and the ones before it are kept, without throwing")
    void aTruncatedShotIsDropped() {
        FriendlyByteBuf buf = new FriendlyByteBuf(Unpooled.buffer());
        PointDefenseFirePacket.write(buf, volley(3));
        buf.writerIndex(buf.writerIndex() - 5);

        PointDefenseFirePacket.Payload received = PointDefenseFirePacket.read(buf);

        assertEquals(2, received.shots().size());
        assertEquals(0, buf.readableBytes());
    }
}
