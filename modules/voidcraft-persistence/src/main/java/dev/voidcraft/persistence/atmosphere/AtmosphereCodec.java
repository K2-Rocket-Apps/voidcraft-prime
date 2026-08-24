package dev.voidcraft.persistence.atmosphere;

import dev.voidcraft.model.atmosphere.AtmosphereShipSnapshot;
import dev.voidcraft.model.atmosphere.CompartmentAtmosphere;
import dev.voidcraft.model.atmosphere.CompartmentGasRecord;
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
 * Versioned Voidcraft bytes for the two pieces of atmosphere state nothing can reconstruct: one
 * ship's durable breach cells, and its compartment gas.
 *
 * <p>The outer frame matches identity, components, and shields: 8-byte CRC-32, 4-byte schema
 * version, then the body. Version 1 is one ship key, one cell count, and three ints per cell.
 * Version 2 appends a gas section — one record count, then anchor cell, volume, and the two molar
 * amounts per compartment (ADR-0034 D6).
 *
 * <p><b>Version 1 is still read.</b> It is the one place this codec is lenient, and the leniency is
 * exact rather than best-effort: a schema-1 file genuinely said "these breaches, and nothing about
 * gas", so it decodes to those breaches and an empty gas list, and the ship's rooms are seeded at
 * the nominal atmosphere by {@code CompartmentAtmosphereSystem} exactly as a freshly discovered
 * ship's are. Nothing is guessed, because there is nothing to guess at. The next save rewrites the
 * file at version 2.
 *
 * <p>Everything else has deliberately no lenient path. A schema this build does not know is refused
 * by name, a checksum failure is refused by name, and a gas record holding a value no in-memory
 * record could hold — a negative amount, a NaN, a zero volume — is refused as corrupt rather than
 * clamped, because the alternative would decide which of a ship's rooms are breathable.
 * {@link AtmospherePersister} turns every refusal into a skipped ship whose file is left exactly
 * where it is, so a later build that understands the version can still read it, and the skipped
 * ship rebuilds from authored blocks with no breaches and nominal air — the safe direction to be
 * wrong in, because a room reports itself merged with the exterior rather than sealed.
 */
public final class AtmosphereCodec {

    /** The schema version this build writes, and the newest one it will read. */
    static final int CURRENT_VERSION = 2;

    /** The oldest schema this build still reads. */
    static final int OLDEST_READABLE_VERSION = 1;

    /** The schema at which the gas section first appears. */
    private static final int FIRST_GAS_VERSION = 2;

    private static final int CHECKSUM_BYTES = Long.BYTES;

    /** Refuses a file claiming more cells than a mega-tier ship could plausibly have breached. */
    static final int MAX_CELLS = 1 << 22;

    /**
     * Refuses a file claiming more compartments than a mega-tier ship has.
     *
     * <p>ADR-0003 puts a mega ship at 1,200 compartments and the largest tier at 1,920, so this is
     * two orders of magnitude of headroom over anything the scale tiers describe while still being
     * small enough that a corrupt length cannot ask for a gigabyte of records.
     */
    static final int MAX_COMPARTMENTS = 1 << 18;

    /**
     * Encodes one ship's durable atmosphere at {@link #CURRENT_VERSION}.
     *
     * @param snapshot the breaches and gas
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
        if (snapshot.gas().size() > MAX_COMPARTMENTS) {
            throw new IllegalArgumentException(
                    "atmosphere snapshot has " + snapshot.gas().size()
                            + " compartments, more than the " + MAX_COMPARTMENTS
                            + " this schema reads");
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
            out.writeInt(snapshot.gas().size());
            for (CompartmentGasRecord record : snapshot.gas()) {
                out.writeInt(record.anchorCell().x());
                out.writeInt(record.anchorCell().y());
                out.writeInt(record.anchorCell().z());
                out.writeInt(record.volumeCells());
                out.writeDouble(record.gas().oxygenMoles());
                out.writeDouble(record.gas().inertMoles());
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
            if (version < OLDEST_READABLE_VERSION || version > CURRENT_VERSION) {
                throw new UnsupportedAtmosphereSchemaException(
                        "unsupported atmosphere schema " + version + "; this build reads versions "
                                + OLDEST_READABLE_VERSION + " to " + CURRENT_VERSION);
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
            List<CompartmentGasRecord> gas = version < FIRST_GAS_VERSION
                    ? List.of()
                    : readGas(in);
            if (in.read() != -1) {
                throw new CorruptAtmosphereDataException("atmosphere data has trailing bytes");
            }
            return new AtmosphereShipSnapshot(ship, cells, gas);
        } catch (EOFException truncated) {
            throw new CorruptAtmosphereDataException("atmosphere data is truncated", truncated);
        } catch (IOException failed) {
            throw new CorruptAtmosphereDataException("failed to read atmosphere data", failed);
        } catch (IllegalArgumentException malformed) {
            throw new CorruptAtmosphereDataException("atmosphere data is malformed", malformed);
        }
    }

    /**
     * Read the schema-2 gas section.
     *
     * <p>Every field is validated here rather than left to the record's own constructor, so that a
     * corrupt file produces a named {@link CorruptAtmosphereDataException} and a skipped ship
     * instead of an {@link IllegalArgumentException} escaping through the persister as an
     * unhandled failure. The values a file can hold and the values a
     * {@link dev.voidcraft.model.atmosphere.CompartmentAtmosphere} can hold are deliberately the
     * same set; this is where the two are reconciled.
     */
    private static List<CompartmentGasRecord> readGas(DataInputStream in) throws IOException {
        int count = in.readInt();
        if (count < 0 || count > MAX_COMPARTMENTS) {
            throw new CorruptAtmosphereDataException(
                    "atmosphere data claims " + count + " compartments");
        }
        List<CompartmentGasRecord> gas = new ArrayList<>(Math.min(count, 1024));
        for (int i = 0; i < count; i++) {
            BlockCell anchor = new BlockCell(in.readInt(), in.readInt(), in.readInt());
            int volume = in.readInt();
            double oxygen = in.readDouble();
            double inert = in.readDouble();
            if (volume <= 0) {
                throw new CorruptAtmosphereDataException(
                        "compartment at " + anchor + " claims volume " + volume);
            }
            requireAmount(oxygen, "oxygen", anchor);
            requireAmount(inert, "inert", anchor);
            gas.add(new CompartmentGasRecord(
                    anchor, volume, new CompartmentAtmosphere(oxygen, inert)));
        }
        return gas;
    }

    private static void requireAmount(double moles, String what, BlockCell anchor) {
        if (!Double.isFinite(moles) || moles < 0.0) {
            throw new CorruptAtmosphereDataException(
                    "compartment at " + anchor + " claims " + moles + " moles of " + what);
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
