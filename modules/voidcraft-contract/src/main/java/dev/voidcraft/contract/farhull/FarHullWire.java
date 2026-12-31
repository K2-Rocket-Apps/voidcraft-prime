package dev.voidcraft.contract.farhull;

import dev.voidcraft.model.farhull.FarHullEntry;
import dev.voidcraft.model.farhull.FarHullLevel;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.Rotation;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;

/**
 * The byte forms of the far-hull channels (Issue #999), strict both ways, version {@value #VERSION}. Nothing is
 * compressed, so no payload can expand past what was received. Every count is bounded before it is read, every
 * coordinate is finite, every quad lies inside its grid and palette, and no message has trailing bytes.
 *
 * <ul>
 *   <li>{@code far_hull_hello} (client to server): the version and the player's visual distance; without it nothing
 *       is sent, so a client without this feature is never sent a byte of it;</li>
 *   <li>{@code far_hull_motion} (server to client): up to {@value #MAX_ENTRIES} updates and gones;</li>
 *   <li>{@code far_hull_request} (client to server): up to {@value #MAX_REQUESTS} shape levels wanted;</li>
 *   <li>{@code far_hull_shape} (server to client): one piece of one encoded level, at most {@value #PIECE_BYTES}.</li>
 * </ul>
 */
public final class FarHullWire {

    /** The wire version. A message of another version is refused. */
    public static final int VERSION = 1;
    /** The most entries in one motion message. */
    public static final int MAX_ENTRIES = 64;
    /** The bytes of one update entry. */
    public static final int UPDATE_BYTES = 1 + 8 + 4 + 4 + 24 + 24 + 16 + 12 + 12 + 4 + 1;
    /** The bytes of one gone entry. */
    public static final int GONE_BYTES = 1 + 8 + 4 + 4 + 1;
    /** The byte ceiling of a motion message. */
    public static final int MOTION_BYTES = 1 + 8 + 1 + MAX_ENTRIES * UPDATE_BYTES;
    /** The most levels asked for in one request. */
    public static final int MAX_REQUESTS = 8;
    /** The byte ceiling of a request. */
    public static final int REQUEST_BYTES = 2 + MAX_REQUESTS * (8 + 4 + 4 + 1);
    /** The bytes of one quad. */
    public static final int QUAD_BYTES = 7;
    /** The byte ceiling of one encoded level. */
    public static final int MAX_LEVEL_BYTES = 24 + 4 + 3 + 1 + 4 * FarHullLevel.MAX_PALETTE + 4
            + FarHullLevel.MAX_QUADS * QUAD_BYTES;
    /** The most body bytes in one shape piece. */
    public static final int PIECE_BYTES = 16_384;
    /** The most pieces of one level. */
    public static final int MAX_PIECES = (MAX_LEVEL_BYTES + PIECE_BYTES - 1) / PIECE_BYTES;
    /** The byte ceiling of a shape piece message. */
    public static final int SHAPE_BYTES = 1 + 8 + 4 + 4 + 1 + 2 + 2 + 4 + 4 + PIECE_BYTES;
    /** The hello's size. */
    public static final int HELLO_BYTES = 1 + 4;

    private FarHullWire() {
    }

    /** A payload that is not a valid far-hull message. */
    public static final class MalformedFarHullPayloadException extends RuntimeException {
        private static final long serialVersionUID = 1L;

        public MalformedFarHullPayloadException(String message) {
            super(message);
        }
    }

    // ------------------------------------------------------------------ hello

    /** @return the hello for a visual distance in metres (0 turns far hulls off) */
    public static byte[] encodeHello(int maxRangeMetres) {
        if (maxRangeMetres < 0) {
            throw new IllegalArgumentException("negative range");
        }
        return write(HELLO_BYTES, out -> {
            out.writeByte(VERSION);
            out.writeInt(maxRangeMetres);
        });
    }

