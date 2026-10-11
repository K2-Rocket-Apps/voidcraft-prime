package dev.voidcraft.adapter.fabric.propulsion;

import dev.voidcraft.model.propulsion.ActuatorClass;
import dev.voidcraft.model.propulsion.ActuatorPlumeSample;
import dev.voidcraft.model.propulsion.ThrusterPlumeStyle;
import dev.voidcraft.model.propulsion.ThrusterPlumeOrigin;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.ModelVector;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;

/**
 * The wire form of one ship's currently visible exhaust, server to client.
 *
 * <p>Unlike {@code ShieldImpactPacket} and {@code WeaponFirePacket}, which carry <b>events</b>, this
 * carries a small <b>state set</b>: a burn is a condition that holds for seconds, not a moment. It
 * is nonetheless not a per-tick stream — {@code ThrusterPlumeCoordinator} decides when a set is
 * worth sending at all — and an empty set is a legitimate payload, meaning "this ship has stopped
 * burning", which is what gives the client its clean cutoff.
 *
 * <p><b>What is deliberately absent.</b> No {@code ShipKey}, no component key, no newtons, no
 * health or power fraction, and no {@code ActuatorExclusionReason}. What rides is the Valkyrien
 * Skies ship id the receiving client already holds for every ship it renders, an explicit bounded
 * raw model anchor, plus, per firing actuator, an anchor-relative position, a thrust direction,
 * a family, a normalised magnitude and one
 * impaired bit. An actuator that is not firing is not in the payload at all, so the layout of a
 * hull's idle or dead thrusters is not disclosed by this channel — see
 * {@code ThrusterPlumeProjector}, which is where that rule is applied and tested.
 *
 * <p><b>The encoding is lossy on purpose, and one of the losses is a safety property.</b> A
 * position is three signed shorts at {@link ActuatorPlumeSample#POSITION_STEP_METRES}, a quarter
 * of a block — four times finer than the metre grid a placement can express, and, unlike the
 * {@code float} this first carried, a form in which {@code NaN}, an infinity, and {@code 1e30} are
 * not representable at all. A review pointed out that a float position reached a vertex buffer
 * with nothing between it and a {@code (float)} cast; a short cannot carry the value that made
 * that dangerous. A direction is three signed bytes, better than half a degree of error on a unit
 * vector, and the magnitude is the one byte {@link ActuatorPlumeSample#MAGNITUDE_STEPS} already
 * quantises to server-side.
 */
public final class ThrusterPlumePacket {

    /** The server-to-client channel one ship's plume set rides. */
    public static final ResourceLocation CHANNEL =
            new ResourceLocation("voidcraft", "thruster_plumes");

    public static final int VERSION = 1;

    /** Version (1), ship id (8), quarter-grid anchor as int/short/int (10), and plume count (1). */
    public static final int HEADER_BYTES = 20;

    /**
     * Position as three signed shorts (6), direction as three signed bytes (3), the actuator class
     * and the impaired bit packed into one byte (1), and the magnitude as one unsigned byte (1).
     */
    public static final int BYTES_PER_PLUME = 11;

    /**
     * What Minecraft's own custom-payload framing adds to every packet on this channel, in bytes.
     *
     * <p>The packet id as a {@code VarInt} (1) plus {@code voidcraft:thruster_plumes} as a
     * length-prefixed string (1 + 25). It is stated here, and counted by the bandwidth
     * measurement, because a per-observer budget is spent on what the connection carries rather
     * than on what {@link #write} produces — a review found the first measurement counting only
     * the body, which understated every figure by about a sixth.
     */
    public static final int WIRE_OVERHEAD_BYTES = 27;

    /**
     * The largest body this channel can produce, in bytes.
     *
     * <p>Derived from {@link ThrusterPlumeStyle#MAX_PLUMES_PER_SHIP} rather than tuned beside it,
     * so the wire cost of a ship is bounded by the same cap that bounds its rendering cost. The
     * per-observer bandwidth this implies is measured against ADR-0003 by a test rather than
     * estimated here.
     */
    public static final int MAX_ENCODED_BYTES =
            HEADER_BYTES + ThrusterPlumeStyle.MAX_PLUMES_PER_SHIP * BYTES_PER_PLUME;

    /** What one direction component is scaled by before it is rounded into a signed byte. */
    private static final double DIRECTION_SCALE = 127.0;

    private ThrusterPlumePacket() {
    }

