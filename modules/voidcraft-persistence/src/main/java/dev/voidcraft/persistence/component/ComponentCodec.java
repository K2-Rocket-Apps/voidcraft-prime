package dev.voidcraft.persistence.component;

import dev.voidcraft.domain.component.ComponentExtensionCodec;
import dev.voidcraft.domain.component.ComponentTypeCatalog;
import dev.voidcraft.domain.component.ComponentTypeDescriptor;
import dev.voidcraft.model.component.ComponentCause;
import dev.voidcraft.model.component.ComponentExtension;
import dev.voidcraft.model.component.ComponentGrade;
import dev.voidcraft.model.component.ComponentHealth;
import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.component.ComponentOperatingState;
import dev.voidcraft.model.component.ComponentOrigin;
import dev.voidcraft.model.component.ComponentPlacement;
import dev.voidcraft.model.component.ComponentRecord;
import dev.voidcraft.model.component.ComponentRevision;
import dev.voidcraft.model.component.ComponentTypeId;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.time.TickStamp;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.UTFDataFormatException;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.zip.CRC32;

/**
 * Turns component catalog and per-ship snapshots into a Voidcraft-owned byte form and back.
 *
 * <p>The outer frame matches ship identity: an 8-byte CRC-32 over everything that follows, then a
 * 4-byte version, then the version's body. A version above {@link #CURRENT_VERSION} is refused; a
 * version below it is walked forward one {@link ComponentSchemaMigration} at a time. Extension
 * payloads are encoded by the type's own codec from the catalog; an unknown type or schema is a
 * refusal, not a blob stored for later.
 *
 * <p>Construction captures the registered schema set for background persistence. Finish type registration
 * before creating a codec; a later type requires a new codec rather than changing an in-flight reader or writer.
 *
 * <p>Record layouts by version: version 1 has no origin byte (origin is derived from the cause);
 * version 2 adds one origin byte after the cause; version 3 (Issue #271) adds one
 * {@link ComponentGrade#wireCode()} byte after the origin. A version 1 or 2 body decodes every
 * record as {@link ComponentGrade#STANDARD}, which is what every component was before classes
 * existed, and a grade byte no build has written is corrupt data rather than a guess.
 */
public final class ComponentCodec {

    /** The schema version this build writes, and the newest one it will read. */
    static final int CURRENT_VERSION = 3;

    private static final int CHECKSUM_BYTES = Long.BYTES;

    /**
     * Smallest possible version-1 record: two longs, two empty UTF strings, cell, forward, health,
     * operating state, tick, cause, and two ints for a missing extension. A declared count that
     * could not fit that many records is corrupt, checked before {@code new ArrayList<>(count)}.
     */
    static final int MIN_RECORD_BYTES = 83;

    private final ComponentTypeCatalog catalog;
    private final List<ComponentSchemaMigration> migrations;

    /**
     * The production codec: writes and reads version {@link #CURRENT_VERSION} only.
     *
     * @param catalog the types whose extensions this codec can encode
     */
    public ComponentCodec(ComponentTypeCatalog catalog) {
        this(catalog, List.of());
    }

    /**
     * @param catalog the types whose extensions this codec can encode
     * @param migrations the migration chain to walk on decode
     */
    ComponentCodec(ComponentTypeCatalog catalog, List<ComponentSchemaMigration> migrations) {
        this.catalog = Objects.requireNonNull(catalog, "catalog").frozenCopy();
        this.migrations = List.copyOf(migrations);
    }

    /**
     * Encodes the minting counter at {@link #CURRENT_VERSION}.
     *
     * @param snapshot the catalog snapshot
     * @return the framed, checksummed bytes
     */
    public byte[] encodeCatalog(ComponentCatalogSnapshot snapshot) {
        Objects.requireNonNull(snapshot, "snapshot");
        ByteArrayOutputStream body = new ByteArrayOutputStream();
        try (DataOutputStream out = new DataOutputStream(body)) {
            out.writeLong(snapshot.nextKeyValue());
        } catch (IOException e) {
            throw new AssertionError("writing to a ByteArrayOutputStream cannot fail", e);
        }
        return frame(CURRENT_VERSION, body.toByteArray());
    }

