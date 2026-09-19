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
 * moment with the trajectory it was already tracking, and — since Issue #153 — which family of
 * munition left the tube, which is exactly what an observer watching a torpedo cross their bow can
 * already see. Possession of this payload still grants nothing a player watching the exchange could
 * not.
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
     * Exact encoded size in bytes: projectile visual id (8) + event kind ordinal (1) + munition
     * kind ordinal (1) + three world-space doubles (24).
     *
     * <p>Asserted by a test rather than merely documented, because "compact causal event" is an
     * acceptance criterion and a field added without thought is how that stops being true. Issue
     * #153 added the munition ordinal and this budget grew by exactly the one byte it costs — on
     * the causal channel, which fires once per moment, not on the high-frequency snapshot channel,
     * whose payload is unchanged.
     */
    public static final int ENCODED_BYTES = 34;

    /**
     * The munition-kind ordinal every event that is not a launch carries.
     *
     * <p>A munition's family never changes over one flight, so it rides the one-shot launch and
     * nothing else: an impact, a miss, and an intercept each name a round a client has already been
     * told the family of, and re-sending it would be a byte per moment for nothing. It is also what
     * a client stores for a round whose launch it never heard — see {@code
     * MunitionVisualStyle.DEFAULT_KIND}.
     */
    public static final byte UNKNOWN_MUNITION_KIND = -1;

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
        buf.writeByte(payload.munitionKindOrdinal());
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
        byte munitionKindOrdinal = buf.readByte();
        double x = buf.readDouble();
        double y = buf.readDouble();
        double z = buf.readDouble();
        return new Payload(visualId, eventKindOrdinal, munitionKindOrdinal, x, y, z);
    }

    /**
     * One causal event on the wire.
     *
     * @param projectileVisualId the projectile's {@code ProjectileKey} value, used only to
     *     correlate this event with the same projectile's snapshots
     * @param eventKindOrdinal the committed {@link ProjectileEventKind}'s ordinal
     * @param munitionKindOrdinal the launched round's {@code MunitionKind} ordinal on a {@link
     *     ProjectileEventKind#LAUNCH}, and {@link #UNKNOWN_MUNITION_KIND} on every other kind; an
     *     ordinal a client does not recognise names no family it can draw and is dropped, never
     *     thrown
     * @param worldX the event's world-space x
     * @param worldY the event's world-space y
     * @param worldZ the event's world-space z
     */
    public record Payload(
            long projectileVisualId,
            byte eventKindOrdinal,
            byte munitionKindOrdinal,
            double worldX,
            double worldY,
            double worldZ) {
    }
}
