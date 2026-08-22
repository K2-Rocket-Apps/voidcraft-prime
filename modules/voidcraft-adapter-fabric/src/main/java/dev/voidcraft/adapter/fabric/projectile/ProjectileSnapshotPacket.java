package dev.voidcraft.adapter.fabric.projectile;

import java.util.Objects;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;

/**
 * The wire form of one periodic in-flight trajectory update, server to client.
 *
 * <p>Deliberately a repeating <b>state stream</b> rather than a one-off event: presentation must
 * keep a projectile's rendered position and trail tracking the authoritative simulation for as long
 * as it remains in flight, and a single launch event cannot carry that indefinitely without
 * client-side dead reckoning drifting from what the server actually simulated.
 *
 * <p><b>What is deliberately absent.</b> No target, no {@code TargetRef}, no lock quality, no
 * launching component, and no owning ship. The first three are lock/guidance sensor knowledge this
 * issue's non-goals forbid disclosing to an observer who has not earned it; the fourth and fifth are
 * attribution an observer could not read off the projectile's own visible trajectory. What rides
 * instead is a projectile-scoped visual id: {@code ProjectileKey} is, unlike {@code ShipKey}, not
 * documented as a forbidden client-facing identifier, so its raw value may ride here to let a
 * client correlate one projectile's snapshots and its eventual causal event without minting a
 * second, redundant per-observer id for a value nothing forbids exposing.
 *
 * <p>The layout lives here, next to the encoder, mirroring the ADR-0019 arrangement {@code
 * ShieldImpactPacket} uses so a decoding module shares this format with {@link #read} rather than
 * restating it.
 */
public final class ProjectileSnapshotPacket {

    /** The server-to-client channel one snapshot rides. */
    public static final ResourceLocation CHANNEL =
            new ResourceLocation("voidcraft", "projectile_snapshot");

    /**
     * Exact encoded size in bytes: projectile visual id (8) + munition kind ordinal (1) + three
     * world-space doubles (24) + three velocity floats (12).
     *
     * <p>Asserted by a test rather than merely documented, because a snapshot sent every tick for
     * every in-flight round makes its per-message cost an acceptance criterion rather than a detail.
     */
    public static final int ENCODED_BYTES = 45;

    private ProjectileSnapshotPacket() {
    }

    /**
     * Writes one snapshot.
     *
     * @param buf the buffer
     * @param payload the snapshot
     */
    public static void write(FriendlyByteBuf buf, Payload payload) {
        Objects.requireNonNull(buf, "buf");
        Objects.requireNonNull(payload, "payload");
        buf.writeLong(payload.projectileVisualId());
        buf.writeByte(payload.munitionKindOrdinal());
        buf.writeDouble(payload.worldX());
        buf.writeDouble(payload.worldY());
        buf.writeDouble(payload.worldZ());
        buf.writeFloat(payload.velocityX());
        buf.writeFloat(payload.velocityY());
        buf.writeFloat(payload.velocityZ());
    }

    /**
     * Reads one snapshot.
     *
     * @param buf the buffer
     * @return the snapshot
     */
    public static Payload read(FriendlyByteBuf buf) {
        Objects.requireNonNull(buf, "buf");
        long visualId = buf.readLong();
        byte munitionKindOrdinal = buf.readByte();
        double x = buf.readDouble();
        double y = buf.readDouble();
        double z = buf.readDouble();
        float vx = buf.readFloat();
        float vy = buf.readFloat();
        float vz = buf.readFloat();
        return new Payload(visualId, munitionKindOrdinal, x, y, z, vx, vy, vz);
    }

    /**
     * One in-flight trajectory update on the wire.
     *
     * @param projectileVisualId the projectile's {@code ProjectileKey} value, used only to
     *     correlate this snapshot with the same projectile's other snapshots and eventual causal
     *     event
     * @param munitionKindOrdinal the projectile's {@code MunitionKind}'s ordinal
     * @param worldX the projectile's current world-space x
     * @param worldY the projectile's current world-space y
     * @param worldZ the projectile's current world-space z
     * @param velocityX the projectile's current world-space velocity x, in metres per tick
     * @param velocityY the projectile's current world-space velocity y, in metres per tick
     * @param velocityZ the projectile's current world-space velocity z, in metres per tick
     */
    public record Payload(
            long projectileVisualId,
            byte munitionKindOrdinal,
            double worldX,
            double worldY,
            double worldZ,
            float velocityX,
            float velocityY,
            float velocityZ) {
    }
}
