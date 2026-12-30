package dev.voidcraft.contract.sensor;

import dev.voidcraft.model.sensor.ContactToken;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.ArrayList;
import java.util.BitSet;
import java.util.List;
import java.util.Objects;
import java.util.zip.DataFormatException;
import java.util.zip.Deflater;
import java.util.zip.Inflater;

/**
 * The {@code voidcraft:hull_silhouette} payload (ADR-0134): one contact's shell, strict both ways.
 *
 * <p>Layout: an int version; the contact token (long); the three sizes (unsigned bytes, 1 to 32); a format byte; then
 * the cells. A designated Tactical contact can instead use version 3 (ADR-0134 amendment),
 * a bounded 100-cell grid with a marker count and compressed body. Version 2 inserts a non-empty marker list before
 * the cells. The count (byte) is followed by each
 * previously disclosed cell (three ints) with its normalised mesh point (three floats). Unmarked shells
 * retain the original version 1 encoding. Format {@link #RAW} is the grid's bits, eight to a byte in
 * grid order. Format {@link #RUNS} is the grid in
 * grid order as alternating runs of empty and shell cells, starting with empty, each an unsigned varint; it is what a
 * shell (mostly empty grid) usually is shortest as. The encoder writes whichever is shorter, raw on a tie, and the
 * decoder refuses anything else: one shell has exactly one encoding. A payload over
 * {@link #MAXIMUM_BYTES} is refused at both ends: a 16-cell grid always fits raw, so the sender falls back to it.
 */
public final class HullSilhouetteCodec {

    /** The wire version. */
    public static final int VERSION = 2;
    private static final int DETAIL_VERSION = 3;
    private static final int PACKED = 2;
    private static final int UNMARKED_VERSION = 1;
    private static final int MARKER_BYTES = 3 * Integer.BYTES + 3 * Float.BYTES;
    /** The most bytes one silhouette may take on the wire. */
    public static final int MAXIMUM_BYTES = 2048;
    /** Cells as a bitset. */
    public static final int RAW = 0;
    /** Cells as alternating runs. */
    public static final int RUNS = 1;

    private static final int HEADER_BYTES = 4 + 8 + 3 + 1;

    /**
     * @param silhouette a shell
     * @return its bytes
     * @throws IllegalArgumentException it would be longer than {@link #MAXIMUM_BYTES}
     */
    public byte[] encode(HullSilhouetteProjection silhouette) {
        Objects.requireNonNull(silhouette, "silhouette");
        int cells = silhouette.sizeX() * silhouette.sizeY() * silhouette.sizeZ();
        BitSet shell = silhouette.shell();
        byte[] raw = raw(shell, cells);
        boolean detailed = silhouette.resolution() > 32;
        byte[] runs = detailed ? raw : runs(shell, cells);
        boolean useRuns = runs.length < raw.length;
        byte[] body = detailed ? pack(raw) : useRuns ? runs : raw;
        ByteArrayOutputStream bytes = new ByteArrayOutputStream(HEADER_BYTES + body.length);
        try (DataOutputStream out = new DataOutputStream(bytes)) {
            out.writeInt(detailed ? DETAIL_VERSION : silhouette.markers().isEmpty() ? UNMARKED_VERSION : VERSION);
            out.writeLong(silhouette.contact().value());
            out.writeByte(silhouette.sizeX());
            out.writeByte(silhouette.sizeY());
            out.writeByte(silhouette.sizeZ());
            out.writeByte(detailed ? PACKED : useRuns ? RUNS : RAW);
            if (detailed || !silhouette.markers().isEmpty()) {
                out.writeByte(silhouette.markers().size());
                for (HullSilhouetteProjection.Marker marker : silhouette.markers()) {
                    out.writeInt(marker.cellX());
                    out.writeInt(marker.cellY());
                    out.writeInt(marker.cellZ());
                    out.writeFloat(marker.x());
                    out.writeFloat(marker.y());
                    out.writeFloat(marker.z());
                }
            }
            out.write(body);
        } catch (IOException cannotHappen) {
            throw new UncheckedIOException(cannotHappen);
        }
        byte[] encoded = bytes.toByteArray();
        if (encoded.length > MAXIMUM_BYTES) {
            throw new IllegalArgumentException("silhouette takes " + encoded.length + " bytes, over " + MAXIMUM_BYTES);
        }
        return encoded;
    }

