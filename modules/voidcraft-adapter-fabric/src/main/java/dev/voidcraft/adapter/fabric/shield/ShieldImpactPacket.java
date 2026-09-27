package dev.voidcraft.adapter.fabric.shield;

import java.util.Objects;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;

/**
 * The wire form of one committed shield impact, server to client.
 *
 * <p>Deliberately an <b>event</b> rather than a state stream: an impact is a moment, so it is sent
 * once, to the clients that could see it, and never re-sent or coalesced into a per-tick snapshot.
 * That is what keeps replication cost proportional to visible impacts rather than to ship size or
 * region count, matching Issue #22's performance section.
 *
 * <p><b>What is deliberately absent.</b> No attacker frequency, no defender frequency, no exact
 * energy, no bypass permille, and no {@code ShipKey}. The first four are the sensor knowledge
 * Issue #35 owns and this issue's non-goals forbid disclosing; the fifth is Voidcraft's own stable
 * ship identity, which {@code ShipKey}'s own documentation says is not a client-facing
 * identifier. What rides instead is the Valkyrien Skies ship id the receiving client already holds
 * for every ship it is rendering, so possession of this payload grants nothing a player could not
 * see by looking.
 *
 * <p>The layout lives here, next to the encoder, and {@code voidcraft-adapter-fabric-client}
 * decodes with {@link #read} rather than restating it — the ADR-0019 arrangement that lets the two
 * transport modules share common content without either duplicating a format.
 */
public final class ShieldImpactPacket {

    /** The server-to-client channel one impact event rides. */
    public static final ResourceLocation CHANNEL =
            new ResourceLocation("voidcraft", "shield_impact");

    /**
     * Exact encoded size in bytes: ship id (8) + region (1) + severity (1) + collapsed (1) +
     * transition (1) + bubble colour (1) + three model-space doubles (24) + ripple cap and two face
     * half-extents as floats (12).
     *
     * <p>Asserted by a test rather than merely documented, because "compact impact parameters" is
     * an acceptance criterion and a field added without thought is how that stops being true. The
     * colour byte is ADR-0060 D13's: what the struck ship's crew chose for its bubble, which every
     * viewer must draw alike.
     */
    public static final int ENCODED_BYTES = 49;

    private ShieldImpactPacket() {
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
        buf.writeByte(payload.severityOrdinal());
        buf.writeBoolean(payload.collapsed());
        buf.writeByte(payload.transitionOrdinal());
        buf.writeByte(payload.colourWireId());
        buf.writeDouble(payload.localX());
        buf.writeDouble(payload.localY());
        buf.writeDouble(payload.localZ());
        buf.writeFloat((float) payload.rippleRadiusCapMetres());
        buf.writeFloat((float) payload.halfExtentU());
        buf.writeFloat((float) payload.halfExtentV());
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
        int severity = buf.readByte();
        boolean collapsed = buf.readBoolean();
        int transition = buf.readByte();
        int colour = buf.readUnsignedByte();
        double x = buf.readDouble();
        double y = buf.readDouble();
        double z = buf.readDouble();
        float cap = buf.readFloat();
        float halfU = buf.readFloat();
        float halfV = buf.readFloat();
        return new Payload(
                shipId, region, severity, collapsed, transition, colour, x, y, z, cap, halfU, halfV);
    }

    /**
     * One impact — or, since Issue #151, one region-level transition — on the wire.
     *
     * <p>The face half-extents ride because the receiving client has no copy of the defender's
     * field geometry and must not guess one: they are what let it rebuild the exact
     * {@code ShieldSurfaceAnchor} the server computed, rather than an anchor that happens to look
     * similar on a ship of the size the client assumed.
     *
     * <p>{@code severityOrdinal} and {@code collapsed} carry their documented meaning only when
     * {@code transitionOrdinal} decodes to {@code IMPACT}; a receiver must not read them for a
     * {@code RECOVERY} or {@code OVERLOAD_*} transition, which name a region-level state change
     * that is not itself an impact. {@code colourWireId} is meaningful for every transition: it is
     * the ship's bubble colour when the event was published, a {@code ShieldColour} wire id.
     *
     * @param shipId the Valkyrien Skies id of the struck ship
     * @param regionOrdinal the struck {@code ShieldRegion}'s ordinal
     * @param severityOrdinal the committed {@code ShieldImpactSeverity}'s ordinal
     * @param collapsed whether this impact collapsed the region
     * @param transitionOrdinal the committed {@code ShieldPresentationTransition}'s ordinal
     * @param colourWireId the struck ship's bubble colour, a {@code ShieldColour} wire id, 0..255
     * @param localX the anchor's model-space x
     * @param localY the anchor's model-space y
     * @param localZ the anchor's model-space z
     * @param rippleRadiusCapMetres the largest radius presentation may draw at that point
     * @param halfExtentU half the struck face's size along its first tangent
     * @param halfExtentV half the struck face's size along its second tangent
     */
    public record Payload(
            long shipId,
            int regionOrdinal,
            int severityOrdinal,
            boolean collapsed,
            int transitionOrdinal,
            int colourWireId,
            double localX,
            double localY,
            double localZ,
            double rippleRadiusCapMetres,
            double halfExtentU,
            double halfExtentV) {

        public Payload {
            if (colourWireId < 0 || colourWireId > 0xFF) {
                throw new IllegalArgumentException("a colour id is one unsigned byte, got " + colourWireId);
            }
        }
    }
}
