package dev.voidcraft.adapter.fabric.tractor;

import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.tractor.TractorBeamPhase;
import dev.voidcraft.model.tractor.TractorBeamSample;
import dev.voidcraft.model.tractor.TractorBeamStyle;
import dev.voidcraft.model.tractor.TractorMode;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;

/**
 * The wire form of one ship's visible tractor beams, server to client (ADR-0073 D1).
 *
 * <p>A small <b>state set</b>, like {@code ThrusterPlumePacket}'s: the beams a source ship holds,
 * plus any that just ended, which is how a watcher sees a beam snap or let go. One packet per source
 * ship, at most {@link TractorBeamStyle#MAX_BEAMS_PER_SHIP} beams, {@link #MAX_ENCODED_BYTES} bytes.
 *
 * <p><b>What is deliberately absent</b> — pinned by {@code TractorBeamPacketTest}'s disclosure check:
 * no {@code ShipKey}, no component key, no force or torque, no watts or heat, no fault code, and no
 * strain number. What rides is the Valkyrien Skies ids the receiving client already holds for both
 * hulls, each end's point in its own hull's model space, the mode, a strain band and a phase.
 *
 * <p>Points are {@code double}s — a shipyard model coordinate is millions of metres from the origin,
 * which no short can hold — and are refused on read unless finite and inside
 * {@link #MAX_COORDINATE_METRES}, so nothing a corrupt payload carries reaches a vertex buffer.
 */
public final class TractorBeamPacket {

    /** The server-to-client channel one ship's beam set rides. */
    public static final ResourceLocation CHANNEL = new ResourceLocation("voidcraft", "tractor_beam");

    /** Source ship id (8) plus the beam count (1). */
    public static final int HEADER_BYTES = 9;

    /** Emitter point (24), target id (8), attachment point (24), mode (1), strain band (1), phase (1). */
    public static final int BYTES_PER_BEAM = 59;

    /** The largest body this channel can produce: 9 + 4 × 59 = 245 bytes. */
    public static final int MAX_ENCODED_BYTES = HEADER_BYTES + TractorBeamStyle.MAX_BEAMS_PER_SHIP * BYTES_PER_BEAM;

    /** Minecraft's custom-payload framing: the packet id (1) and {@code voidcraft:tractor_beam} (1 + 22). */
    public static final int WIRE_OVERHEAD_BYTES = 24;

    /**
     * The largest model coordinate a point may carry, metres: past Minecraft's world border
     * (29 999 984) with room, and far inside any value that would lose precision as a {@code float}
     * relative to the camera.
     */
    public static final double MAX_COORDINATE_METRES = 3.2e7;

    private TractorBeamPacket() {
    }

    /**
     * The exact encoded body size of a payload with this many beams.
     *
     * @param beams how many beams
     * @return bytes, excluding {@link #WIRE_OVERHEAD_BYTES}
     */
    public static int encodedBytes(int beams) {
        if (beams < 0) {
            throw new IllegalArgumentException("beam count must not be negative, got " + beams);
        }
        return HEADER_BYTES + beams * BYTES_PER_BEAM;
    }

    /**
     * What one packet with this many beams costs the connection: the body plus Minecraft's framing.
     *
     * @param beams how many beams
     * @return bytes on the wire
     */
    public static int wireBytes(int beams) {
        return encodedBytes(beams) + WIRE_OVERHEAD_BYTES;
    }

    /**
     * Writes one ship's beam set.
     *
     * @param buf the buffer
     * @param payload the set
     */
    public static void write(FriendlyByteBuf buf, Payload payload) {
        Objects.requireNonNull(buf, "buf");
        Objects.requireNonNull(payload, "payload");
        buf.writeLong(payload.sourceId());
        buf.writeByte(payload.beams().size());
        for (TractorBeamSample beam : payload.beams()) {
            writePoint(buf, beam.emitter());
            buf.writeLong(beam.targetId());
            writePoint(buf, beam.attachment());
            buf.writeByte(beam.mode().ordinal());
            buf.writeByte(beam.strainBand());
            buf.writeByte(beam.phase().ordinal());
        }
    }

    /**
     * Reads one ship's beam set, defensively: a short buffer, a count past the cap, a truncated
     * entry, a non-finite or out-of-range point, an unknown mode or phase, a {@code RELEASE} mode, or
     * an out-of-range band each drop that entry rather than throw on the network thread, and trailing
     * bytes are drained.
     *
     * @param buf the buffer
     * @return the set; a payload too short to name a ship decodes as an empty set for ship {@code 0}
     */
    public static Payload read(FriendlyByteBuf buf) {
        Objects.requireNonNull(buf, "buf");
        if (buf.readableBytes() < HEADER_BYTES) {
            buf.skipBytes(buf.readableBytes());
            return new Payload(0L, List.of());
        }
        long sourceId = buf.readLong();
        int declared = buf.readUnsignedByte();
        int readable = Math.min(declared, TractorBeamStyle.MAX_BEAMS_PER_SHIP);
        List<TractorBeamSample> beams = new ArrayList<>(readable);
        for (int index = 0; index < readable && buf.readableBytes() >= BYTES_PER_BEAM; index++) {
            double[] emitter = readPoint(buf);
            long targetId = buf.readLong();
            double[] attachment = readPoint(buf);
            int mode = buf.readUnsignedByte();
            int band = buf.readUnsignedByte();
            int phase = buf.readUnsignedByte();
            if (!plausible(emitter) || !plausible(attachment)
                    || mode >= TractorMode.values().length || TractorMode.values()[mode] == TractorMode.RELEASE
                    || band > TractorBeamSample.MAX_STRAIN_BAND || phase >= TractorBeamPhase.values().length) {
                continue;
            }
            beams.add(new TractorBeamSample(
                    new ModelPoint(emitter[0], emitter[1], emitter[2]), targetId,
                    new ModelPoint(attachment[0], attachment[1], attachment[2]),
                    TractorMode.values()[mode], band, TractorBeamPhase.values()[phase]));
        }
        buf.skipBytes(buf.readableBytes());
        return new Payload(sourceId, beams);
    }

    private static void writePoint(FriendlyByteBuf buf, ModelPoint point) {
        buf.writeDouble(point.x());
        buf.writeDouble(point.y());
        buf.writeDouble(point.z());
    }

    private static double[] readPoint(FriendlyByteBuf buf) {
        return new double[] {buf.readDouble(), buf.readDouble(), buf.readDouble()};
    }

    private static boolean plausible(double[] point) {
        for (double component : point) {
            if (!Double.isFinite(component) || Math.abs(component) > MAX_COORDINATE_METRES) {
                return false;
            }
        }
        return true;
    }

    /**
     * One ship's visible beams on the wire.
     *
     * @param sourceId the Valkyrien Skies id of the ship whose emitters the beams leave
     * @param beams at most {@link TractorBeamStyle#MAX_BEAMS_PER_SHIP}; empty means it shows none
     */
    public record Payload(long sourceId, List<TractorBeamSample> beams) {

        public Payload {
            Objects.requireNonNull(beams, "beams");
            if (beams.size() > TractorBeamStyle.MAX_BEAMS_PER_SHIP) {
                throw new IllegalArgumentException("a payload carries at most " + TractorBeamStyle.MAX_BEAMS_PER_SHIP
                        + " beams, got " + beams.size());
            }
            beams = List.copyOf(beams);
        }
    }
}
