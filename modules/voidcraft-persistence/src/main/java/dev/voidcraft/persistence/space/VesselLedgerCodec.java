package dev.voidcraft.persistence.space;

import dev.voidcraft.model.celestial.CelestialKey;
import dev.voidcraft.model.content.VesselLedgerRecord;
import dev.voidcraft.model.content.VesselLedgerSnapshot;
import dev.voidcraft.model.content.VesselRecordState;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * Versioned bytes for {@code space-vessels.dat} (ADR-0111 D6): the frame {@link SpaceCodec} writes, then a count and
 * one fixed-shape record per vessel revision. A newer schema is refused rather than guessed at.
 *
 * <p><b>The state is written by ordinal, so {@code VesselRecordState} is append-only.</b>
 */
public final class VesselLedgerCodec {

    /** The schema this build writes, and the newest it reads. */
    static final int CURRENT_VERSION = 1;

    /**
     * @param snapshot what to write
     * @return framed, checksummed bytes at {@link #CURRENT_VERSION}
     */
    public byte[] encode(VesselLedgerSnapshot snapshot) {
        Objects.requireNonNull(snapshot, "snapshot");
        ByteArrayOutputStream body = new ByteArrayOutputStream();
        try (DataOutputStream out = new DataOutputStream(body)) {
            out.writeInt(snapshot.records().size());
            for (VesselLedgerRecord record : snapshot.records()) {
                out.writeUTF(record.key().namespace());
                out.writeUTF(record.key().path());
                out.writeInt(record.revision());
                out.writeByte(record.state().ordinal());
                out.writeLong(record.specFingerprint());
                out.writeLong(record.stateTick());
            }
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
    public VesselLedgerSnapshot decode(byte[] data) {
        Objects.requireNonNull(data, "data");
        SpaceCodec.DecodedBody decoded = SpaceCodec.decodeFramed(data);
        if (decoded.version() != CURRENT_VERSION) {
            throw new UnsupportedSpaceSchemaException("unsupported vessel ledger schema " + decoded.version()
                    + ", this build reads " + CURRENT_VERSION);
        }
        try (DataInputStream in = new DataInputStream(new ByteArrayInputStream(decoded.body()))) {
            int count = in.readInt();
            if (count < 0 || count > VesselLedgerSnapshot.MAX_RECORDS) {
                throw new CorruptSpaceDataException("vessel ledger declares " + count + " records");
            }
            List<VesselLedgerRecord> records = new ArrayList<>(count);
            VesselRecordState[] states = VesselRecordState.values();
            for (int i = 0; i < count; i++) {
                CelestialKey key = new CelestialKey(in.readUTF(), in.readUTF());
                int revision = in.readInt();
                int ordinal = in.readUnsignedByte();
                if (ordinal >= states.length) {
                    throw new CorruptSpaceDataException("vessel ledger has state " + ordinal);
                }
                records.add(new VesselLedgerRecord(key, revision, states[ordinal], in.readLong(), in.readLong()));
            }
            if (in.read() != -1) {
                throw new CorruptSpaceDataException("vessel ledger has trailing bytes");
            }
            return new VesselLedgerSnapshot(records);
        } catch (EOFException truncated) {
            throw new CorruptSpaceDataException("vessel ledger is truncated", truncated);
        } catch (IOException failed) {
            throw new CorruptSpaceDataException("failed to read the vessel ledger", failed);
        } catch (IllegalArgumentException malformed) {
            throw new CorruptSpaceDataException("vessel ledger is malformed", malformed);
        }
    }
}
