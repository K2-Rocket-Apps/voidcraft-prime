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
     * endpoint as six model-space doubles (48) + the same two points in world space as six more
     * doubles (48).
     *
     * <p>The world points are the fallback ADR-0064 added: a client draws a tracer from the firing
     * ship's own render transform when it has that ship loaded, so the beam stays welded to a moving
     * hull, and from the world points the server resolved when it does not — which is exactly the
     * case of an enemy firing from beyond the range a client is sent ships at, whose shots used to
     * vanish. Both pairs are the same committed geometry; neither is invented on the client.
     *
     * <p>Asserted by a test rather than merely documented, matching {@code ShieldImpactPacket}'s
     * own discipline.
     */
    public static final int ENCODED_BYTES = 106;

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
        buf.writeDouble(payload.worldOriginX());
        buf.writeDouble(payload.worldOriginY());
        buf.writeDouble(payload.worldOriginZ());
        buf.writeDouble(payload.worldEndpointX());
        buf.writeDouble(payload.worldEndpointY());
        buf.writeDouble(payload.worldEndpointZ());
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
                endpointX, endpointY, endpointZ,
                buf.readDouble(), buf.readDouble(), buf.readDouble(),
                buf.readDouble(), buf.readDouble(), buf.readDouble());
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
     * @param worldOriginX the firing point in world space when the shot resolved, x; NaN when absent
     * @param worldOriginY the firing point in world space, y
     * @param worldOriginZ the firing point in world space, z
     * @param worldEndpointX the terminus in world space when the shot resolved, x; NaN when absent
     * @param worldEndpointY the terminus in world space, y
     * @param worldEndpointZ the terminus in world space, z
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
            double endpointZ,
            double worldOriginX,
            double worldOriginY,
            double worldOriginZ,
            double worldEndpointX,
            double worldEndpointY,
            double worldEndpointZ) {

        /**
         * A fire event with no world-space fallback, for a sender that has no frame to resolve one.
         *
         * @param shipId the firing ship
         * @param weaponKindOrdinal the mount's kind
         * @param hit whether the shot struck
         * @param originX model origin x
         * @param originY model origin y
         * @param originZ model origin z
         * @param endpointX model endpoint x
         * @param endpointY model endpoint y
         * @param endpointZ model endpoint z
         */
        public Payload(long shipId, int weaponKindOrdinal, boolean hit, double originX, double originY,
                double originZ, double endpointX, double endpointY, double endpointZ) {
            this(shipId, weaponKindOrdinal, hit, originX, originY, originZ, endpointX, endpointY, endpointZ,
                    Double.NaN, Double.NaN, Double.NaN, Double.NaN, Double.NaN, Double.NaN);
        }

        /** @return whether the world-space fallback was sent and every coordinate of it is usable */
        public boolean hasWorldSpan() {
            return Double.isFinite(worldOriginX) && Double.isFinite(worldOriginY) && Double.isFinite(worldOriginZ)
                    && Double.isFinite(worldEndpointX) && Double.isFinite(worldEndpointY)
                    && Double.isFinite(worldEndpointZ);
        }
    }
}
