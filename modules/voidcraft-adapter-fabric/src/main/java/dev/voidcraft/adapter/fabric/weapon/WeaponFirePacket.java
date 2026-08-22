package dev.voidcraft.adapter.fabric.weapon;

import java.util.Objects;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;

/**
 * The wire form of one resolved Issue #25 fire attempt, server to client.
 *
 * <p>Deliberately an <b>event</b> rather than a state stream, mirroring
 * {@code ShieldImpactPacket} exactly: a shot is a moment, so it is sent once, to the clients that
 * could see it, and never coalesced into a per-tick snapshot.
 *
 * <p><b>What is deliberately absent.</b> No frequency, no energy, and no {@code ShipKey} — the same
 * disclosure boundary {@code ShieldImpactPacket} already draws. What rides instead is the
 * Valkyrien Skies ship id the receiving client already holds for every ship it is rendering, plus
 * the shot's own ship-local geometry, which is exactly what a player watching the exchange could
 * already see.
 */
public final class WeaponFirePacket {

    /** The server-to-client channel one fire event rides. */
    public static final ResourceLocation CHANNEL =
            new ResourceLocation("voidcraft", "weapon_fire");

    /**
     * Exact encoded size in bytes: ship id (8) + weapon kind (1) + hit flag (1) + origin and
     * endpoint as six model-space doubles (48).
     *
     * <p>Asserted by a test rather than merely documented, matching {@code ShieldImpactPacket}'s
     * own discipline.
     */
    public static final int ENCODED_BYTES = 58;

    private WeaponFirePacket() {
    }

    /**
     * Writes one fire event.
     *
     * @param buf the buffer
     * @param payload the fire event
     */
    public static void write(FriendlyByteBuf buf, Payload payload) {
        Objects.requireNonNull(buf, "buf");
        Objects.requireNonNull(payload, "payload");
        buf.writeLong(payload.shipId());
        buf.writeByte(payload.weaponKindOrdinal());
        buf.writeBoolean(payload.hit());
        buf.writeDouble(payload.originX());
        buf.writeDouble(payload.originY());
        buf.writeDouble(payload.originZ());
        buf.writeDouble(payload.endpointX());
        buf.writeDouble(payload.endpointY());
        buf.writeDouble(payload.endpointZ());
    }

    /**
     * Reads one fire event.
     *
     * @param buf the buffer
     * @return the fire event
     */
    public static Payload read(FriendlyByteBuf buf) {
        Objects.requireNonNull(buf, "buf");
        long shipId = buf.readLong();
        int weaponKindOrdinal = buf.readByte();
        boolean hit = buf.readBoolean();
        double originX = buf.readDouble();
        double originY = buf.readDouble();
        double originZ = buf.readDouble();
        double endpointX = buf.readDouble();
        double endpointY = buf.readDouble();
        double endpointZ = buf.readDouble();
        return new Payload(
                shipId, weaponKindOrdinal, hit, originX, originY, originZ,
                endpointX, endpointY, endpointZ);
    }

    /**
     * One fire event on the wire.
     *
     * @param shipId the Valkyrien Skies id of the firing ship
     * @param weaponKindOrdinal the mount's {@code WeaponKind} ordinal
     * @param hit whether the shot found a solid cell
     * @param originX the mount's model-space firing point, x
     * @param originY the mount's model-space firing point, y
     * @param originZ the mount's model-space firing point, z
     * @param endpointX the ray's model-space terminus, x
     * @param endpointY the ray's model-space terminus, y
     * @param endpointZ the ray's model-space terminus, z
     */
    public record Payload(
            long shipId,
            int weaponKindOrdinal,
            boolean hit,
            double originX,
            double originY,
            double originZ,
            double endpointX,
            double endpointY,
            double endpointZ) {
    }
}
