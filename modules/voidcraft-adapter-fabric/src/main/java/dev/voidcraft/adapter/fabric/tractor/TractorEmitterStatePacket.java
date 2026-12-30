package dev.voidcraft.adapter.fabric.tractor;

import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.tractor.TractorEmitterPhase;
import dev.voidcraft.model.tractor.TractorEmitterSample;
import dev.voidcraft.model.tractor.TractorMode;
import dev.voidcraft.model.tractor.TractorWire;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;

/**
 * The wire form of one ship's tractor emitter states, server to client (tractor v2): every emitter's phase,
 * its timed phase's length and progress, its mode and group, its flags, strain and heat. What the emitter's
 * block entity renderer, the console's emitter icons and the cinematic draw from.
 *
 * <p>Sent when anything but the elapsed count changed, and every {@link TractorWire#EMITTER_REFRESH_TICKS}
 * ticks while any emitter of the ship is not cold, so a player who comes into range is told within two seconds.
 * A ship that goes all cold is sent once more, cold, and then nothing. A client draws an emitter it was told
 * nothing about as cold.
 *
 * <p>Layout, version {@value #VERSION}: version (1), source ship id (8), count (1); then per emitter its cell
 * (3 ints, 12), grade (1), phase (1), mode (1), group id (1), flags (1), phase length (2, unsigned), elapsed (2,
 * unsigned), strain in twentieths (1) and heat (2, unsigned): {@value #BYTES_PER_EMITTER} bytes. Read
 * defensively: an unknown version reads as an empty set, a bad entry is dropped, trailing bytes are drained.
 */
public final class TractorEmitterStatePacket {

    /** The server-to-client channel. */
    public static final ResourceLocation CHANNEL = new ResourceLocation("voidcraft", "tractor_emitters");

    /** The layout this class writes and the only one it reads. */
    public static final int VERSION = 1;

    /** Version (1), source id (8), count (1). */
    public static final int HEADER_BYTES = 10;

    /** Cell (12), grade, phase, mode, group, flags (5), phase length (2), elapsed (2), strain (1), heat (2). */
    public static final int BYTES_PER_EMITTER = 24;

    private TractorEmitterStatePacket() {
    }

    /**
     * The encoded body size of a payload with this many emitters.
     *
     * @param emitters how many
     * @return bytes, without Minecraft's framing
     */
    public static int encodedBytes(int emitters) {
        if (emitters < 0) {
            throw new IllegalArgumentException("emitter count must not be negative, got " + emitters);
        }
        return HEADER_BYTES + emitters * BYTES_PER_EMITTER;
    }

    /**
     * Writes one ship's emitter states.
     *
     * @param buf the buffer
     * @param payload the states
     */
    public static void write(FriendlyByteBuf buf, Payload payload) {
        Objects.requireNonNull(buf, "buf");
        Objects.requireNonNull(payload, "payload");
        buf.writeByte(VERSION);
        buf.writeLong(payload.sourceId());
        buf.writeByte(payload.emitters().size());
        for (TractorEmitterSample sample : payload.emitters()) {
            buf.writeInt(sample.cell().x());
            buf.writeInt(sample.cell().y());
            buf.writeInt(sample.cell().z());
            buf.writeByte(sample.grade());
            buf.writeByte(sample.phase().ordinal());
            buf.writeByte(sample.mode().ordinal());
            buf.writeByte(sample.groupId());
            buf.writeByte(sample.flags());
            buf.writeShort(sample.phaseTicks());
            buf.writeShort(sample.elapsedTicks());
            buf.writeByte(sample.strainTwentieths());
            buf.writeShort(sample.heat());
        }
    }

    /**
     * Reads one ship's emitter states, never throwing on the network thread.
     *
     * @param buf the buffer
     * @return the states; a payload of another version, or too short to name a ship, reads as an empty set
     */
    public static Payload read(FriendlyByteBuf buf) {
        Objects.requireNonNull(buf, "buf");
        if (buf.readableBytes() < HEADER_BYTES) {
            buf.skipBytes(buf.readableBytes());
            return new Payload(0L, List.of());
        }
        int version = buf.readUnsignedByte();
        long sourceId = buf.readLong();
        int declared = buf.readUnsignedByte();
        if (version != VERSION) {
            buf.skipBytes(buf.readableBytes());
            return new Payload(sourceId, List.of());
        }
        int readable = Math.min(declared, TractorWire.MAX_EMITTERS_PER_SHIP);
        List<TractorEmitterSample> emitters = new ArrayList<>(readable);
        for (int index = 0; index < readable && buf.readableBytes() >= BYTES_PER_EMITTER; index++) {
            BlockCell cell = new BlockCell(buf.readInt(), buf.readInt(), buf.readInt());
            int grade = buf.readUnsignedByte();
            TractorEmitterPhase phase = TractorEmitterPhase.ofOrdinal(buf.readUnsignedByte());
            int mode = buf.readUnsignedByte();
            int group = buf.readUnsignedByte();
            int flags = buf.readUnsignedByte();
            int phaseTicks = buf.readUnsignedShort();
            int elapsed = buf.readUnsignedShort();
            int strain = buf.readUnsignedByte();
            int heat = buf.readUnsignedShort();
            if (phase == null || mode >= TractorMode.values().length || grade > TractorEmitterSample.MAX_GRADE
                    || elapsed > phaseTicks || strain > TractorEmitterSample.STRAIN_SCALE
                    || heat > TractorEmitterSample.MAX_HEAT) {
                continue;
            }
            emitters.add(new TractorEmitterSample(cell, grade, phase, phaseTicks, elapsed, TractorMode.values()[mode],
                    group, flags, strain, heat));
        }
        buf.skipBytes(buf.readableBytes());
        return new Payload(sourceId, emitters);
    }

    /**
     * One ship's emitter states on the wire.
     *
     * @param sourceId the Valkyrien Skies id of the ship the emitters are aboard
     * @param emitters at most {@link TractorWire#MAX_EMITTERS_PER_SHIP}, in the server's slot order
     */
    public record Payload(long sourceId, List<TractorEmitterSample> emitters) {

        public Payload {
            Objects.requireNonNull(emitters, "emitters");
            if (emitters.size() > TractorWire.MAX_EMITTERS_PER_SHIP) {
                throw new IllegalArgumentException("a payload carries at most " + TractorWire.MAX_EMITTERS_PER_SHIP
                        + " emitters, got " + emitters.size());
            }
            emitters = List.copyOf(emitters);
        }
    }
}