    /**
     * The exact encoded body size of a payload with this many plumes.
     *
     * @param plumeCount how many plumes the payload carries
     * @return the encoded size in bytes, excluding {@link #WIRE_OVERHEAD_BYTES}
     */
    public static int encodedBytes(int plumeCount) {
        if (plumeCount < 0) {
            throw new IllegalArgumentException("plumeCount must not be negative, got " + plumeCount);
        }
        return HEADER_BYTES + plumeCount * BYTES_PER_PLUME;
    }

    /**
     * What one payload with this many plumes costs the connection, framing included.
     *
     * @param plumeCount how many plumes the payload carries
     * @return the on-the-wire size in bytes
     */
    public static int wireBytes(int plumeCount) {
        return encodedBytes(plumeCount) + WIRE_OVERHEAD_BYTES;
    }

    /**
     * Writes one ship's plume set.
     *
     * @param buf the buffer
     * @param payload the set
     */
    public static void write(FriendlyByteBuf buf, Payload payload) {
        Objects.requireNonNull(buf, "buf");
        Objects.requireNonNull(payload, "payload");
        buf.writeByte(VERSION);
        buf.writeLong(payload.shipId());
        buf.writeInt((int) Math.round(payload.modelAnchor().x() / ActuatorPlumeSample.POSITION_STEP_METRES));
        buf.writeShort((int) Math.round(payload.modelAnchor().y() / ActuatorPlumeSample.POSITION_STEP_METRES));
        buf.writeInt((int) Math.round(payload.modelAnchor().z() / ActuatorPlumeSample.POSITION_STEP_METRES));
        buf.writeByte(payload.plumes().size());
        for (ActuatorPlumeSample plume : payload.plumes()) {
            buf.writeShort(quantizePosition(plume.position().x()));
            buf.writeShort(quantizePosition(plume.position().y()));
            buf.writeShort(quantizePosition(plume.position().z()));
            buf.writeByte(quantizeDirection(plume.thrustDirection().x()));
            buf.writeByte(quantizeDirection(plume.thrustDirection().y()));
            buf.writeByte(quantizeDirection(plume.thrustDirection().z()));
            buf.writeByte(
                    (plume.actuatorClass().ordinal() << 1) | (plume.impaired() ? 1 : 0));
            buf.writeByte((int) Math.round(
                    plume.magnitude() * ActuatorPlumeSample.MAGNITUDE_STEPS));
        }
    }

    /**
     * Reads one ship's plume set.
     *
     * <p>Defensive throughout, because this runs on the network thread: a buffer too short to hold
     * even the header, a count past the cap, a truncated entry, an actuator class this build has
     * never heard of, and a direction that quantised to nothing are each dropped rather than
     * thrown, and any trailing bytes are drained so a malformed payload cannot be misread as the
     * next one. A position needs no guard of its own: every {@code short} pair decodes to a finite
     * coordinate inside {@link ActuatorPlumeSample#MAX_POSITION_METRES} by construction.
     *
     * @param buf the buffer
     * @return the set, with any unreadable entry omitted; a payload too short to identify a ship
     *     decodes as an empty set for ship {@code 0}, which no client is drawing
     */
    public static Payload read(FriendlyByteBuf buf) {
        Objects.requireNonNull(buf, "buf");
        if (buf.readableBytes() < HEADER_BYTES) {
            buf.skipBytes(buf.readableBytes());
            return new Payload(0L, List.of());
        }
        if (buf.readUnsignedByte() != VERSION) {
            buf.skipBytes(buf.readableBytes());
            return new Payload(0L, List.of());
        }
        long shipId = buf.readLong();
        double anchorX = buf.readInt() * ActuatorPlumeSample.POSITION_STEP_METRES;
        double anchorY = buf.readShort() * ActuatorPlumeSample.POSITION_STEP_METRES;
        double anchorZ = buf.readInt() * ActuatorPlumeSample.POSITION_STEP_METRES;
        ModelPoint modelAnchor = new ModelPoint(anchorX, anchorY, anchorZ);
        if (!ThrusterPlumeOrigin.validAnchor(modelAnchor)) {
            buf.skipBytes(buf.readableBytes());
            return new Payload(0L, List.of());
        }
        int declared = buf.readUnsignedByte();
        int readable = Math.min(declared, ThrusterPlumeStyle.MAX_PLUMES_PER_SHIP);
        List<ActuatorPlumeSample> plumes = new ArrayList<>(readable);
        for (int index = 0; index < readable && buf.readableBytes() >= BYTES_PER_PLUME; index++) {
            double x = decodePosition(buf.readShort());
            double y = decodePosition(buf.readShort());
            double z = decodePosition(buf.readShort());
            double dirX = buf.readByte() / DIRECTION_SCALE;
            double dirY = buf.readByte() / DIRECTION_SCALE;
            double dirZ = buf.readByte() / DIRECTION_SCALE;
            int packed = buf.readUnsignedByte();
            double magnitude =
                    buf.readUnsignedByte() / (double) ActuatorPlumeSample.MAGNITUDE_STEPS;
            ActuatorClass actuatorClass = actuatorClass(packed >> 1);
            if (actuatorClass == null) {
                continue;
            }
            ModelVector direction = new ModelVector(dirX, dirY, dirZ);
            if (direction.length() == 0.0) {
                continue;
            }
            plumes.add(ActuatorPlumeSample.of(
                    new ModelPoint(x, y, z),
                    direction,
                    actuatorClass,
                    magnitude,
                    (packed & 1) == 1));
        }
        buf.skipBytes(buf.readableBytes());
        return new Payload(shipId, modelAnchor, plumes);
    }

