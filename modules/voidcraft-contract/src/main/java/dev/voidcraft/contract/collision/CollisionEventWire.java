package dev.voidcraft.contract.collision;

import dev.voidcraft.model.collision.CollisionCue;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.ModelVector;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * The byte form of {@code voidcraft:collision_event} (Issue #683, E1), strict both ways: a version byte, a count no
 * larger than {@link #MAX_EVENTS}, every enum by ordinal and checked, every coordinate finite, every normal of unit
 * length to within float precision, and no trailing bytes. A batch is at most {@link #BATCH_BYTES}: the encoder
 * refuses to exceed it and the decoder refuses to read past it.
 */
public final class CollisionEventWire {

    /** The wire version: 3 adds the failed material at the anchor. */
    public static final int VERSION = 3;
    /** The most events one packet carries. */
    public static final int MAX_EVENTS = 16;
    /**
     * One event's bytes: ids 24, kind 1, anchor 24, normal 12, band 1, flag 1, track end 24, tick 8,
     * against 1, fracture 1.
     * Ship-local points are doubles: shipyard coordinates sit near 28 million, where a float resolves only 2 m.
     */
    public static final int EVENT_BYTES = 24 + 1 + 24 + 12 + 1 + 1 + 24 + 8 + 1 + 1;
    /** The byte ceiling of one batch. */
    public static final int BATCH_BYTES = 2 + MAX_EVENTS * EVENT_BYTES;

    private CollisionEventWire() {
    }

    /**
     * @param events at most {@link #MAX_EVENTS} events
     * @return their bytes
     */
    public static byte[] encode(List<CollisionEventProjection> events) {
        Objects.requireNonNull(events, "events");
        if (events.isEmpty() || events.size() > MAX_EVENTS) {
            throw new IllegalArgumentException("a batch holds 1 to " + MAX_EVENTS + " events");
        }
        ByteArrayOutputStream bytes = new ByteArrayOutputStream(2 + events.size() * EVENT_BYTES);
        try (DataOutputStream out = new DataOutputStream(bytes)) {
            out.writeByte(VERSION);
            out.writeByte(events.size());
            for (CollisionEventProjection event : events) {
                out.writeLong(event.engineId());
                out.writeLong(event.generation());
                out.writeLong(event.ordinal());
                out.writeByte(event.kind().ordinal());
                writePoint(out, event.anchor());
                out.writeFloat((float) event.normal().x());
                out.writeFloat((float) event.normal().y());
                out.writeFloat((float) event.normal().z());
                out.writeByte(event.band().ordinal());
                out.writeBoolean(event.pathEnd().isPresent());
                if (event.pathEnd().isPresent()) {
                    writePoint(out, event.pathEnd().get());
                }
                out.writeLong(event.tick());
                out.writeByte(event.against().ordinal());
                out.writeByte(event.fracture().ordinal());
            }
        } catch (IOException cannotHappen) {
            throw new UncheckedIOException(cannotHappen);
        }
        byte[] encoded = bytes.toByteArray();
        if (encoded.length > BATCH_BYTES) {
            throw new IllegalArgumentException("batch takes " + encoded.length + " bytes, over " + BATCH_BYTES);
        }
        return encoded;
    }

    /**
     * @param data bytes from {@link #encode}
     * @return the events
     * @throws MalformedCollisionEventPayloadException the bytes are not a valid batch
     */
    public static List<CollisionEventProjection> decode(byte[] data) {
        Objects.requireNonNull(data, "data");
        if (data.length > BATCH_BYTES) {
            throw new MalformedCollisionEventPayloadException("batch is over its size limit");
        }
        try (DataInputStream in = new DataInputStream(new ByteArrayInputStream(data))) {
            if (in.readUnsignedByte() != VERSION) {
                throw new IllegalArgumentException("unsupported version");
            }
            int count = in.readUnsignedByte();
            if (count == 0 || count > MAX_EVENTS) {
                throw new IllegalArgumentException("event count out of range");
            }
            List<CollisionEventProjection> events = new ArrayList<>(count);
            for (int i = 0; i < count; i++) {
                long engineId = in.readLong();
                long generation = in.readLong();
                long ordinal = in.readLong();
                CollisionCue.Kind kind = ordinal(CollisionCue.Kind.values(), in.readUnsignedByte(), "kind");
                ModelPoint anchor = readPoint(in);
                float nx = in.readFloat();
                float ny = in.readFloat();
                float nz = in.readFloat();
                if (!Float.isFinite(nx) || !Float.isFinite(ny) || !Float.isFinite(nz)) {
                    throw new IllegalArgumentException("normal is not finite");
                }
                ModelVector normal = new ModelVector(nx, ny, nz);
                if (Math.abs(normal.length() - 1) > 1e-4) {
                    throw new IllegalArgumentException("normal is not unit length");
                }
                CollisionCue.Band band = ordinal(CollisionCue.Band.values(), in.readUnsignedByte(), "band");
                boolean track = in.readBoolean();
                if (track != (kind == CollisionCue.Kind.SCRAPE)) {
                    throw new IllegalArgumentException("only a scrape carries a track end");
                }
                Optional<ModelPoint> end = track ? Optional.of(readPoint(in)) : Optional.empty();
                long tick = in.readLong();
                CollisionCue.Against against = ordinal(CollisionCue.Against.values(), in.readUnsignedByte(),
                        "against");
                events.add(new CollisionEventProjection(engineId, generation, ordinal, kind, anchor, normal, band,
                        end, tick, against, ordinal(CollisionCue.Fracture.values(), in.readUnsignedByte(),
                                "fracture")));
            }
            if (in.available() != 0) {
                throw new IllegalArgumentException("trailing bytes");
            }
            return List.copyOf(events);
        } catch (IOException | IllegalArgumentException failure) {
            throw new MalformedCollisionEventPayloadException("batch is not decodable: " + failure.getMessage());
        }
    }

    private static void writePoint(DataOutputStream out, ModelPoint point) throws IOException {
        out.writeDouble(point.x());
        out.writeDouble(point.y());
        out.writeDouble(point.z());
    }

    private static ModelPoint readPoint(DataInputStream in) throws IOException {
        double x = in.readDouble();
        double y = in.readDouble();
        double z = in.readDouble();
        if (!Double.isFinite(x) || !Double.isFinite(y) || !Double.isFinite(z)) {
            throw new IllegalArgumentException("coordinate is not finite");
        }
        return new ModelPoint(x, y, z);
    }

    private static <E> E ordinal(E[] values, int ordinal, String what) {
        if (ordinal < 0 || ordinal >= values.length) {
            throw new IllegalArgumentException("unknown " + what);
        }
        return values[ordinal];
    }
}
