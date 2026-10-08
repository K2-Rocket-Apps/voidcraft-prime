package dev.voidcraft.persistence.crew;

import dev.voidcraft.model.crew.CrewIdentities;
import dev.voidcraft.model.crew.CrewShipSnapshot;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.util.Arrays;
import java.util.Objects;
import java.util.zip.CRC32;

/**
 * Checksum-framed, versioned bytes for one ship's crew and task board, and for the framework's identity marks
 * (ADR-0112 D10).
 *
 * <p>Frame: a CRC32 of everything after it, the schema version, then the record written by {@link RecordCodec} in
 * its declared component order, with no field count or tag. Version 1 is exactly the shape of the crew model
 * records at the time of writing; a change to any of them is a change to this format, which
 * {@code CrewCodecTest.formatIsPinned} makes impossible to miss. A new enum constant or sealed variant is additive
 * and old files still read; a record component added, changed, removed or reordered is not — an old file would
 * be read with the next value's bytes — and must bump {@link #VERSION}, with a reader for the version before it.
 *
 * <p>A file this runtime cannot read — a later version, a failed checksum, a value its record refuses — is
 * reported, never half-applied.
 */
public final class CrewCodec {

    /** The schema this runtime writes and reads. */
    public static final int VERSION = 1;

    /**
     * Encodes one ship's crew state.
     *
     * @param snapshot the state
     * @return its bytes
     */
    public byte[] encode(CrewShipSnapshot snapshot) {
        return frame(Objects.requireNonNull(snapshot, "snapshot"), CrewShipSnapshot.class);
    }

    /**
     * Decodes one complete, checksum-valid crew file.
     *
     * @param bytes the file
     * @return the state it holds
     * @throws CorruptCrewDataException when it is truncated, fails its checksum or holds an invalid value
     * @throws UnsupportedCrewSchemaException when it was written by a schema this runtime does not know
     */
    public CrewShipSnapshot decode(byte[] bytes) {
        return unframe(bytes, CrewShipSnapshot.class);
    }

    /**
     * @param identities the identity marks
     * @return their bytes
     */
    public byte[] encodeIdentities(CrewIdentities identities) {
        return frame(Objects.requireNonNull(identities, "identities"), CrewIdentities.class);
    }

    /**
     * @param bytes an identity file
     * @return the marks it holds
     * @throws CorruptCrewDataException when it is truncated, fails its checksum or holds an invalid value
     * @throws UnsupportedCrewSchemaException when it was written by a schema this runtime does not know
     */
    public CrewIdentities decodeIdentities(byte[] bytes) {
        return unframe(bytes, CrewIdentities.class);
    }

    private static <T extends Record> byte[] frame(T value, Class<T> type) {
        ByteArrayOutputStream payload = new ByteArrayOutputStream();
        try (DataOutputStream out = new DataOutputStream(payload)) {
            out.writeInt(VERSION);
            RecordCodec.write(out, value, type);
        } catch (IOException impossible) {
            throw new AssertionError("writing to memory cannot fail", impossible);
        }
        byte[] bytes = payload.toByteArray();
        CRC32 checksum = new CRC32();
        checksum.update(bytes);
        ByteArrayOutputStream framed = new ByteArrayOutputStream(bytes.length + Long.BYTES);
        try (DataOutputStream out = new DataOutputStream(framed)) {
            out.writeLong(checksum.getValue());
            out.write(bytes);
        } catch (IOException impossible) {
            throw new AssertionError("writing to memory cannot fail", impossible);
        }
        return framed.toByteArray();
    }

    private static <T extends Record> T unframe(byte[] bytes, Class<T> type) {
        Objects.requireNonNull(bytes, "bytes");
        if (bytes.length < Long.BYTES + Integer.BYTES) {
            throw new CorruptCrewDataException("crew data is truncated");
        }
        byte[] payload = Arrays.copyOfRange(bytes, Long.BYTES, bytes.length);
        long stored;
        try (DataInputStream in = new DataInputStream(new ByteArrayInputStream(bytes))) {
            stored = in.readLong();
        } catch (IOException impossible) {
            throw new AssertionError("reading from memory cannot fail", impossible);
        }
        CRC32 checksum = new CRC32();
        checksum.update(payload);
        if (checksum.getValue() != stored) {
            throw new CorruptCrewDataException("crew data fails its checksum");
        }
        try (DataInputStream in = new DataInputStream(new ByteArrayInputStream(payload))) {
            int version = in.readInt();
            if (version != VERSION) {
                throw new UnsupportedCrewSchemaException("unsupported crew schema " + version);
            }
            T value = type.cast(RecordCodec.read(in, type));
            if (in.read() != -1) {
                throw new CorruptCrewDataException("crew data has trailing bytes");
            }
            return value;
        } catch (EOFException truncated) {
            throw new CorruptCrewDataException("crew data ends early", truncated);
        } catch (IOException impossible) {
            throw new AssertionError("reading from memory cannot fail", impossible);
        }
    }
}