    /** @return the visual distance a hello asks for, metres */
    public static int decodeHello(byte[] data) {
        return read(data, HELLO_BYTES, in -> {
            version(in);
            int range = in.readInt();
            if (range < 0) {
                throw new IllegalArgumentException("negative range");
            }
            return range;
        });
    }

    // ------------------------------------------------------------------ motion

    /** One motion message. */
    public record Motion(long serverTick, List<FarHullEntry> entries) {

        public Motion {
            entries = List.copyOf(entries);
        }
    }

    /** @return the bytes of 1 to {@link #MAX_ENTRIES} entries */
    public static byte[] encodeMotion(long serverTick, List<FarHullEntry> entries) {
        Objects.requireNonNull(entries, "entries");
        if (entries.isEmpty() || entries.size() > MAX_ENTRIES) {
            throw new IllegalArgumentException("a motion message holds 1 to " + MAX_ENTRIES + " entries");
        }
        return write(MOTION_BYTES, out -> {
            out.writeByte(VERSION);
            out.writeLong(serverTick);
            out.writeByte(entries.size());
            for (FarHullEntry entry : entries) {
                if (entry instanceof FarHullEntry.Update update) {
                    out.writeByte(0);
                    head(out, entry);
                    out.writeDouble(update.worldAnchor().x());
                    out.writeDouble(update.worldAnchor().y());
                    out.writeDouble(update.worldAnchor().z());
                    out.writeDouble(update.modelAnchor().x());
                    out.writeDouble(update.modelAnchor().y());
                    out.writeDouble(update.modelAnchor().z());
                    out.writeFloat((float) update.rotation().x());
                    out.writeFloat((float) update.rotation().y());
                    out.writeFloat((float) update.rotation().z());
                    out.writeFloat((float) update.rotation().w());
                    out.writeFloat((float) update.velocity().x());
                    out.writeFloat((float) update.velocity().y());
                    out.writeFloat((float) update.velocity().z());
                    out.writeFloat((float) update.angularVelocity().x());
                    out.writeFloat((float) update.angularVelocity().y());
                    out.writeFloat((float) update.angularVelocity().z());
                    out.writeFloat(update.radius());
                    out.writeByte(update.flags());
                } else if (entry instanceof FarHullEntry.Gone gone) {
                    out.writeByte(1);
                    head(out, entry);
                    out.writeByte(gone.reason().ordinal());
                }
            }
        });
    }

    private static void head(DataOutputStream out, FarHullEntry entry) throws IOException {
        out.writeLong(entry.id());
        out.writeInt(entry.incarnation());
        out.writeInt(entry.revision());
    }

    /** @return the message */
    public static Motion decodeMotion(byte[] data) {
        return read(data, MOTION_BYTES, in -> {
            version(in);
            long tick = in.readLong();
            int count = in.readUnsignedByte();
            if (count == 0 || count > MAX_ENTRIES) {
                throw new IllegalArgumentException("entry count out of range");
            }
            List<FarHullEntry> entries = new ArrayList<>(count);
            for (int i = 0; i < count; i++) {
                int kind = in.readUnsignedByte();
                long id = in.readLong();
                int incarnation = in.readInt();
                int revision = in.readInt();
                if (kind == 0) {
                    WorldPoint world = new WorldPoint(finite(in.readDouble()), finite(in.readDouble()),
                            finite(in.readDouble()));
                    ModelPoint model = new ModelPoint(finite(in.readDouble()), finite(in.readDouble()),
                            finite(in.readDouble()));
                    float qx = finite(in.readFloat());
                    float qy = finite(in.readFloat());
                    float qz = finite(in.readFloat());
                    float qw = finite(in.readFloat());
                    double norm = Math.sqrt((double) qx * qx + (double) qy * qy + (double) qz * qz
                            + (double) qw * qw);
                    if (Math.abs(norm - 1) > 1e-3) {
                        throw new IllegalArgumentException("rotation is not a unit quaternion");
                    }
                    Rotation rotation = Rotation.normalized(qx, qy, qz, qw);
                    WorldVector velocity = new WorldVector(finite(in.readFloat()), finite(in.readFloat()),
                            finite(in.readFloat()));
                    WorldVector angular = new WorldVector(finite(in.readFloat()), finite(in.readFloat()),
                            finite(in.readFloat()));
                    float radius = finite(in.readFloat());
                    int flags = in.readUnsignedByte();
                    entries.add(new FarHullEntry.Update(id, incarnation, revision, world, model, rotation, velocity,
                            angular, radius, flags));
                } else if (kind == 1) {
                    int reason = in.readUnsignedByte();
                    if (reason >= FarHullEntry.Reason.values().length) {
                        throw new IllegalArgumentException("unknown reason");
                    }
                    entries.add(new FarHullEntry.Gone(id, incarnation, revision,
                            FarHullEntry.Reason.values()[reason]));
                } else {
                    throw new IllegalArgumentException("unknown entry kind");
                }
            }
            return new Motion(tick, entries);
        });
    }

