package dev.voidcraft.adapter.fabric.projectile;

import java.util.Objects;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;

/**
 * Nullstar wave end: final radius, remainder bucket and a compact ledger summary (ADR-0151).
 *
 * <p>Full per-bucket maps stay on the server; the wire carries budget/pool/inFlight so a client can
 * show the detonation closed balanced without shipping every bucket.
 */
public final class NullstarWaveEndPacket {

    public static final ResourceLocation CHANNEL = new ResourceLocation("voidcraft", "nullstar_wave_end");

    /** key(8) + radius(4) + reason(1) + budget(8) + pool(8) + inFlight(8) = 37. */
    public static final int ENCODED_BYTES = 37;

    private NullstarWaveEndPacket() {
    }

    public static void write(FriendlyByteBuf buf, Payload payload) {
        Objects.requireNonNull(buf, "buf");
        Objects.requireNonNull(payload, "payload");
        buf.writeLong(payload.projectileVisualId());
        buf.writeInt(payload.finalRadius());
        buf.writeByte(payload.reasonOrdinal());
        buf.writeLong(payload.budget());
        buf.writeLong(payload.pool());
        buf.writeLong(payload.inFlight());
    }

    public static Payload read(FriendlyByteBuf buf) {
        Objects.requireNonNull(buf, "buf");
        return new Payload(
                buf.readLong(),
                buf.readInt(),
                buf.readByte(),
                buf.readLong(),
                buf.readLong(),
                buf.readLong());
    }

    /**
     * @param projectileVisualId the round
     * @param finalRadius cells reached
     * @param reasonOrdinal {@code NullstarLedger.Bucket} ordinal the remainder was booked to
     * @param budget ledger budget
     * @param pool ledger pool at end
     * @param inFlight ledger in-flight at end
     */
    public record Payload(
            long projectileVisualId,
            int finalRadius,
            byte reasonOrdinal,
            long budget,
            long pool,
            long inFlight) {
    }
}