    /**
     * Decodes a catalog previously produced by {@link #encodeCatalog(ComponentCatalogSnapshot)}.
     *
     * @param data the framed bytes
     * @return the catalog snapshot
     */
    public ComponentCatalogSnapshot decodeCatalog(byte[] data) {
        byte[] body = decodeFramedBody(data);
        try {
            DataInputStream in = new DataInputStream(new ByteArrayInputStream(body));
            long nextKeyValue = in.readLong();
            if (in.available() != 0) {
                throw new CorruptComponentDataException("catalog body has trailing bytes");
            }
            return new ComponentCatalogSnapshot(nextKeyValue);
        } catch (EOFException | UTFDataFormatException e) {
            throw new CorruptComponentDataException("component catalog data is truncated or malformed", e);
        } catch (IllegalArgumentException e) {
            throw new CorruptComponentDataException("component catalog data is malformed", e);
        } catch (IOException e) {
            throw new CorruptComponentDataException("failed to read component catalog data", e);
        }
    }

    /**
     * Encodes one ship's components at {@link #CURRENT_VERSION}.
     *
     * @param snapshot the ship snapshot
     * @return the framed, checksummed bytes
     */
    public byte[] encodeShip(ComponentShipSnapshot snapshot) {
        Objects.requireNonNull(snapshot, "snapshot");
        return frame(CURRENT_VERSION, encodeShipBody(snapshot, CURRENT_VERSION));
    }

    /**
     * Decodes bytes previously produced by {@link #encodeShip(ComponentShipSnapshot)}.
     *
     * @param data the framed bytes
     * @return the ship snapshot
     */
    public ComponentShipSnapshot decodeShip(byte[] data) {
        DecodedBody decoded = decodeFramed(data);
        try {
            return decodeShipBody(decoded.body(), decoded.version());
        } catch (EOFException | UTFDataFormatException e) {
            throw new CorruptComponentDataException("component ship data is truncated or malformed", e);
        } catch (IOException e) {
            throw new CorruptComponentDataException("failed to read component ship data", e);
        } catch (CorruptComponentDataException e) {
            throw e;
        } catch (IllegalArgumentException e) {
            throw new CorruptComponentDataException("component ship data is malformed", e);
        }
    }

    /**
     * Frames a body at an arbitrary version with a checksum.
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
     * Encodes a ship snapshot's current-version body, without the outer version field or checksum.
     *
     * @param snapshot the snapshot
     * @return the current-version body
     */
    byte[] encodeShipBodyForTest(ComponentShipSnapshot snapshot) {
        return encodeShipBody(snapshot, CURRENT_VERSION);
    }

    byte[] encodeShipBodyV1ForTest(ComponentShipSnapshot snapshot) {
        return encodeShipBody(snapshot, 1);
    }

    /**
     * Encodes a version-2 body — origin but no grade — so a test can prove an older save still
     * decodes. Refuses a snapshot a version-2 body cannot represent rather than silently dropping
     * a class.
     *
     * @param snapshot the snapshot, every record {@link ComponentGrade#STANDARD}
     * @return the version-2 body
     */
    byte[] encodeShipBodyV2ForTest(ComponentShipSnapshot snapshot) {
        return encodeShipBody(snapshot, 2);
    }

    private byte[] decodeFramedBody(byte[] data) {
        return decodeFramed(data).body();
    }

    private DecodedBody decodeFramed(byte[] data) {
        if (data.length < CHECKSUM_BYTES + Integer.BYTES) {
            throw new CorruptComponentDataException(
                    "component data too short to hold a header: " + data.length + " bytes");
        }
        try {
            DataInputStream in = new DataInputStream(new ByteArrayInputStream(data));
            long storedChecksum = in.readLong();
            byte[] payload = in.readAllBytes();
            CRC32 checksum = new CRC32();
            checksum.update(payload);
            if (checksum.getValue() != storedChecksum) {
                throw new CorruptComponentDataException("component checksum mismatch");
            }
            DataInputStream payloadIn = new DataInputStream(new ByteArrayInputStream(payload));
            int version = payloadIn.readInt();
            byte[] body = payloadIn.readAllBytes();
            if (version > CURRENT_VERSION) {
                throw new UnsupportedComponentSchemaException(version, CURRENT_VERSION);
            }
            while (version < 1) {
                body = migrationFrom(version).migrate(body);
                version++;
            }
            return new DecodedBody(version, body);
        } catch (EOFException | UTFDataFormatException e) {
            throw new CorruptComponentDataException("component data is truncated or malformed", e);
        } catch (IOException e) {
            throw new CorruptComponentDataException("failed to read component data", e);
        }
    }

