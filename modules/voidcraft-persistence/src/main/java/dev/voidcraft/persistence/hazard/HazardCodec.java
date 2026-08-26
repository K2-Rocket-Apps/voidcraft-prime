package dev.voidcraft.persistence.hazard;

import dev.voidcraft.model.hazard.HazardKind;
import dev.voidcraft.model.hazard.HazardShipSnapshot;
import dev.voidcraft.model.hazard.HazardState;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.time.TickStamp;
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
import java.util.zip.CRC32;

/** Checksum-framed versioned bytes for bounded retained hazard state. */
public final class HazardCodec {

    static final int VERSION = 1;
    static final int MAX_HAZARDS = 64;
    private static final int MAX_CAUSE_BYTES = 256;

    public byte[] encode(HazardShipSnapshot snapshot) {
        Objects.requireNonNull(snapshot, "snapshot");
        if (snapshot.hazards().size() > MAX_HAZARDS) {
            throw new IllegalArgumentException("hazard snapshot exceeds " + MAX_HAZARDS + " entries");
        }
        ByteArrayOutputStream body = new ByteArrayOutputStream();
        try (DataOutputStream out = new DataOutputStream(body)) {
            out.writeLong(snapshot.ship().value());
            out.writeInt(snapshot.hazards().size());
            for (HazardState hazard : snapshot.hazards()) {
                out.writeByte(hazard.kind().ordinal());
                out.writeInt(hazard.cell().x());
                out.writeInt(hazard.cell().y());
                out.writeInt(hazard.cell().z());
                out.writeDouble(hazard.severity());
                out.writeLong(hazard.changedAt().tick());
            byte[] cause = hazard.causeRef().getBytes(StandardCharsets.UTF_8);
            if (cause.length > MAX_CAUSE_BYTES) {
                throw new IllegalArgumentException("hazard cause exceeds " + MAX_CAUSE_BYTES + " UTF-8 bytes");
            }
                out.writeInt(cause.length);
                out.write(cause);
            }
        } catch (IOException impossible) {
            throw new AssertionError("writing to memory cannot fail", impossible);
        }
        return frame(body.toByteArray());
    }

    public HazardShipSnapshot decode(byte[] bytes) {
        Objects.requireNonNull(bytes, "bytes");
        if (bytes.length < Long.BYTES + Integer.BYTES) {
            throw new CorruptHazardDataException("hazard data is truncated");
        }
        byte[] payload = java.util.Arrays.copyOfRange(bytes, Long.BYTES, bytes.length);
        try (DataInputStream frame = new DataInputStream(new ByteArrayInputStream(bytes))) {
            CRC32 checksum = new CRC32();
            checksum.update(payload);
            if (frame.readLong() != checksum.getValue()) {
                throw new CorruptHazardDataException("hazard data failed its checksum");
            }
        } catch (IOException failed) {
            throw new CorruptHazardDataException("failed to read hazard checksum", failed);
        }
        try (DataInputStream in = new DataInputStream(new ByteArrayInputStream(payload))) {
            int version = in.readInt();
            if (version != VERSION) {
                throw new UnsupportedHazardSchemaException("unsupported hazard schema " + version);
            }
            ShipKey ship = new ShipKey(in.readLong());
            int count = in.readInt();
            if (count < 0 || count > MAX_HAZARDS) {
                throw new CorruptHazardDataException("hazard data claims " + count + " entries");
            }
            List<HazardState> hazards = new ArrayList<>(count);
            for (int index = 0; index < count; index++) {
                int kind = in.readUnsignedByte();
                if (kind >= HazardKind.values().length) {
                    throw new CorruptHazardDataException("hazard data names unknown kind " + kind);
                }
                BlockCell cell = new BlockCell(in.readInt(), in.readInt(), in.readInt());
                double severity = in.readDouble();
                long changedAt = in.readLong();
                int causeLength = in.readInt();
                if (causeLength < 1 || causeLength > MAX_CAUSE_BYTES) {
                    throw new CorruptHazardDataException("hazard data claims cause length " + causeLength);
                }
                byte[] cause = in.readNBytes(causeLength);
                if (cause.length != causeLength) {
                    throw new EOFException("hazard cause is truncated");
                }
                hazards.add(new HazardState(HazardKind.values()[kind], cell, severity,
                        new String(cause, StandardCharsets.UTF_8), new TickStamp(changedAt)));
            }
            if (in.read() != -1) {
                throw new CorruptHazardDataException("hazard data has trailing bytes");
            }
            return new HazardShipSnapshot(ship, hazards);
        } catch (EOFException truncated) {
            throw new CorruptHazardDataException("hazard data is truncated", truncated);
        } catch (IOException failed) {
            throw new CorruptHazardDataException("failed to read hazard data", failed);
        } catch (IllegalArgumentException malformed) {
            throw new CorruptHazardDataException("hazard data is malformed", malformed);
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
