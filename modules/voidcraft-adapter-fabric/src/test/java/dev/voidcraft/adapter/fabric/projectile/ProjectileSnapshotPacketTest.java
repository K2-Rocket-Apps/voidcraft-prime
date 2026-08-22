package dev.voidcraft.adapter.fabric.projectile;

import static org.junit.jupiter.api.Assertions.assertEquals;

import io.netty.buffer.Unpooled;
import net.minecraft.network.FriendlyByteBuf;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * The trajectory snapshot's wire contract: exactly what it costs, and exactly what it round-trips.
 */
class ProjectileSnapshotPacketTest {

    private static ProjectileSnapshotPacket.Payload payload() {
        return new ProjectileSnapshotPacket.Payload(
                42_017L,
                (byte) 1,
                12_345_678.5, -9_876_543.25, 4_194_304.125,
                12.5f, -3.25f, 0.0f);
    }

    @Test
    @DisplayName("one snapshot costs exactly the documented number of bytes")
    void encodedSizeIsTheDocumentedBudget() {
        FriendlyByteBuf buf = new FriendlyByteBuf(Unpooled.buffer());
        ProjectileSnapshotPacket.write(buf, payload());
        assertEquals(ProjectileSnapshotPacket.ENCODED_BYTES, buf.readableBytes());
    }

    @Test
    @DisplayName("a snapshot round-trips to an equal payload, consuming exactly what was written")
    void roundTripsToAnEqualPayload() {
        ProjectileSnapshotPacket.Payload sent = payload();
        FriendlyByteBuf buf = new FriendlyByteBuf(Unpooled.buffer());
        ProjectileSnapshotPacket.write(buf, sent);
        ProjectileSnapshotPacket.Payload received = ProjectileSnapshotPacket.read(buf);
        assertEquals(0, buf.readableBytes(), "the reader must consume exactly what was written");
        assertEquals(sent, received);
    }

    @Test
    @DisplayName("world-space coordinates survive the far-from-origin shipyard placements VS uses")
    void farFromOriginCoordinatesSurviveTheWire() {
        ProjectileSnapshotPacket.Payload sent = new ProjectileSnapshotPacket.Payload(
                1L, (byte) 0, 29_999_999.5, -29_999_999.25, 0.125, 0.0f, 1.0f, -1.0f);
        FriendlyByteBuf buf = new FriendlyByteBuf(Unpooled.buffer());
        ProjectileSnapshotPacket.write(buf, sent);
        ProjectileSnapshotPacket.Payload received = ProjectileSnapshotPacket.read(buf);
        assertEquals(sent, received);
    }
}
