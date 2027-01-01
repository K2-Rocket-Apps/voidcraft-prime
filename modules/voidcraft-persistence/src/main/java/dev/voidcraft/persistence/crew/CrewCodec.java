package dev.voidcraft.persistence.crew;

import dev.voidcraft.model.crew.CrewIdentities;
import dev.voidcraft.model.crew.CrewShipSnapshot;
import dev.voidcraft.model.crew.CrewTask;
import dev.voidcraft.model.crew.CrewWork;
import dev.voidcraft.model.station.CommandDisposition;
import dev.voidcraft.model.station.CommandDomain;
import dev.voidcraft.model.station.StationCommandKind;
import dev.voidcraft.model.station.StationCommandKinds;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.zip.CRC32;

/**
 * Checksum-framed, versioned bytes for one ship's crew and task board, and for the framework's identity marks
 * (ADR-0112 D10).
 *
 * <p>Frame: a CRC32 of everything after it, the schema version, then the record written by {@link RecordCodec} in
 * its declared component order, with no field count or tag. Version 2 adds independent angular damping, linear
 * damping and weight support to Helm assist flags. Version 1 remains readable with its four original assist
 * flags preserved and the three new flags false. Version 3 adds explicit Helm handling; both older versions
 * default that field to LEGACY and retain their exact original response. Version 4 stores a full aim in a
 * target order. Versions 1 through 3 stored an optional index that means a subsystem when present and the
 * hull centre otherwise. A change to any reachable record is a change to this format, which
 * {@code CrewCodecTest.formatIsPinned} makes impossible to miss. Identity marks are a second frame
 * ({@link #IDENTITIES_VERSION}), pinned on their own. A new enum constant or sealed variant is additive and old
 * files still read; a record component added, changed, removed or reordered is not — an old file would be read
 * with the next value's bytes — and must bump {@link #VERSION} or {@link #IDENTITIES_VERSION} for that file, with
 * a reader for the version before it.
 *
 * <p>A file this runtime cannot read — a later version, a failed checksum, a value its record refuses — is
 * reported, never half-applied.
 */
public final class CrewCodec {

    private static final Map<StationCommandKind, StationCommandKind> LEGACY_COMMAND_KINDS = Map.of(
            new StationCommandKind("voidcraft", "tractor.set_mode", CommandDomain.WEAPONS,
                    CommandDisposition.DESIRED_STATE), StationCommandKinds.TRACTOR_SET_MODE,
            new StationCommandKind("voidcraft", "tractor.set_strength", CommandDomain.WEAPONS,
                    CommandDisposition.ACTION), StationCommandKinds.TRACTOR_SET_STRENGTH,
            new StationCommandKind("voidcraft", "tractor.set_length", CommandDomain.WEAPONS,
                    CommandDisposition.ACTION), StationCommandKinds.TRACTOR_SET_LENGTH);

    /** The schema this runtime writes for a ship's roster and board; versions 1 through 3 remain readable. */
    public static final int VERSION = 4;

    /**
     * The schema of {@code identities.dat}. Independent of {@link #VERSION} so a snapshot bump cannot refuse the
     * high-water file and then overwrite it.
     */
    public static final int IDENTITIES_VERSION = 1;

    /**
     * Encodes one ship's crew state.
     *
     * @param snapshot the state
     * @return its bytes
     */
    public byte[] encode(CrewShipSnapshot snapshot) {
        return frame(Objects.requireNonNull(snapshot, "snapshot"), CrewShipSnapshot.class, VERSION);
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
        return migrateLegacyTractorCommandDomains(unframe(bytes, CrewShipSnapshot.class, VERSION));
    }

    private static CrewShipSnapshot migrateLegacyTractorCommandDomains(CrewShipSnapshot snapshot) {
        List<CrewTask> tasks = snapshot.tasks().stream().map(CrewCodec::migrateLegacyTractorCommandDomain).toList();
        return tasks.equals(snapshot.tasks()) ? snapshot
                : new CrewShipSnapshot(
                        snapshot.ship(), snapshot.revision(), snapshot.savedTick(), snapshot.actors(), tasks);
    }

    private static CrewTask migrateLegacyTractorCommandDomain(CrewTask task) {
        if (!(task.work() instanceof CrewWork.StationOrder order)) {
            return task;
        }
        StationCommandKind currentKind = LEGACY_COMMAND_KINDS.get(order.kind());
        if (currentKind == null) {
            return task;
        }
        CrewWork.StationOrder migrated = new CrewWork.StationOrder(currentKind, order.target(), order.payload());
        return task.reported(migrated, task.priority(), task.location(), task.reachability(), task.sourceVersion());
    }

    /**
     * @param identities the identity marks
     * @return their bytes
     */
    public byte[] encodeIdentities(CrewIdentities identities) {
        return frame(Objects.requireNonNull(identities, "identities"), CrewIdentities.class, IDENTITIES_VERSION);
    }

    /**
     * @param bytes an identity file
     * @return the marks it holds
     * @throws CorruptCrewDataException when it is truncated, fails its checksum or holds an invalid value
     * @throws UnsupportedCrewSchemaException when it was written by a schema this runtime does not know
     */
    public CrewIdentities decodeIdentities(byte[] bytes) {
        return unframe(bytes, CrewIdentities.class, IDENTITIES_VERSION);
    }

    private static <T extends Record> byte[] frame(T value, Class<T> type, int version) {
        ByteArrayOutputStream payload = new ByteArrayOutputStream();
        try (DataOutputStream out = new DataOutputStream(payload)) {
            out.writeInt(version);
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

    private static <T extends Record> T unframe(byte[] bytes, Class<T> type, int expectedVersion) {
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
            boolean legacySnapshot = type == CrewShipSnapshot.class && version >= 1 && version <= 3;
            if (version != expectedVersion && !legacySnapshot) {
                throw new UnsupportedCrewSchemaException("unsupported crew schema " + version);
            }
            T value = type.cast(legacySnapshot
                    ? RecordCodec.readLegacySnapshot(in, version) : RecordCodec.read(in, type));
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
