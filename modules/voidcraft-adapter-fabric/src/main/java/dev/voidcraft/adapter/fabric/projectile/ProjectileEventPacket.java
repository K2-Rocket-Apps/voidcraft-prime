package dev.voidcraft.adapter.fabric.projectile;

import java.util.Objects;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;

/**
 * The wire form of one committed guided-weapon causal event, server to client.
 *
 * <p>Deliberately an <b>event</b> rather than a state stream: a launch, impact, miss, or intercept
 * is a moment, so it is sent once, to the clients that could see it, and never re-sent or coalesced
 * into a per-tick snapshot the way {@link ProjectileSnapshotPacket} is. That keeps replication cost
 * proportional to visible causal moments rather than to how long a round stays in flight.
 *
 * <p><b>What is deliberately absent.</b> No target, no {@code TargetRef}, no lock quality, no
 * launching component, and no owning ship. The first three are lock/guidance sensor knowledge this
 * issue's non-goals forbid disclosing to an observer who has not earned it; the fourth and fifth are
 * attribution an observer could not read off a flash they merely saw. What rides instead is the same
 * projectile visual id {@link ProjectileSnapshotPacket} uses, so a client may associate the causal
 * moment with the trajectory it was already tracking, and possession of this payload grants nothing
 * a player watching the exchange could not already see.
 *
 * <p>The layout lives here, next to the encoder, mirroring the ADR-0019 arrangement {@code
 * ShieldImpactPacket} uses so a decoding module shares this format with {@link #read} rather than
 * restating it.
 */
public final class ProjectileEventPacket {

    /** The server-to-client channel one causal event rides. */
    public static final ResourceLocation CHANNEL =
            new ResourceLocation("voidcraft", "projectile_event");

    /**
     * Exact encoded size in bytes: projectile visual id (8) + event kind ordinal (1) + three
     * world-space doubles (24).
     *
     * <p>Asserted by a test rather than merely documented, because "compact causal event" is an
     * acceptance criterion and a field added without thought is how that stops being true.
     */
    public static final int ENCODED_BYTES = 33;

    private ProjectileEventPacket() {
    }

    /**
     * Writes one causal event.
     *
     * @param buf the buffer
     * @param payload the event
     */
    public static void write(FriendlyByteBuf buf, Payload payload) {
        Objects.requireNonNull(buf, "buf");
        Objects.requireNonNull(payload, "payload");
        buf.writeLong(payload.projectileVisualId());
        buf.writeByte(payload.eventKindOrdinal());
        buf.writeDouble(payload.worldX());
        buf.writeDouble(payload.worldY());
        buf.writeDouble(payload.worldZ());
    }

    /**
     * Reads one causal event.
     *
     * @param buf the buffer
     * @return the event
     */
    public static Payload read(FriendlyByteBuf buf) {
        Objects.requireNonNull(buf, "buf");
        long visualId = buf.readLong();
        byte eventKindOrdinal = buf.readByte();
        double x = buf.readDouble();
        double y = buf.readDouble();
        double z = buf.readDouble();
        return new Payload(visualId, eventKindOrdinal, x, y, z);
    }

    /**
     * One causal event on the wire.
     *
     * @param projectileVisualId the projectile's {@code ProjectileKey} value, used only to
     *     correlate this event with the same projectile's snapshots
     * @param eventKindOrdinal the committed {@link ProjectileEventKind}'s ordinal
     * @param worldX the event's world-space x
     * @param worldY the event's world-space y
     * @param worldZ the event's world-space z
     */
    public record Payload(
            long projectileVisualId,
            byte eventKindOrdinal,
            double worldX,
            double worldY,
            double worldZ) {
    }
}
