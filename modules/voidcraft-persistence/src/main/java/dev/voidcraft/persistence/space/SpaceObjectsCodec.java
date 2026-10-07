package dev.voidcraft.persistence.space;

import dev.voidcraft.model.celestial.CelestialKey;
import dev.voidcraft.model.content.ContentLimits;
import dev.voidcraft.model.content.ObjectState;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * Versioned bytes for {@code space-objects.dat} (ADR-0109 D8).
 *
 * <p>The frame is the one {@link SpaceCodec} writes — an 8-byte CRC-32, a 4-byte schema version, then
 * the body — and is reused rather than written a sixth time. <b>Schema 1</b> is the lattice, the space seed
 * and the pinned generation. <b>Schema 2</b> appends the object state: a count, then per record the key's
 * namespace and path (each a 2-byte length and ASCII), a flags byte (bit 0 realized, bit 1 modified), the
 * radius and the seed (8 bytes each) and the centre block (three ints). This build writes schema 2 and reads
 * 1 and 2: a schema 1 file migrates by having no states, which is what it always meant, and its next
 * write is schema 2. A newer schema is refused rather than guessed at, per ADR-0008 D7, and slice 3 appends
 * discoveries and vessel bindings in schema 3 with a migration test of its own.
 */
public final class SpaceObjectsCodec {

    /** The schema this build writes, and the newest it reads. */
    static final int CURRENT_VERSION = 2;

    private static final int REALIZED = 1;
    private static final int MODIFIED = 2;

    /**
     * @param snapshot what to write
     * @return framed, checksummed bytes at {@link #CURRENT_VERSION}
     */
    public byte[] encode(SpaceObjectsSnapshot snapshot) {
        Objects.requireNonNull(snapshot, "snapshot");
        ByteArrayOutputStream body = new ByteArrayOutputStream();
        try (DataOutputStream out = new DataOutputStream(body)) {
            out.writeLong(snapshot.layoutSpanMetres());
            out.writeInt(snapshot.layoutMaxIndexMagnitude());
            out.writeLong(snapshot.spaceSeed());
            out.writeInt(snapshot.generation());
            out.writeInt(snapshot.states().size());
            for (ObjectState state : snapshot.states()) {
                writePart(out, state.key().namespace());
                writePart(out, state.key().path());
                out.writeByte((state.realized() ? REALIZED : 0) | (state.modified() ? MODIFIED : 0));
                out.writeLong(state.radiusMetres());
                out.writeLong(state.seed());
                out.writeInt(state.centreX());
                out.writeInt(state.centreY());
                out.writeInt(state.centreZ());
            }
        } catch (IOException e) {
            throw new AssertionError("writing to a ByteArrayOutputStream cannot fail", e);
        }
        return SpaceCodec.frame(CURRENT_VERSION, body.toByteArray());
    }

    /**
     * @param data bytes from {@link #encode}, or a schema 1 file
     * @return the snapshot
     * @throws CorruptSpaceDataException when the checksum, length or contents are wrong
     * @throws UnsupportedSpaceSchemaException when the schema is not one this build reads
     */
    public SpaceObjectsSnapshot decode(byte[] data) {
        Objects.requireNonNull(data, "data");
        SpaceCodec.DecodedBody decoded = SpaceCodec.decodeFramed(data);
        if (decoded.version() < 1 || decoded.version() > CURRENT_VERSION) {
            throw new UnsupportedSpaceSchemaException("unsupported space objects schema " + decoded.version()
                    + ", this build reads 1 to " + CURRENT_VERSION);
        }
        try (DataInputStream in = new DataInputStream(new ByteArrayInputStream(decoded.body()))) {
            long span = in.readLong();
            int magnitude = in.readInt();
            long seed = in.readLong();
            int generation = in.readInt();
            List<ObjectState> states = decoded.version() >= 2 ? readStates(in) : List.of();
            if (in.read() != -1) {
                throw new CorruptSpaceDataException("space objects data has trailing bytes");
            }
            return new SpaceObjectsSnapshot(span, magnitude, seed, generation, states);
        } catch (EOFException truncated) {
            throw new CorruptSpaceDataException("space objects data is truncated", truncated);
        } catch (IOException failed) {
            throw new CorruptSpaceDataException("failed to read space objects data", failed);
        } catch (IllegalArgumentException malformed) {
            throw new CorruptSpaceDataException("space objects data is malformed", malformed);
        }
    }

    private static List<ObjectState> readStates(DataInputStream in) throws IOException {
        int count = in.readInt();
        if (count < 0 || count > ContentLimits.CEILING_DURABLE_STATE_RECORDS) {
            throw new CorruptSpaceDataException("space objects data claims " + count + " records, past the ceiling of "
                    + ContentLimits.CEILING_DURABLE_STATE_RECORDS);
        }
        List<ObjectState> states = new ArrayList<>(Math.min(count, 4_096));
        for (int i = 0; i < count; i++) {
            CelestialKey key = new CelestialKey(readPart(in), readPart(in));
            int flags = in.readUnsignedByte();
            if ((flags & ~(REALIZED | MODIFIED)) != 0) {
                throw new CorruptSpaceDataException("space objects data has unknown flags " + flags);
            }
            long radius = in.readLong();
            long seed = in.readLong();
            int x = in.readInt();
            int y = in.readInt();
            int z = in.readInt();
            states.add(new ObjectState(key, (flags & REALIZED) != 0, (flags & MODIFIED) != 0, radius, seed, x, y, z));
        }
        return states;
    }

    private static void writePart(DataOutputStream out, String part) throws IOException {
        byte[] ascii = part.getBytes(StandardCharsets.US_ASCII);
        out.writeShort(ascii.length);
        out.write(ascii);
    }

    private static String readPart(DataInputStream in) throws IOException {
        int length = in.readUnsignedShort();
        if (length > CelestialKey.MAX_REPLICABLE_PART_CHARS) {
            throw new CorruptSpaceDataException("space objects data has a key part of " + length + " characters");
        }
        byte[] ascii = in.readNBytes(length);
        if (ascii.length != length) {
            throw new EOFException();
        }
        return new String(ascii, StandardCharsets.US_ASCII);
    }
}
