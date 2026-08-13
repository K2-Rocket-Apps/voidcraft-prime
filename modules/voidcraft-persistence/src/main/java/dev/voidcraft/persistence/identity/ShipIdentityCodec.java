package dev.voidcraft.persistence.identity;

import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.DimensionKey;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.UTFDataFormatException;
import java.util.ArrayList;
import java.util.List;
import java.util.zip.CRC32;

/**
 * Turns a {@link ShipIdentitySnapshot} into a Voidcraft-owned byte form and back, versioned so a
 * future schema change is a migration to register rather than a decoder to rewrite.
 *
 * <p>The wire format is two layers. The outer frame is an 8-byte CRC-32 checksum over everything
 * that follows, then a 4-byte version, then the version's body. The checksum is verified before a
 * single byte of the body is interpreted, so a corrupted file fails as {@link
 * CorruptShipIdentityDataException} instead of being parsed into a plausible-looking wrong snapshot.
 * A version above {@link #CURRENT_VERSION} is refused outright; a version below it is walked forward
 * one {@link ShipIdentitySchemaMigration} at a time.
 *
 * <p>No production migration exists yet — schema version 1 is the first version this project has
 * ever persisted, so there is no real predecessor to migrate from. The package-private constructor
 * and {@link #frame(int, byte[])} exist so the chain-walking mechanism itself is proven by a test
 * with a synthetic version, rather than left unexercised until a real migration needs it.
 */
public final class ShipIdentityCodec {

    /** The schema version this build writes, and the newest one it will read. */
    static final int CURRENT_VERSION = 1;

    private static final int CHECKSUM_BYTES = Long.BYTES;

    private final List<ShipIdentitySchemaMigration> migrations;

    /** The production codec: writes and reads version {@link #CURRENT_VERSION} only. */
    public ShipIdentityCodec() {
        this(List.of());
    }

    /**
     * @param migrations the migration chain to walk on decode, tested independently of production
     *     use since no real migration exists yet
     */
    ShipIdentityCodec(List<ShipIdentitySchemaMigration> migrations) {
        this.migrations = List.copyOf(migrations);
    }

    /**
     * Encodes a snapshot at {@link #CURRENT_VERSION}.
     *
     * @param snapshot the snapshot to encode
     * @return the framed, checksummed bytes
     */
    public byte[] encode(ShipIdentitySnapshot snapshot) {
        return frame(CURRENT_VERSION, encodeBodyV1(snapshot));
    }

    /**
     * Decodes bytes previously produced by {@link #encode(ShipIdentitySnapshot)}, verifying the
     * checksum first and migrating forward if the stored version is older than {@link
     * #CURRENT_VERSION}.
     *
     * @param data the framed bytes
     * @return the decoded snapshot
     * @throws CorruptShipIdentityDataException the checksum fails or the bytes cannot be parsed
     * @throws UnsupportedSchemaVersionException the version is newer than this build reads, or older
     *     with no registered migration path to {@link #CURRENT_VERSION}
     */
    public ShipIdentitySnapshot decode(byte[] data) {
        if (data.length < CHECKSUM_BYTES + Integer.BYTES) {
            throw new CorruptShipIdentityDataException(
                    "identity data too short to hold a header: " + data.length + " bytes");
        }
        try {
            DataInputStream in = new DataInputStream(new ByteArrayInputStream(data));
            long storedChecksum = in.readLong();
            byte[] payload = in.readAllBytes();
            CRC32 checksum = new CRC32();
            checksum.update(payload);
            if (checksum.getValue() != storedChecksum) {
                throw new CorruptShipIdentityDataException("ship identity checksum mismatch");
            }

            DataInputStream payloadIn = new DataInputStream(new ByteArrayInputStream(payload));
            int version = payloadIn.readInt();
            byte[] body = payloadIn.readAllBytes();

            if (version > CURRENT_VERSION) {
                throw new UnsupportedSchemaVersionException(version, CURRENT_VERSION);
            }
            while (version < CURRENT_VERSION) {
                body = migrationFrom(version).migrate(body);
                version++;
            }
            return decodeBodyV1(body);
        } catch (EOFException | UTFDataFormatException e) {
            throw new CorruptShipIdentityDataException("ship identity data is truncated or malformed", e);
        } catch (IOException e) {
            throw new CorruptShipIdentityDataException("failed to read ship identity data", e);
        }
    }