    // ------------------------------------------------------------------ requests

    /** One shape level a client wants. */
    public record Request(long id, int incarnation, int revision, int level) {

        public Request {
            if (level < 0 || level > 2) {
                throw new IllegalArgumentException("level must be 0, 1 or 2");
            }
        }
    }

    /** @return the bytes of 1 to {@link #MAX_REQUESTS} requests */
    public static byte[] encodeRequest(List<Request> requests) {
        Objects.requireNonNull(requests, "requests");
        if (requests.isEmpty() || requests.size() > MAX_REQUESTS) {
            throw new IllegalArgumentException("a request holds 1 to " + MAX_REQUESTS + " levels");
        }
        return write(REQUEST_BYTES, out -> {
            out.writeByte(VERSION);
            out.writeByte(requests.size());
            for (Request request : requests) {
                out.writeLong(request.id());
                out.writeInt(request.incarnation());
                out.writeInt(request.revision());
                out.writeByte(request.level());
            }
        });
    }

    /** @return the requests */
    public static List<Request> decodeRequest(byte[] data) {
        return read(data, REQUEST_BYTES, in -> {
            version(in);
            int count = in.readUnsignedByte();
            if (count == 0 || count > MAX_REQUESTS) {
                throw new IllegalArgumentException("request count out of range");
            }
            List<Request> requests = new ArrayList<>(count);
            for (int i = 0; i < count; i++) {
                requests.add(new Request(in.readLong(), in.readInt(), in.readInt(), in.readUnsignedByte()));
            }
            return List.copyOf(requests);
        });
    }

    // ------------------------------------------------------------------ levels and pieces

    /** @return the bytes of one level */
    public static byte[] encodeLevel(FarHullLevel level) {
        Objects.requireNonNull(level, "level");
        return write(MAX_LEVEL_BYTES, out -> {
            out.writeDouble(level.origin().x());
            out.writeDouble(level.origin().y());
            out.writeDouble(level.origin().z());
            out.writeFloat(level.cellSize());
            out.writeByte(level.sizeX());
            out.writeByte(level.sizeY());
            out.writeByte(level.sizeZ());
            out.writeByte(level.paletteCount());
            for (int i = 0; i < level.paletteCount(); i++) {
                out.writeInt(level.paletteColour(i));
            }
            out.writeInt(level.quadCount());
            for (int i = 0; i < level.quadCount(); i++) {
                out.writeByte(level.face(i));
                out.writeByte(level.plane(i));
                out.writeByte(level.u0(i));
                out.writeByte(level.v0(i));
                out.writeByte(level.w(i));
                out.writeByte(level.h(i));
                out.writeByte(level.colour(i));
            }
        });
    }

