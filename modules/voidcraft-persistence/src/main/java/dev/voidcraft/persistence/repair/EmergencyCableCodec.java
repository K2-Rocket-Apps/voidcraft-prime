package dev.voidcraft.persistence.repair;

import dev.voidcraft.model.repair.EmergencyCablePersistEntry;
import dev.voidcraft.model.repair.EmergencyCableShipSnapshot;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.zip.CRC32;

/** Checksum-framed versioned bytes for bounded emergency-cable lifetime state. */
public final class EmergencyCableCodec {

    static final int VERSION = 1;
    static final int MAX_CABLES = 512;

    /** Encodes one ship's remaining temporary-cable durations. */
    public byte[] encode(EmergencyCableShipSnapshot snapshot) {
        Objects.requireNonNull(snapshot, "snapshot");
        if (snapshot.cables().size() > MAX_CABLES) {
            throw new IllegalArgumentException("emergency cable snapshot exceeds " + MAX_CABLES + " entries");
        }
        ByteArrayOutputStream body = new ByteArrayOutputStream();
        try (DataOutputStream out = new DataOutputStream(body)) {
            out.writeLong(snapshot.ship().value());
            out.writeInt(snapshot.cables().size());
            for (EmergencyCablePersistEntry cable : snapshot.cables()) {
                out.writeInt(cable.cell().x());
                out.writeInt(cable.cell().y());
                out.writeInt(cable.cell().z());
                out.writeLong(cable.remainingTicks());
            }
        } catch (IOException impossible) {
            throw new AssertionError("writing to memory cannot fail", impossible);
        }
        return frame(body.toByteArray());
    }

    /** Decodes one complete and checksum-valid temporary-cable snapshot. */
    public EmergencyCableShipSnapshot decode(byte[] bytes) {
        Objects.requireNonNull(bytes, "bytes");
        if (bytes.length < Long.BYTES + Integer.BYTES) {
            throw new CorruptEmergencyCableDataException("emergency cable data is truncated");
        }
        byte[] payload = java.util.Arrays.copyOfRange(bytes, Long.BYTES, bytes.length);
        try (DataInputStream frame = new DataInputStream(new ByteArrayInputStream(bytes))) {
            CRC32 checksum = new CRC32();
            checksum.update(payload);
            if (frame.readLong() != checksum.getValue()) {
                throw new CorruptEmergencyCableDataException("emergency cable data failed its checksum");
            }
        } catch (IOException failed) {
            throw new CorruptEmergencyCableDataException("failed to read emergency cable checksum", failed);
        }
        try (DataInputStream in = new DataInputStream(new ByteArrayInputStream(payload))) {
            int version = in.readInt();
            if (version != VERSION) {
                throw new UnsupportedEmergencyCableSchemaException(
                        "unsupported emergency cable schema " + version);
            }
            ShipKey ship = new ShipKey(in.readLong());
            int count = in.readInt();
            if (count < 0 || count > MAX_CABLES) {
                throw new CorruptEmergencyCableDataException("emergency cable data claims " + count + " entries");
            }
            List<EmergencyCablePersistEntry> cables = new ArrayList<>(count);
            for (int index = 0; index < count; index++) {
                BlockCell cell = new BlockCell(in.readInt(), in.readInt(), in.readInt());
                cables.add(new EmergencyCablePersistEntry(cell, in.readLong()));
            }
            if (in.read() != -1) {
                throw new CorruptEmergencyCableDataException("emergency cable data has trailing bytes");
            }
            return new EmergencyCableShipSnapshot(ship, cables);
        } catch (EOFException truncated) {
            throw new CorruptEmergencyCableDataException("emergency cable data is truncated", truncated);
        } catch (IOException failed) {
            throw new CorruptEmergencyCableDataException("failed to read emergency cable data", failed);
        } catch (IllegalArgumentException malformed) {
            throw new CorruptEmergencyCableDataException("emergency cable data is malformed", malformed);
        }
    }

    private static byte[] frame(byte[] body) {
        ByteArrayOutputStream payload = new ByteArrayOutputStream();
        try (DataOutputStream out = new DataOutputStream(payload)) {
            out.writeInt(VERSION);
            out.write(body);
        } catch (IOException impossible) {
            throw new AssertionError("writing to memory cannot fail", impossible);
        }
        CRC32 checksum = new CRC32();
        byte[] bytes = payload.toByteArray();
        checksum.update(bytes);
        ByteArrayOutputStream framed = new ByteArrayOutputStream();
        try (DataOutputStream out = new DataOutputStream(framed)) {
            out.writeLong(checksum.getValue());
            out.write(bytes);
        } catch (IOException impossible) {
            throw new AssertionError("writing to memory cannot fail", impossible);
        }
        return framed.toByteArray();
    }
}