    private ShipIdentitySchemaMigration migrationFrom(int version) {
        for (ShipIdentitySchemaMigration migration : migrations) {
            if (migration.fromVersion() == version) {
                return migration;
            }
        }
        throw new UnsupportedSchemaVersionException(version, CURRENT_VERSION);
    }

    /**
     * Frames a body at an arbitrary version with a checksum.
     *
     * <p>Package-private: production code only ever frames at {@link #CURRENT_VERSION} via {@link
     * #encode}. This exists so a test can build data at a version other than current to prove the
     * refusal and migration paths without a second real schema version existing.
     *
     * @param version the version to declare
     * @param body the version's encoded body
     * @return the framed, checksummed bytes
     */
    static byte[] frame(int version, byte[] body) {
        ByteArrayOutputStream payloadBytes = new ByteArrayOutputStream();
        try (DataOutputStream payloadOut = new DataOutputStream(payloadBytes)) {
            payloadOut.writeInt(version);
            payloadOut.write(body);
        } catch (IOException e) {
            throw new AssertionError("writing to a ByteArrayOutputStream cannot fail", e);
        }
        byte[] payload = payloadBytes.toByteArray();

        CRC32 checksum = new CRC32();
        checksum.update(payload);

        ByteArrayOutputStream framed = new ByteArrayOutputStream();
        try (DataOutputStream framedOut = new DataOutputStream(framed)) {
            framedOut.writeLong(checksum.getValue());
            framedOut.write(payload);
        } catch (IOException e) {
            throw new AssertionError("writing to a ByteArrayOutputStream cannot fail", e);
        }
        return framed.toByteArray();
    }

    /**
     * Encodes a snapshot's version-1 body, without the outer version field or checksum.
     *
     * <p>Package-private: exists so a test can build a version-1 body to hand to a synthetic
     * migration, proving the chain-walking mechanism decodes what a migration actually produces.
     *
     * @param snapshot the snapshot to encode
     * @return the version-1 body bytes
     */
    static byte[] encodeBodyForTest(ShipIdentitySnapshot snapshot) {
        return encodeBodyV1(snapshot);
    }

    private static byte[] encodeBodyV1(ShipIdentitySnapshot snapshot) {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (DataOutputStream out = new DataOutputStream(bytes)) {
            out.writeLong(snapshot.admissionCursor());
            out.writeLong(snapshot.nextKeyValue());
            out.writeInt(snapshot.ships().size());
            for (ShipIdentityRecord record : snapshot.ships()) {
                out.writeLong(record.key().value());
                out.writeLong(record.engineId());
                out.writeUTF(record.dimension().namespace());
                out.writeUTF(record.dimension().path());
            }
        } catch (IOException e) {
            throw new AssertionError("writing to a ByteArrayOutputStream cannot fail", e);
        }
        return bytes.toByteArray();
    }

    private static ShipIdentitySnapshot decodeBodyV1(byte[] body) throws IOException {
        DataInputStream in = new DataInputStream(new ByteArrayInputStream(body));
        long admissionCursor = in.readLong();
        long nextKeyValue = in.readLong();
        int shipCount = in.readInt();
        // Every record needs at least 20 bytes (two longs plus two empty-string UTF length prefixes),
        // so a declared count that could not possibly fit in what is left of the body is corrupt data,
        // not a legitimately huge snapshot. Checked before allocating: the checksum already verified
        // by the time this runs makes a hostile count astronomically unlikely, but there is no reason
        // to let a corrupted count reach `new ArrayList<>(shipCount)` and risk an OutOfMemoryError
        // when a bounds check is this cheap.
        int remaining = body.length - Long.BYTES - Long.BYTES - Integer.BYTES;
        if (shipCount < 0 || shipCount > remaining / 20) {
            throw new CorruptShipIdentityDataException(
                    "ship identity data declares an impossible ship count: " + shipCount);
        }
        List<ShipIdentityRecord> ships = new ArrayList<>(shipCount);
        for (int i = 0; i < shipCount; i++) {
            long keyValue = in.readLong();
            long engineId = in.readLong();
            String namespace = in.readUTF();
            String path = in.readUTF();
            ships.add(new ShipIdentityRecord(new ShipKey(keyValue), engineId, new DimensionKey(namespace, path)));
        }
        return new ShipIdentitySnapshot(ships, nextKeyValue, admissionCursor);
    }
}
