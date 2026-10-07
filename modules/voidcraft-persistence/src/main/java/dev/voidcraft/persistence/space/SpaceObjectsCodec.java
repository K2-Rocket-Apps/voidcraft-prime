package dev.voidcraft.persistence.space;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.util.Objects;

/**
 * Versioned bytes for {@code space-objects.dat} (ADR-0109 D8).
 *
 * <p>The frame is the one {@link SpaceCodec} writes — an 8-byte CRC-32, a 4-byte schema version, then
 * the body — and is reused rather than written a sixth time. Schema 1 is the lattice, the space seed
 * and the pinned generation. A newer schema is refused rather than guessed at, per ADR-0008 D7, and
 * later slices append object state in schema 2 and discoveries in schema 3, each with a migration
 * test.
 */
public final class SpaceObjectsCodec {

    /** The schema this build writes, and the newest it reads. */
    static final int CURRENT_VERSION = 1;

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
        } catch (IOException e) {
            throw new AssertionError("writing to a ByteArrayOutputStream cannot fail", e);
        }
        return SpaceCodec.frame(CURRENT_VERSION, body.toByteArray());
    }

    /**
     * @param data bytes from {@link #encode}
     * @return the snapshot
     * @throws CorruptSpaceDataException when the checksum, length or contents are wrong
     * @throws UnsupportedSpaceSchemaException when the schema is not one this build reads
     */
    public SpaceObjectsSnapshot decode(byte[] data) {
        Objects.requireNonNull(data, "data");
        SpaceCodec.DecodedBody decoded = SpaceCodec.decodeFramed(data);
        if (decoded.version() != CURRENT_VERSION) {
            throw new UnsupportedSpaceSchemaException("unsupported space objects schema " + decoded.version()
                    + ", this build reads " + CURRENT_VERSION);
        }
        try (DataInputStream in = new DataInputStream(new ByteArrayInputStream(decoded.body()))) {
            long span = in.readLong();
            int magnitude = in.readInt();
            long seed = in.readLong();
            int generation = in.readInt();
            if (in.read() != -1) {
                throw new CorruptSpaceDataException("space objects data has trailing bytes");
            }
            return new SpaceObjectsSnapshot(span, magnitude, seed, generation);
        } catch (EOFException truncated) {
            throw new CorruptSpaceDataException("space objects data is truncated", truncated);
        } catch (IOException failed) {
            throw new CorruptSpaceDataException("failed to read space objects data", failed);
        } catch (IllegalArgumentException malformed) {
            throw new CorruptSpaceDataException("space objects data is malformed", malformed);
        }
    }
}
