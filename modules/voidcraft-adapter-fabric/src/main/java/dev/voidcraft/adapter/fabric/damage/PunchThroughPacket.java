package dev.voidcraft.adapter.fabric.damage;

import java.util.Objects;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;

/**
 * The wire form of one torpedo or missile that broke a shield face and struck the hull behind it with what it had
 * left (ADR-0108 Amendment 2), server to client.
 *
 * <p>An <b>event</b>, like {@code HullImpactPacket} and {@code ShieldImpactPacket}: sent once, the tick the carried
 * hit committed, to the clients that could see it. It tells a client what the server already decided (that the round
 * was carried, where, and how much of it was left) so the client can draw the jet through the hole and the burst on
 * the plating; it decides nothing. Both points are in the struck ship's own space, as the hull impact's is, so a
 * client places them through that ship's transform.
 *
 * <p><b>What is deliberately absent.</b> No attacker, no ship key, no block or system struck, no exact energy. The
 * share is what fraction of the round's energy was left at the hull, which a viewer could judge from the size of the
 * burst; the hull impact that follows says what it did.
 */
public final class PunchThroughPacket {

    /** The server-to-client channel one punch-through rides. */
    public static final ResourceLocation CHANNEL = new ResourceLocation("voidcraft", "punch_through");

    /**
     * Encoded size in bytes: ship id (8) + strike point as three doubles (24) + hull point as three doubles (24) +
     * share as a float (4) + source wire id (1) + hit id (8).
     */
    public static final int ENCODED_BYTES = 69;

    private PunchThroughPacket() {
    }

    /**
     * Writes one punch-through.
     *
     * @param buf the buffer
     * @param payload the punch-through
     */
    public static void write(FriendlyByteBuf buf, Payload payload) {
        Objects.requireNonNull(buf, "buf");
        Objects.requireNonNull(payload, "payload");
        buf.writeLong(payload.shipId());
        buf.writeDouble(payload.strikeX());
        buf.writeDouble(payload.strikeY());
        buf.writeDouble(payload.strikeZ());
        buf.writeDouble(payload.hullX());
        buf.writeDouble(payload.hullY());
        buf.writeDouble(payload.hullZ());
        buf.writeFloat(payload.share());
        buf.writeByte(payload.sourceWireId());
        buf.writeLong(payload.hitId());
    }

    /**
     * Reads one punch-through.
     *
     * @param buf the buffer, holding exactly one payload
     * @return the punch-through
     * @throws IllegalArgumentException if what is readable is not {@link #ENCODED_BYTES} long: a sender of another
     *     layout, refused before anything is read
     */
    public static Payload read(FriendlyByteBuf buf) {
        Objects.requireNonNull(buf, "buf");
        if (buf.readableBytes() != ENCODED_BYTES) {
            throw new IllegalArgumentException(
                    "punch-through payload of " + buf.readableBytes() + " bytes, not " + ENCODED_BYTES);
        }
        long shipId = buf.readLong();
        double strikeX = buf.readDouble();
        double strikeY = buf.readDouble();
        double strikeZ = buf.readDouble();
        double hullX = buf.readDouble();
        double hullY = buf.readDouble();
        double hullZ = buf.readDouble();
        float share = buf.readFloat();
        int source = buf.readUnsignedByte();
        long hitId = buf.readLong();
        return new Payload(shipId, strikeX, strikeY, strikeZ, hullX, hullY, hullZ, share, source, hitId);
    }

    /**
     * One punch-through on the wire. The numbers are carried as sent; a reader checks that they are finite, that the
     * share is within 0 to 1 and that it knows the source before it draws anything.
     *
     * @param shipId the Valkyrien Skies id of the struck ship
     * @param strikeX where the round met her shield, her own space
     * @param strikeY the strike's y
     * @param strikeZ the strike's z
     * @param hullX the centre of the hull cell what it had left struck, her own space
     * @param hullY the hull point's y
     * @param hullZ the hull point's z
     * @param share the fraction of the round's energy left at the hull, after the shield, her polarization and any
     *     breach field
     * @param sourceWireId what the round was, a {@code ShieldHitSource} wire id (torpedo or missile)
     * @param hitId a number that sets this hit apart from the next
     */
    public record Payload(
            long shipId,
            double strikeX,
            double strikeY,
            double strikeZ,
            double hullX,
            double hullY,
            double hullZ,
            float share,
            int sourceWireId,
            long hitId) {

        public Payload {
            if (sourceWireId < 0 || sourceWireId > 0xFF) {
                throw new IllegalArgumentException("a source id is one unsigned byte, got " + sourceWireId);
            }
        }
    }
}
