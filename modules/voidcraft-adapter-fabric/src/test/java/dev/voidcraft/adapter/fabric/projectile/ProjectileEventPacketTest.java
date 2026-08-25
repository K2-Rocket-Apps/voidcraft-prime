package dev.voidcraft.adapter.fabric.projectile;

import static org.junit.jupiter.api.Assertions.assertEquals;

import io.netty.buffer.Unpooled;
import net.minecraft.network.FriendlyByteBuf;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * The causal event's wire contract: exactly what it costs, and exactly what it round-trips.
 */
class ProjectileEventPacketTest {

    private static ProjectileEventPacket.Payload payload(ProjectileEventKind kind) {
        return new ProjectileEventPacket.Payload(
                981_733L, (byte) kind.ordinal(), 12_345_678.5, -9_876_543.25, 4_194_304.125);
    }

    @Test
    @DisplayName("one causal event costs exactly the documented number of bytes")
    void encodedSizeIsTheDocumentedBudget() {
        FriendlyByteBuf buf = new FriendlyByteBuf(Unpooled.buffer());
        ProjectileEventPacket.write(buf, payload(ProjectileEventKind.IMPACT));
        assertEquals(ProjectileEventPacket.ENCODED_BYTES, buf.readableBytes());
    }

    @Test
    @DisplayName("every event kind round-trips to an equal payload, consuming exactly what was written")
    void roundTripsToAnEqualPayloadForEveryKind() {
        for (ProjectileEventKind kind : ProjectileEventKind.values()) {
            ProjectileEventPacket.Payload sent = payload(kind);
            FriendlyByteBuf buf = new FriendlyByteBuf(Unpooled.buffer());
            ProjectileEventPacket.write(buf, sent);
            ProjectileEventPacket.Payload received = ProjectileEventPacket.read(buf);
            assertEquals(0, buf.readableBytes(), "the reader must consume exactly what was written");
            assertEquals(sent, received);
        }
    }

    @Test
    @DisplayName("world-space coordinates survive the far-from-origin shipyard placements VS uses")
    void farFromOriginCoordinatesSurviveTheWire() {
        ProjectileEventPacket.Payload sent = new ProjectileEventPacket.Payload(
                1L, (byte) 0, 29_999_999.5, -29_999_999.25, 0.125);
        FriendlyByteBuf buf = new FriendlyByteBuf(Unpooled.buffer());
        ProjectileEventPacket.write(buf, sent);
        ProjectileEventPacket.Payload received = ProjectileEventPacket.read(buf);
        assertEquals(sent, received);
    }
}
