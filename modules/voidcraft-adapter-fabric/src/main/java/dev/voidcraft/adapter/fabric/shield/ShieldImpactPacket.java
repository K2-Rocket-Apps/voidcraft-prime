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
 * <p><b>What is deliberately absent.</b> No attacker frequency, no defender frequency, no bypass
 * permille, and no {@code ShipKey}. The first three are the sensor knowledge Issue #35 owns and this
 * issue's non-goals forbid disclosing; the last is Voidcraft's own stable ship identity, which
 * {@code ShipKey}'s own documentation says is not a client-facing identifier. What rides instead is the
 * Valkyrien Skies ship id the receiving client already holds for every ship it is rendering.
 *
 * <p><b>What struck, and how hard</b> (ADR-0063's 2026-12-28 amendment, at the owner's request that a hit
 * look like what made it). The packet names the weapon or contact behind the hit, a
 * {@code ShieldHitSource} wire id, and the energy the face absorbed. That energy was deliberately absent
 * before: with it a viewer learns how much charge a hit took, and for a collapsing hit how much the face
 * had left, which a severity band only bounded. The amendment accepts that disclosure; the attacker's and
 * defender's frequencies and the bypass, which would let a client probe the field, are still never sent.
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
     * half-extents as floats (12) + hit source (1) + absorbed energy as a float (4).
     *
     * <p>Asserted by a test rather than merely documented, because "compact impact parameters" is
     * an acceptance criterion and a field added without thought is how that stops being true. The
     * colour byte is ADR-0063 D13's: what the struck ship's crew chose for its bubble, which every
     * viewer must draw alike. The source byte and the absorbed energy are ADR-0063's 2026-12-28
     * amendment's; both ends ship in one jar, and a payload of any other length is dropped.
     */
    public static final int ENCODED_BYTES = 54;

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
        buf.writeByte(payload.sourceWireId());
        buf.writeFloat((float) payload.absorbedEnergy());
    }

    /**
     * Reads one impact.
     *
     * @param buf the buffer, holding exactly one payload
     * @return the impact
     * @throws IllegalArgumentException if what is readable is not {@link #ENCODED_BYTES} long: a sender of another
     *     layout, refused before anything is read
     */
    public static Payload read(FriendlyByteBuf buf) {
        Objects.requireNonNull(buf, "buf");
        if (buf.readableBytes() != ENCODED_BYTES) {
            throw new IllegalArgumentException(
                    "shield impact payload of " + buf.readableBytes() + " bytes, not " + ENCODED_BYTES);
        }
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
        int source = buf.readUnsignedByte();
        float absorbed = buf.readFloat();
        return new Payload(
                shipId, region, severity, collapsed, transition, colour, x, y, z, cap, halfU, halfV, source,
                Float.isFinite(absorbed) && absorbed > 0f ? absorbed : 0.0);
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
     * that is not itself an impact; the same holds for {@code sourceWireId} and {@code absorbedEnergy},
     * which such a transition sends as 0. {@code colourWireId} is meaningful for every transition: it is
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
     * @param sourceWireId what struck, a {@code ShieldHitSource} wire id, 0..255; a reader decodes an id it
     *     does not know as {@code OTHER}
     * @param absorbedEnergy the energy the face absorbed, EU, non-negative; carried as a float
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
            double halfExtentV,
            int sourceWireId,
            double absorbedEnergy) {

        public Payload {
            if (colourWireId < 0 || colourWireId > 0xFF) {
                throw new IllegalArgumentException("a colour id is one unsigned byte, got " + colourWireId);
            }
            if (sourceWireId < 0 || sourceWireId > 0xFF) {
                throw new IllegalArgumentException("a source id is one unsigned byte, got " + sourceWireId);
            }
            if (!Double.isFinite(absorbedEnergy) || absorbedEnergy < 0.0) {
                throw new IllegalArgumentException("absorbed energy must be finite and non-negative, got "
                        + absorbedEnergy);
            }
        }

        /** A payload that names no source and no energy: a transition, or code from before them. */
        public Payload(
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
            this(shipId, regionOrdinal, severityOrdinal, collapsed, transitionOrdinal, colourWireId, localX, localY,
                    localZ, rippleRadiusCapMetres, halfExtentU, halfExtentV, 0, 0.0);
        }
    }
}
