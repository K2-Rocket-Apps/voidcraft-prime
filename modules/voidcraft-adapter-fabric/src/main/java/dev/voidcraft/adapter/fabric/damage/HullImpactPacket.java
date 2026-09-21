package dev.voidcraft.adapter.fabric.damage;

import java.util.Objects;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;

/**
 * The wire form of one committed hull impact, server to client.
 *
 * <p>Deliberately an <b>event</b> rather than a state stream, the same shape
 * {@code ShieldImpactPacket} uses for shield ripples and for the same reason: a hull impact is a
 * moment, so it is sent once, to the clients that could see it.
 *
 * <p><b>What is deliberately coarse.</b> {@code intensity} is a single byte (0..255), not the
 * plan's exact mutation-unit count or residual energy — precise enough to scale a spark burst,
 * imprecise enough that watching it teaches an observer nothing they could not already infer from
 * watching the blocks themselves disappear. No attacker identity, no {@code ShipKey}, and no exact
 * damage numbers ride here, matching {@code ShieldImpactPacket}'s own "what is deliberately absent"
 * discipline.
 *
 * <p><b>What is deliberately per-recipient.</b> {@code system} names the struck subsystem, which is
 * privileged tactical detail rather than something visible from outside the hull. {@link
 * dev.voidcraft.adapter.fabric.damage.HullImpactBroadcast} sends a payload with an empty system to
 * every player merely within interest range, and a payload naming the system only to a player whose
 * seat holds {@code CommandDomain.DAMAGE_CONTROL} on the struck ship — the entitlement rule Issue
 * #158's "observer gating holds" acceptance criterion requires. Region and position ride broadly
 * because they are exactly what a player who can see the ship could already infer from where the
 * spark it triggers appears.
 */
public final class HullImpactPacket {

    /** The server-to-client channel one hull impact event rides. */
    public static final ResourceLocation CHANNEL =
            new ResourceLocation("voidcraft", "hull_impact");

    /**
     * Encoded size in bytes when {@code hasSystem} is false: ship id (8) + region (1) + intensity
     * (1) + three model-space doubles (24) + the {@code hasSystem} flag (1).
     */
    public static final int MIN_ENCODED_BYTES = 35;

    private HullImpactPacket() {
    }

    /**
     * Writes one impact.
     *
     * @param buf the buffer
     * @param payload the impact
     */
    public static void write(FriendlyByteBuf buf, Payload payload) {
        Objects.requireNonNull(buf, "buf");
        Objects.requireNonNull(payload, "payload");
        buf.writeLong(payload.shipId());
        buf.writeByte(payload.regionOrdinal());
        buf.writeByte(payload.intensity() & 0xFF);
        buf.writeDouble(payload.localX());
        buf.writeDouble(payload.localY());
        buf.writeDouble(payload.localZ());
        buf.writeBoolean(payload.hasSystem());
        if (payload.hasSystem()) {
            buf.writeUtf(payload.systemNamespace());
            buf.writeUtf(payload.systemPath());
        }
    }

    /**
     * Reads one impact.
     *
     * @param buf the buffer
     * @return the impact
     */
    public static Payload read(FriendlyByteBuf buf) {
        Objects.requireNonNull(buf, "buf");
        long shipId = buf.readLong();
        int region = buf.readByte();
        int intensity = buf.readByte() & 0xFF;
        double x = buf.readDouble();
        double y = buf.readDouble();
        double z = buf.readDouble();
        boolean hasSystem = buf.readBoolean();
        String namespace = hasSystem ? buf.readUtf() : "";
        String path = hasSystem ? buf.readUtf() : "";
        return new Payload(shipId, region, intensity, x, y, z, hasSystem, namespace, path);
    }

    /**
     * One impact on the wire.
     *
     * @param shipId the Valkyrien Skies id of the struck ship
     * @param regionOrdinal the struck {@code ShieldRegion}'s ordinal
     * @param intensity coarse 0..255 scale of committed magnitude, never the exact mutation count
     * @param localX the struck cell's model-space x
     * @param localY the struck cell's model-space y
     * @param localZ the struck cell's model-space z
     * @param hasSystem whether this recipient is entitled to the struck system's type
     * @param systemNamespace the struck system's type namespace, empty when {@code !hasSystem}
     * @param systemPath the struck system's type path, empty when {@code !hasSystem}
     */
    public record Payload(
            long shipId,
            int regionOrdinal,
            int intensity,
            double localX,
            double localY,
            double localZ,
            boolean hasSystem,
            String systemNamespace,
            String systemPath) {

        public Payload {
            Objects.requireNonNull(systemNamespace, "systemNamespace");
            Objects.requireNonNull(systemPath, "systemPath");
            if (intensity < 0 || intensity > 255) {
                throw new IllegalArgumentException("intensity must be 0..255, got " + intensity);
            }
            if (!hasSystem && (!systemNamespace.isEmpty() || !systemPath.isEmpty())) {
                throw new IllegalArgumentException(
                        "a payload without a system cannot carry a system namespace or path");
            }
        }
    }
}