    /**
     * @param silhouette a shell
     * @return whether {@link #encode} takes it
     */
    public boolean fits(HullSilhouetteProjection silhouette) {
        int cells = silhouette.sizeX() * silhouette.sizeY() * silhouette.sizeZ();
        BitSet shell = silhouette.shell();
        int body = silhouette.resolution() > 32 ? pack(raw(shell, cells)).length
                : Math.min(raw(shell, cells).length, runs(shell, cells).length);
        int markers = silhouette.markers().isEmpty() && silhouette.resolution() <= 32
                ? 0 : 1 + silhouette.markers().size() * MARKER_BYTES;
        return HEADER_BYTES + body + markers <= MAXIMUM_BYTES;
    }

    /**
     * @param data bytes from {@link #encode}
     * @return the shell
     * @throws MalformedContactPayloadException the bytes are not a valid silhouette
     */
    public HullSilhouetteProjection decode(byte[] data) {
        Objects.requireNonNull(data, "data");
        if (data.length > MAXIMUM_BYTES) {
            throw new MalformedContactPayloadException("silhouette of " + data.length + " bytes is over the limit");
        }
        try (DataInputStream in = new DataInputStream(new ByteArrayInputStream(data))) {
            int version = in.readInt();
            if (version != VERSION && version != UNMARKED_VERSION && version != DETAIL_VERSION) {
                throw new IllegalArgumentException("unsupported silhouette version " + version);
            }
            ContactToken contact = new ContactToken(in.readLong());
            int sizeX = in.readUnsignedByte();
            int sizeY = in.readUnsignedByte();
            int sizeZ = in.readUnsignedByte();
            HullSilhouetteProjection.requireGrid(sizeX, sizeY, sizeZ);
            boolean detailed = Math.max(sizeX, Math.max(sizeY, sizeZ)) > 32;
            if (detailed != (version == DETAIL_VERSION)) {
                throw new IllegalArgumentException("version does not match exterior grid");
            }
            int cells = sizeX * sizeY * sizeZ;
            int format = in.readUnsignedByte();
            List<HullSilhouetteProjection.Marker> markers = new ArrayList<>();
            if (detailed != (format == PACKED)) {
                throw new IllegalArgumentException("invalid exterior format");
            }
            if (version == VERSION || detailed) {
                int count = in.readUnsignedByte();
                if ((!detailed && count == 0) || count > HullSilhouetteProjection.MAX_MARKERS) {
                    throw new IllegalArgumentException("invalid shell marker count");
                }
                for (int i = 0; i < count; i++) {
                    markers.add(new HullSilhouetteProjection.Marker(in.readInt(), in.readInt(), in.readInt(),
                            in.readFloat(), in.readFloat(), in.readFloat()));
                }
            }
            BitSet shell = switch (format) {
                case PACKED -> unpack(in.readAllBytes(), cells);
                case RAW -> readRaw(in, cells);
                case RUNS -> readRuns(in, cells);
                default -> throw new IllegalArgumentException("unknown silhouette format " + format);
            };
            if (in.available() != 0) {
                throw new IllegalArgumentException("trailing bytes after the silhouette");
            }
            HullSilhouetteProjection silhouette =
                    new HullSilhouetteProjection(contact, sizeX, sizeY, sizeZ, shell, markers);
            // Canonical: one shell has one encoding. A longer varint, or the longer of the two formats, is refused.
            if (!detailed && !java.util.Arrays.equals(encode(silhouette), data)) {
                throw new IllegalArgumentException("silhouette is not in its canonical encoding");
            }
            return silhouette;
        } catch (IOException | IllegalArgumentException failure) {
            throw new MalformedContactPayloadException("silhouette is not decodable: " + failure.getMessage());
        }
    }