    /**
     * One axis of a decoded position.
     *
     * <p>{@link Short#MIN_VALUE} is the one step a {@code short} can hold that
     * {@link ActuatorPlumeSample#MAX_POSITION_METRES} cannot — the range is symmetric about zero
     * and a short's is not — so it is clamped to the step below it. The encoder never produces it;
     * a corrupt payload would, and the contract refuses the value it decodes to.
     */
    private static double decodePosition(short steps) {
        int clamped = Math.max(-Short.MAX_VALUE, steps);
        return clamped * ActuatorPlumeSample.POSITION_STEP_METRES;
    }

    private static int quantizePosition(double metres) {
        long steps = Math.round(metres / ActuatorPlumeSample.POSITION_STEP_METRES);
        if (steps > Short.MAX_VALUE || steps < Short.MIN_VALUE) {
            // ActuatorPlumeSample refuses a position this far out, so reaching here means a caller
            // built one another way. Clamping keeps the encoder total rather than throwing on the
            // server thread; the plume lands at the edge of the representable range.
            steps = Math.max(Short.MIN_VALUE, Math.min(Short.MAX_VALUE, steps));
        }
        return (int) steps;
    }

    private static int quantizeDirection(double component) {
        return (int) Math.round(Math.max(-1.0, Math.min(1.0, component)) * DIRECTION_SCALE);
    }

    private static ActuatorClass actuatorClass(int ordinal) {
        ActuatorClass[] values = ActuatorClass.values();
        if (ordinal < 0 || ordinal >= values.length) {
            return null;
        }
        return values[ordinal];
    }

    /**
     * One ship's visible exhaust on the wire.
     *
     * @param shipId the Valkyrien Skies id of the burning ship
     * @param modelAnchor the fixed raw model origin retained with this publication's relative samples
     * @param plumes the firing actuators, never more than
     *     {@link ThrusterPlumeStyle#MAX_PLUMES_PER_SHIP}; empty means the ship has stopped burning
     */
    public record Payload(long shipId, ModelPoint modelAnchor, List<ActuatorPlumeSample> plumes) {

        /** Zero-origin fixtures retain the same geometry without implying an old wire-version decoder. */
        public Payload(long shipId, List<ActuatorPlumeSample> plumes) {
            this(shipId, ThrusterPlumeOrigin.ZERO, plumes);
        }

        public Payload {
            Objects.requireNonNull(modelAnchor, "modelAnchor");
            if (!ThrusterPlumeOrigin.validAnchor(modelAnchor)) {
                throw new IllegalArgumentException("plume model anchor exceeds the shipyard coordinate bound");
            }
            if (!ThrusterPlumeOrigin.snapAnchor(modelAnchor).equals(modelAnchor)) {
                throw new IllegalArgumentException("plume model anchor must use the quarter-metre publication grid");
            }
            Objects.requireNonNull(plumes, "plumes");
            if (plumes.size() > ThrusterPlumeStyle.MAX_PLUMES_PER_SHIP) {
                throw new IllegalArgumentException(
                        "a payload may carry at most " + ThrusterPlumeStyle.MAX_PLUMES_PER_SHIP
                                + " plumes, got " + plumes.size());
            }
            plumes = List.copyOf(plumes);
        }
    }
}