    /**
     * @param number which level the bytes are (the wire carries it beside them)
     * @param data bytes from {@link #encodeLevel}
     * @return the level
     */
    public static FarHullLevel decodeLevel(int number, byte[] data) {
        return read(data, MAX_LEVEL_BYTES, in -> {
            ModelPoint origin = new ModelPoint(finite(in.readDouble()), finite(in.readDouble()),
                    finite(in.readDouble()));
            float cellSize = finite(in.readFloat());
            int sx = in.readUnsignedByte();
            int sy = in.readUnsignedByte();
            int sz = in.readUnsignedByte();
            int colours = in.readUnsignedByte();
            if (colours < 1 || colours > FarHullLevel.MAX_PALETTE) {
                throw new IllegalArgumentException("palette size out of range");
            }
            int[] palette = new int[colours];
            for (int i = 0; i < colours; i++) {
                palette[i] = in.readInt();
            }
            int quads = in.readInt();
            if (quads < 0 || quads > FarHullLevel.MAX_QUADS) {
                throw new IllegalArgumentException("quad count out of range");
            }
            int[] packed = new int[2 * quads];
            for (int i = 0; i < quads; i++) {
                int face = in.readUnsignedByte();
                int plane = in.readUnsignedByte();
                int u0 = in.readUnsignedByte();
                int v0 = in.readUnsignedByte();
                int w = in.readUnsignedByte();
                int h = in.readUnsignedByte();
                int colour = in.readUnsignedByte();
                if (face > 5 || colour > 63) {
                    throw new IllegalArgumentException("quad " + i + " has no face " + face + " or colour " + colour);
                }
                packed[2 * i] = FarHullLevel.packA(face, plane, u0, v0);
                packed[2 * i + 1] = FarHullLevel.packB(w, h, colour);
            }
            return new FarHullLevel(number, origin, cellSize, sx, sy, sz, palette, packed);
        });
    }

    /** One piece of one level as the wire carries it. */
    public record Piece(long id, int incarnation, int revision, int level, int index, int count, int total,
            int offset, byte[] body) {

        public Piece {
            Objects.requireNonNull(body, "body");
            if (level < 0 || level > 2 || count < 1 || count > MAX_PIECES || index < 0 || index >= count
                    || total < 1 || total > MAX_LEVEL_BYTES || offset < 0 || body.length > PIECE_BYTES
                    || offset + body.length > total || body.length == 0) {
                throw new IllegalArgumentException("piece out of range");
            }
        }
    }

    /** @return the pieces a level's bytes are sent in */
    public static List<byte[]> encodePieces(long id, int incarnation, int revision, int level, byte[] body) {
        Objects.requireNonNull(body, "body");
        if (body.length == 0 || body.length > MAX_LEVEL_BYTES) {
            throw new IllegalArgumentException("level bytes out of range");
        }
        int count = (body.length + PIECE_BYTES - 1) / PIECE_BYTES;
        List<byte[]> pieces = new ArrayList<>(count);
        for (int index = 0; index < count; index++) {
            int offset = index * PIECE_BYTES;
            int length = Math.min(PIECE_BYTES, body.length - offset);
            int at = index;
            pieces.add(write(SHAPE_BYTES, out -> {
                out.writeByte(VERSION);
                out.writeLong(id);
                out.writeInt(incarnation);
                out.writeInt(revision);
                out.writeByte(level);
                out.writeShort(at);
                out.writeShort(count);
                out.writeInt(body.length);
                out.writeInt(offset);
                out.write(body, offset, length);
            }));
        }
        return pieces;
    }

    /** @return one piece */
    public static Piece decodePiece(byte[] data) {
        return read(data, SHAPE_BYTES, in -> {
            version(in);
            long id = in.readLong();
            int incarnation = in.readInt();
            int revision = in.readInt();
            int level = in.readUnsignedByte();
            int index = in.readUnsignedShort();
            int count = in.readUnsignedShort();
            int total = in.readInt();
            int offset = in.readInt();
            int length = in.available();
            if (length < 1 || length > PIECE_BYTES) {
                throw new IllegalArgumentException("piece body out of range");
            }
            byte[] body = in.readNBytes(length);
            Piece piece = new Piece(id, incarnation, revision, level, index, count, total, offset, body);
            if (offset != index * PIECE_BYTES || (index < count - 1 && length != PIECE_BYTES)
                    || (index == count - 1 && offset + length != total)) {
                throw new IllegalArgumentException("piece does not fit its level");
            }
            return piece;
        });
    }

