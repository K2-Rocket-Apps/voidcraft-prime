package dev.voidcraft.adapter.fabric.propulsion;

import dev.voidcraft.model.propulsion.ActuatorClass;
import dev.voidcraft.model.propulsion.ActuatorPlumeSample;
import dev.voidcraft.model.propulsion.ThrusterPlumeStyle;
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
 * Skies ship id the receiving client already holds for every ship it renders, plus, per firing
 * actuator, a ship-local position, a thrust direction, a family, a normalised magnitude and one
 * impaired bit. An actuator that is not firing is not in the payload at all, so the layout of a
 * hull's idle or dead thrusters is not disclosed by this channel — see
 * {@code ThrusterPlumeProjector}, which is where that rule is applied and tested.
 *
 * <p><b>The encoding is lossy on purpose.</b> A position is a {@code float} because a plume is
 * drawn on a hull whose own blocks are placed on a metre grid; a direction is three signed bytes,
 * which is better than half a degree of angular error on a unit vector; and the magnitude is one
 * unsigned byte, the resolution {@link ActuatorPlumeSample#MAGNITUDE_STEPS} already quantises to
 * server-side. Doubles here would triple the per-actuator cost of the one channel in this feature
 * that repeats.
 */
public final class ThrusterPlumePacket {

    /** The server-to-client channel one ship's plume set rides. */
    public static final ResourceLocation CHANNEL =
            new ResourceLocation("voidcraft", "thruster_plumes");

    /** Ship id (8) plus the plume count (1). */
    public static final int HEADER_BYTES = 9;

    /**
     * Position as three floats (12), direction as three signed bytes (3), the actuator class and
     * the impaired bit packed into one byte (1), and the magnitude as one unsigned byte (1).
     */
    public static final int BYTES_PER_PLUME = 17;

    /**
     * The largest payload this channel can produce, in bytes.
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
     * The exact encoded size of a payload with this many plumes.
     *
     * @param plumeCount how many plumes the payload carries
     * @return the encoded size in bytes
     */
    public static int encodedBytes(int plumeCount) {
        if (plumeCount < 0) {
            throw new IllegalArgumentException("plumeCount must not be negative, got " + plumeCount);
        }
        return HEADER_BYTES + plumeCount * BYTES_PER_PLUME;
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
        buf.writeLong(payload.shipId());
        buf.writeByte(payload.plumes().size());
        for (ActuatorPlumeSample plume : payload.plumes()) {
            buf.writeFloat((float) plume.position().x());
            buf.writeFloat((float) plume.position().y());
            buf.writeFloat((float) plume.position().z());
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
     * <p>Defensive throughout, because this runs on the network thread: a count past the cap, a
     * truncated buffer, an actuator class this build has never heard of, and a direction that
     * quantised to nothing are each dropped rather than thrown, and any trailing bytes are drained
     * so a malformed payload cannot be misread as the next one.
     *
     * @param buf the buffer
     * @return the set, with any unreadable entry omitted
     */
    public static Payload read(FriendlyByteBuf buf) {
        Objects.requireNonNull(buf, "buf");
        long shipId = buf.readLong();
        int declared = buf.readUnsignedByte();
        int readable = Math.min(declared, ThrusterPlumeStyle.MAX_PLUMES_PER_SHIP);
        List<ActuatorPlumeSample> plumes = new ArrayList<>(readable);
        for (int index = 0; index < readable && buf.readableBytes() >= BYTES_PER_PLUME; index++) {
            double x = buf.readFloat();
            double y = buf.readFloat();
            double z = buf.readFloat();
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
        return new Payload(shipId, plumes);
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
     * @param plumes the firing actuators, never more than
     *     {@link ThrusterPlumeStyle#MAX_PLUMES_PER_SHIP}; empty means the ship has stopped burning
     */
    public record Payload(long shipId, List<ActuatorPlumeSample> plumes) {

        public Payload {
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