    // v3 is a single zlib stream of the exterior bitset. The declared grid bounds output to 20 kB.
    private static byte[] pack(byte[] raw) {
        Deflater deflater = new Deflater(Deflater.BEST_SPEED);
        try {
            deflater.setInput(raw);
            deflater.finish();
            byte[] packed = new byte[MAXIMUM_BYTES + 1];
            int length = deflater.deflate(packed);
            return deflater.finished() ? java.util.Arrays.copyOf(packed, length) : packed;
        } finally {
            deflater.end();
        }
    }

    private static BitSet unpack(byte[] packed, int cells) {
        Inflater inflater = new Inflater();
        try {
            inflater.setInput(packed);
            int length = (cells + 7) / 8;
            byte[] bytes = new byte[length + 1];
            if (inflater.inflate(bytes) != length || !inflater.finished() || inflater.getRemaining() != 0) {
                throw new IllegalArgumentException("invalid tactical exterior length");
            }
            return BitSet.valueOf(bytes);
        } catch (DataFormatException invalid) {
            throw new IllegalArgumentException("invalid tactical exterior data", invalid);
        } finally {
            inflater.end();
        }
    }

    private static byte[] raw(BitSet shell, int cells) {
        byte[] out = new byte[(cells + 7) / 8];
        for (int bit = shell.nextSetBit(0); bit >= 0; bit = shell.nextSetBit(bit + 1)) {
            out[bit >>> 3] |= (byte) (1 << (bit & 7));
        }
        return out;
    }

    private static byte[] runs(BitSet shell, int cells) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        int at = 0;
        boolean set = false;
        while (at < cells) {
            int next = set ? shell.nextClearBit(at) : shell.nextSetBit(at);
            if (next < 0 || next > cells) {
                next = cells;
            }
            writeVarint(out, next - at);
            at = next;
            set = !set;
        }
        return out.toByteArray();
    }

    private static BitSet readRaw(DataInputStream in, int cells) throws IOException {
        byte[] bytes = in.readNBytes((cells + 7) / 8);
        if (bytes.length != (cells + 7) / 8) {
            throw new IllegalArgumentException("raw silhouette is short");
        }
        BitSet shell = new BitSet(cells);
        for (int bit = 0; bit < bytes.length * 8; bit++) {
            if ((bytes[bit >>> 3] & (1 << (bit & 7))) != 0) {
                if (bit >= cells) {
                    throw new IllegalArgumentException("raw silhouette sets a bit past the grid");
                }
                shell.set(bit);
            }
        }
        return shell;
    }

    private static BitSet readRuns(DataInputStream in, int cells) throws IOException {
        BitSet shell = new BitSet(cells);
        int at = 0;
        boolean set = false;
        while (at < cells) {
            int run = readVarint(in);
            if (run > cells - at || (run == 0 && at > 0)) {
                // Only the first run (empty cells before the first shell cell) may be zero long.
                throw new IllegalArgumentException("silhouette run out of range");
            }
            if (set) {
                shell.set(at, at + run);
            }
            at += run;
            set = !set;
        }
        return shell;
    }

    private static void writeVarint(ByteArrayOutputStream out, int value) {
        int rest = value;
        while ((rest & ~0x7F) != 0) {
            out.write((rest & 0x7F) | 0x80);
            rest >>>= 7;
        }
        out.write(rest);
    }

    private static int readVarint(DataInputStream in) throws IOException {
        int value = 0;
        for (int shift = 0; shift < 21; shift += 7) {
            int b = in.readUnsignedByte();
            value |= (b & 0x7F) << shift;
            if ((b & 0x80) == 0) {
                return value;
            }
        }
        throw new IllegalArgumentException("silhouette run is too long");
    }
}