    /**
     * Puts the pieces of one level back together. Bounded: it holds at most one level's bytes, refuses a piece that
     * disagrees with the first about the level's size or count, and refuses a piece it already has.
     */
    public static final class Assembler {
        private final byte[] bytes;
        private final boolean[] have;
        private final Piece first;
        private int missing;

        /** @param first the first piece to arrive, whichever it is */
        public Assembler(Piece first) {
            this.first = Objects.requireNonNull(first, "first");
            this.bytes = new byte[first.total()];
            this.have = new boolean[first.count()];
            this.missing = first.count();
            add(first);
        }

        /**
         * @param piece a piece of the same level
         * @return the level's bytes when this piece completed them, else null
         */
        public byte[] add(Piece piece) {
            if (piece.id() != first.id() || piece.incarnation() != first.incarnation()
                    || piece.revision() != first.revision() || piece.level() != first.level()
                    || piece.count() != first.count() || piece.total() != first.total()) {
                throw new MalformedFarHullPayloadException("piece belongs to another level");
            }
            if (have[piece.index()]) {
                throw new MalformedFarHullPayloadException("piece arrived twice");
            }
            have[piece.index()] = true;
            System.arraycopy(piece.body(), 0, bytes, piece.offset(), piece.body().length);
            missing--;
            return missing == 0 ? Arrays.copyOf(bytes, bytes.length) : null;
        }

        public boolean complete() {
            return missing == 0;
        }

        /** @return the level's bytes once every piece has arrived (a level of one piece at its first), else null */
        public byte[] whole() {
            return missing == 0 ? Arrays.copyOf(bytes, bytes.length) : null;
        }
    }

    // ------------------------------------------------------------------ plumbing

    private interface Writer {
        void write(DataOutputStream out) throws IOException;
    }

    private interface Reader<T> {
        T read(DataInputStream in) throws IOException;
    }

    private static byte[] write(int ceiling, Writer writer) {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream(Math.min(ceiling, 4096));
        try (DataOutputStream out = new DataOutputStream(bytes)) {
            writer.write(out);
        } catch (IOException cannotHappen) {
            throw new UncheckedIOException(cannotHappen);
        }
        byte[] encoded = bytes.toByteArray();
        if (encoded.length > ceiling) {
            throw new IllegalArgumentException("message takes " + encoded.length + " bytes, over " + ceiling);
        }
        return encoded;
    }

    private static <T> T read(byte[] data, int ceiling, Reader<T> reader) {
        Objects.requireNonNull(data, "data");
        if (data.length > ceiling) {
            throw new MalformedFarHullPayloadException("message is over its size limit");
        }
        try (DataInputStream in = new DataInputStream(new ByteArrayInputStream(data))) {
            T value = reader.read(in);
            if (in.available() != 0) {
                throw new IllegalArgumentException("trailing bytes");
            }
            return value;
        } catch (IOException | IllegalArgumentException failure) {
            throw new MalformedFarHullPayloadException("far hull message is not decodable: " + failure.getMessage());
        }
    }

    private static void version(DataInputStream in) throws IOException {
        if (in.readUnsignedByte() != VERSION) {
            throw new IllegalArgumentException("unsupported version");
        }
    }

    private static double finite(double value) {
        if (!Double.isFinite(value)) {
            throw new IllegalArgumentException("value is not finite");
        }
        return value;
    }

    private static float finite(float value) {
        if (!Float.isFinite(value)) {
            throw new IllegalArgumentException("value is not finite");
        }
        return value;
    }
}
