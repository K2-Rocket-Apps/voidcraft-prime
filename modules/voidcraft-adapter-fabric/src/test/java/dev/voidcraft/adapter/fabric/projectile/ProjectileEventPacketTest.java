package dev.voidcraft.adapter.fabric.projectile;

import static org.junit.jupiter.api.Assertions.assertEquals;

import dev.voidcraft.model.projectile.MunitionKind;
import io.netty.buffer.Unpooled;
import java.util.Arrays;
import net.minecraft.network.FriendlyByteBuf;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * The causal event's wire contract: exactly what it costs, and exactly what it round-trips.
 */
class ProjectileEventPacketTest {

    private static ProjectileEventPacket.Payload payload(ProjectileEventKind kind) {
        return payload(kind, ProjectileEventPacket.UNKNOWN_MUNITION_KIND);
    }

    private static ProjectileEventPacket.Payload payload(ProjectileEventKind kind, byte munitionKind) {
        return new ProjectileEventPacket.Payload(
                981_733L, (byte) kind.ordinal(), munitionKind,
                12_345_678.5, -9_876_543.25, 4_194_304.125);
    }

    private static ProjectileEventPacket.Payload overTheWire(ProjectileEventPacket.Payload sent) {
        FriendlyByteBuf buf = new FriendlyByteBuf(Unpooled.buffer());
        ProjectileEventPacket.write(buf, sent);
        ProjectileEventPacket.Payload received = ProjectileEventPacket.read(buf);
        assertEquals(0, buf.readableBytes(), "the reader must consume exactly what was written");
        return received;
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
                1L, (byte) 0, ProjectileEventPacket.UNKNOWN_MUNITION_KIND,
                29_999_999.5, -29_999_999.25, 0.125);
        FriendlyByteBuf buf = new FriendlyByteBuf(Unpooled.buffer());
        ProjectileEventPacket.write(buf, sent);
        ProjectileEventPacket.Payload received = ProjectileEventPacket.read(buf);
        assertEquals(sent, received);
    }

    @Test
    @DisplayName("every munition family round-trips on a launch, which is what makes identity drawable")
    void everyMunitionKindRoundTripsOnALaunch() {
        for (MunitionKind munition : MunitionKind.values()) {
            ProjectileEventPacket.Payload sent =
                    payload(ProjectileEventKind.LAUNCH, (byte) munition.ordinal());

            ProjectileEventPacket.Payload received = overTheWire(sent);

            assertEquals(sent, received);
            assertEquals(munition.ordinal(), received.munitionKindOrdinal(),
                    munition + " must survive the wire as its own ordinal");
        }
    }

    @Test
    @DisplayName("a munition ordinal from a newer server round-trips verbatim for the decoder to drop")
    void unknownMunitionOrdinalSurvivesTheWireUnchanged() {
        ProjectileEventPacket.Payload received = overTheWire(payload(ProjectileEventKind.LAUNCH, (byte) 120));

        assertEquals((byte) 120, received.munitionKindOrdinal(),
                "the wire carries the byte as sent; deciding it names no family is the decoder's job");
    }

    @Test
    @DisplayName("the sentinel for a moment that names no family survives the wire as itself")
    void theUnknownMunitionSentinelSurvivesTheWire() {
        for (ProjectileEventKind kind : ProjectileEventKind.values()) {
            ProjectileEventPacket.Payload received = overTheWire(payload(kind));

            assertEquals(ProjectileEventPacket.UNKNOWN_MUNITION_KIND, received.munitionKindOrdinal(),
                    kind + " carries no munition family");
        }
    }

    @Test
    @DisplayName("munition identity costs exactly one byte, and only on the causal channel")
    void munitionIdentityCostsOneByte() {
        FriendlyByteBuf event = new FriendlyByteBuf(Unpooled.buffer());
        ProjectileEventPacket.write(event, payload(ProjectileEventKind.LAUNCH, (byte) 0));
        FriendlyByteBuf snapshot = new FriendlyByteBuf(Unpooled.buffer());
        ProjectileSnapshotPacket.write(snapshot, new ProjectileSnapshotPacket.Payload(
                981_733L, 1.0, 2.0, 3.0, 0.5f, 0.25f, 0.125f));

        assertEquals(34, event.readableBytes(), "33 bytes before Issue #153, one byte of identity since");
        assertEquals(ProjectileSnapshotPacket.ENCODED_BYTES, snapshot.readableBytes(),
                "the high-frequency channel must not have grown: identity rides the one-shot moment");
    }

    @Test
    @DisplayName("every munition family fits the one byte the wire gives it")
    void everyMunitionFamilyFitsInAByte() {
        assertEquals(MunitionKind.values().length,
                (int) Arrays.stream(MunitionKind.values())
                        .filter(kind -> (byte) kind.ordinal() == kind.ordinal())
                        .count(),
                "a family whose ordinal does not survive the narrowing cast would be mis-sent");
    }
}