    private ComponentSchemaMigration migrationFrom(int version) {
        for (ComponentSchemaMigration migration : migrations) {
            if (migration.fromVersion() == version) {
                return migration;
            }
        }
        throw new UnsupportedComponentSchemaException(version, CURRENT_VERSION);
    }

    private byte[] encodeShipBody(ComponentShipSnapshot snapshot, int version) {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (DataOutputStream out = new DataOutputStream(bytes)) {
            out.writeLong(snapshot.ship().value());
            out.writeInt(snapshot.records().size());
            for (ComponentRecord record : snapshot.records()) {
                writeRecord(out, record, version);
            }
        } catch (IOException e) {
            throw new AssertionError("writing to a ByteArrayOutputStream cannot fail", e);
        }
        return bytes.toByteArray();
    }

    private void writeRecord(DataOutputStream out, ComponentRecord record, int version)
            throws IOException {
        if (version < 3 && record.grade() != ComponentGrade.STANDARD) {
            throw new IllegalArgumentException(
                    "a version " + version + " body cannot hold class " + record.grade());
        }
        out.writeLong(record.key().value());
        out.writeLong(record.revision().value());
        out.writeUTF(record.typeId().namespace());
        out.writeUTF(record.typeId().path());
        out.writeInt(record.placement().cell().x());
        out.writeInt(record.placement().cell().y());
        out.writeInt(record.placement().cell().z());
        out.writeDouble(record.placement().forward().x());
        out.writeDouble(record.placement().forward().y());
        out.writeDouble(record.placement().forward().z());
        out.writeInt(record.health().current());
        out.writeInt(record.health().maximum());
        out.writeByte(record.operatingState().ordinal());
        out.writeLong(record.changedAt().tick());
        out.writeByte(record.lastCause().ordinal());
        if (version >= 2) {
            out.writeByte(record.origin().ordinal());
        }
        if (version >= 3) {
            out.writeByte(record.grade().wireCode());
        }
        if (record.extension().isEmpty()) {
            out.writeInt(0);
            out.writeInt(0);
            return;
        }
        ComponentExtension payload = record.extension().get();
        ComponentExtensionCodec codec = codecFor(record.typeId());
        byte[] encoded = codec.encode(payload);
        out.writeInt(payload.schemaVersion());
        out.writeInt(encoded.length);
        out.write(encoded);
    }

