package dev.voidcraft.persistence.atmosphere;

import dev.voidcraft.model.atmosphere.AtmosphereShipSnapshot;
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

/**
 * Versioned Voidcraft bytes for one ship's durable breach cells.
 *
 * <p>The outer frame matches identity, components, and shields: 8-byte CRC-32, 4-byte schema
 * version, then the body. Version 1 is one ship key, one cell count, and three ints per cell.
 *
 * <p>There is deliberately no lenient path. A schema this build does not know is refused by name
 * and a checksum failure is refused by name, because the alternative — guessing at cells — would
 * decide which of a ship's rooms are open to space. {@link AtmospherePersister} turns both
 * refusals into a skipped ship whose file is left exactly where it is, so a later build that
 * understands the version can still read it, and the skipped ship rebuilds its topology from
 * authored blocks with no breaches, which is the safe direction to be wrong in: a room reports
 * itself merged with the exterior rather than sealed.
 */
public final class AtmosphereCodec {

    /** The schema version this build writes, and the newest one it will read. */
    static final int CURRENT_VERSION = 1;

    private static final int CHECKSUM_BYTES = Long.BYTES;

    /** Refuses a file claiming more cells than a mega-tier ship could plausibly have breached. */
    static final int MAX_CELLS = 1 << 22;

    /**
     * Encodes one ship's breaches at {@link #CURRENT_VERSION}.
     *
     * @param snapshot the breaches
     * @return framed checksummed bytes
     */
    public byte[] encode(AtmosphereShipSnapshot snapshot) {
        Objects.requireNonNull(snapshot, "snapshot");
        if (snapshot.breaches().size() > MAX_CELLS) {
            // Refusing here rather than on the way back keeps the store from writing a file this
            // same build would then decline to read. Found by independent review.
            throw new IllegalArgumentException(
                    "atmosphere snapshot has " + snapshot.breaches().size()
                            + " breach cells, more than the " + MAX_CELLS + " this schema reads");
        }
        ByteArrayOutputStream body = new ByteArrayOutputStream();
        try (DataOutputStream out = new DataOutputStream(body)) {
            out.writeLong(snapshot.ship().value());
            out.writeInt(snapshot.breaches().size());
            for (BlockCell cell : snapshot.breaches()) {
                out.writeInt(cell.x());
                out.writeInt(cell.y());
                out.writeInt(cell.z());
            }
        } catch (IOException impossible) {
            throw new AssertionError("writing to a ByteArrayOutputStream cannot fail", impossible);
        }
        return frame(CURRENT_VERSION, body.toByteArray());
    }

    /**
     * Decodes bytes previously produced by {@link #encode(AtmosphereShipSnapshot)}.
     *
     * @param data the framed bytes
     * @return the breaches
     */
    public AtmosphereShipSnapshot decode(byte[] data) {
        Objects.requireNonNull(data, "data");
        if (data.length < CHECKSUM_BYTES + Integer.BYTES) {
            throw new CorruptAtmosphereDataException("atmosphere data is truncated");
        }
        byte[] payload = new byte[data.length - CHECKSUM_BYTES];
        System.arraycopy(data, CHECKSUM_BYTES, payload, 0, payload.length);
        long stored;
        try (DataInputStream in = new DataInputStream(new ByteArrayInputStream(data))) {
            stored = in.readLong();
        } catch (IOException failed) {
            throw new CorruptAtmosphereDataException("failed to read atmosphere checksum", failed);
        }
        CRC32 checksum = new CRC32();
        checksum.update(payload);
        if (checksum.getValue() != stored) {
            throw new CorruptAtmosphereDataException("atmosphere data failed its checksum");
        }
        try (DataInputStream in = new DataInputStream(new ByteArrayInputStream(payload))) {
            int version = in.readInt();
            if (version != CURRENT_VERSION) {
                throw new UnsupportedAtmosphereSchemaException(
                        "unsupported atmosphere schema " + version + "; this build reads version "
                                + CURRENT_VERSION);
            }
            ShipKey ship = new ShipKey(in.readLong());
            int count = in.readInt();
            if (count < 0 || count > MAX_CELLS) {
                throw new CorruptAtmosphereDataException(
                        "atmosphere data claims " + count + " breach cells");
            }
            List<BlockCell> cells = new ArrayList<>(Math.min(count, 1024));
            for (int i = 0; i < count; i++) {
                cells.add(new BlockCell(in.readInt(), in.readInt(), in.readInt()));
            }
            if (in.read() != -1) {
                throw new CorruptAtmosphereDataException("atmosphere data has trailing bytes");
            }
            return new AtmosphereShipSnapshot(ship, cells);
        } catch (EOFException truncated) {
            throw new CorruptAtmosphereDataException("atmosphere data is truncated", truncated);
        } catch (IOException failed) {
            throw new CorruptAtmosphereDataException("failed to read atmosphere data", failed);
        } catch (IllegalArgumentException malformed) {
            throw new CorruptAtmosphereDataException("atmosphere data is malformed", malformed);
        }
    }

    private static byte[] frame(int version, byte[] body) {
        ByteArrayOutputStream payloadBytes = new ByteArrayOutputStream();
        try (DataOutputStream payloadOut = new DataOutputStream(payloadBytes)) {
            payloadOut.writeInt(version);
            payloadOut.write(body);
        } catch (IOException impossible) {
            throw new AssertionError("writing to a ByteArrayOutputStream cannot fail", impossible);
        }
        byte[] payload = payloadBytes.toByteArray();
        CRC32 checksum = new CRC32();
        checksum.update(payload);
        ByteArrayOutputStream framed = new ByteArrayOutputStream();
        try (DataOutputStream framedOut = new DataOutputStream(framed)) {
            framedOut.writeLong(checksum.getValue());
            framedOut.write(payload);
        } catch (IOException impossible) {
            throw new AssertionError("writing to a ByteArrayOutputStream cannot fail", impossible);
        }
        return framed.toByteArray();
    }
}