    private ComponentShipSnapshot decodeShipBody(byte[] body, int version) throws IOException {
        DataInputStream in = new DataInputStream(new ByteArrayInputStream(body));
        long shipValue = in.readLong();
        int count = in.readInt();
        int remaining = body.length - Long.BYTES - Integer.BYTES;
        if (count < 0 || count > remaining / MIN_RECORD_BYTES) {
            throw new CorruptComponentDataException(
                    "component data declares an impossible component count: " + count);
        }
        ShipKey ship = new ShipKey(shipValue);
        List<ComponentRecord> records = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            records.add(readRecord(in, ship, version));
        }
        if (in.available() != 0) {
            throw new CorruptComponentDataException("component ship body has trailing bytes");
        }
        return new ComponentShipSnapshot(ship, records);
    }

    private ComponentRecord readRecord(DataInputStream in, ShipKey ship, int version)
            throws IOException {
        try {
            ComponentKey key = new ComponentKey(in.readLong());
            ComponentRevision revision = new ComponentRevision(in.readLong());
            ComponentTypeId typeId = new ComponentTypeId(in.readUTF(), in.readUTF());
            BlockCell cell = new BlockCell(in.readInt(), in.readInt(), in.readInt());
            ModelVector forward = new ModelVector(in.readDouble(), in.readDouble(), in.readDouble());
            ComponentHealth health = new ComponentHealth(in.readInt(), in.readInt());
            ComponentOperatingState operatingState = operatingStateOf(in.readUnsignedByte());
            TickStamp changedAt = new TickStamp(in.readLong());
            ComponentCause cause = causeOf(in.readUnsignedByte());
            ComponentOrigin origin = version >= 2
                    ? originOf(in.readUnsignedByte())
                    : originFromLegacyCause(cause);
            ComponentGrade grade = version >= 3
                    ? gradeOf(in.readUnsignedByte())
                    : ComponentGrade.STANDARD;
            int extensionSchema = in.readInt();
            int extensionLength = in.readInt();
            if (extensionLength < 0 || extensionLength > in.available()) {
                throw new CorruptComponentDataException(
                        "extension length " + extensionLength + " exceeds remaining bytes");
            }
            byte[] extensionBytes = in.readNBytes(extensionLength);
            if (extensionBytes.length != extensionLength) {
                throw new EOFException("extension payload truncated");
            }
            Optional<ComponentExtension> extension = decodeExtension(typeId, extensionSchema, extensionBytes);
            return new ComponentRecord(
                    key,
                    ship,
                    typeId,
                    origin,
                    new ComponentPlacement(cell, forward),
                    health,
                    operatingState,
                    revision,
                    extension,
                    changedAt,
                    cause,
                    grade);
        } catch (IllegalArgumentException e) {
            throw new CorruptComponentDataException("component record invariants failed", e);
        }
    }

    private Optional<ComponentExtension> decodeExtension(
            ComponentTypeId typeId, int schemaVersion, byte[] payload) {
        if (schemaVersion == 0 && payload.length == 0) {
            return Optional.empty();
        }
        ComponentExtensionCodec codec = codecFor(typeId);
        try {
            return Optional.of(codec.decode(payload, schemaVersion));
        } catch (IllegalArgumentException e) {
            throw new CorruptComponentDataException(
                    "unsupported extension for type " + typeId + " at schema " + schemaVersion, e);
        }
    }

    private ComponentExtensionCodec codecFor(ComponentTypeId typeId) {
        Optional<ComponentTypeDescriptor> descriptor = catalog.find(typeId);
        if (descriptor.isEmpty()) {
            throw new CorruptComponentDataException("unknown component type " + typeId);
        }
        Optional<ComponentExtensionCodec> codec = descriptor.get().extensionCodec();
        if (codec.isEmpty()) {
            throw new CorruptComponentDataException("type " + typeId + " has no extension codec");
        }
        return codec.get();
    }

    private static ComponentOperatingState operatingStateOf(int ordinal) {
        ComponentOperatingState[] values = ComponentOperatingState.values();
        if (ordinal < 0 || ordinal >= values.length) {
            throw new CorruptComponentDataException("unknown operating state ordinal " + ordinal);
        }
        return values[ordinal];
    }

    private static ComponentCause causeOf(int ordinal) {
        ComponentCause[] values = ComponentCause.values();
        if (ordinal < 0 || ordinal >= values.length) {
            throw new CorruptComponentDataException("unknown component cause ordinal " + ordinal);
        }
        return values[ordinal];
    }

    private static ComponentOrigin originOf(int ordinal) {
        ComponentOrigin[] values = ComponentOrigin.values();
        if (ordinal < 0 || ordinal >= values.length) {
            throw new CorruptComponentDataException("unknown component origin ordinal " + ordinal);
        }
        return values[ordinal];
    }

    private static ComponentGrade gradeOf(int code) {
        return ComponentGrade.fromWireCode(code).orElseThrow(
                () -> new CorruptComponentDataException("unknown component class code " + code));
    }

    private static ComponentOrigin originFromLegacyCause(ComponentCause cause) {
        return switch (cause) {
            case DISCOVERY, REVALIDATION, OWNERSHIP_RECONCILIATION -> ComponentOrigin.PHYSICAL;
            default -> ComponentOrigin.EXPLICIT;
        };
    }

    private record DecodedBody(int version, byte[] body) {
    }
}
