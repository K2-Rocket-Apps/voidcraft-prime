package dev.voidcraft.persistence.sensor;

import dev.voidcraft.domain.sensor.BelievedField;
import dev.voidcraft.domain.sensor.ContactRecord;
import dev.voidcraft.model.sensor.Confidence;
import dev.voidcraft.model.sensor.ContactEstimate;
import dev.voidcraft.model.sensor.ContactState;
import dev.voidcraft.model.sensor.ContactToken;
import dev.voidcraft.model.sensor.DisclosedValue;
import dev.voidcraft.model.sensor.DisclosurePrecision;
import dev.voidcraft.model.sensor.KnowledgeField;
import dev.voidcraft.model.sensor.ObserverId;
import dev.voidcraft.model.sensor.Provenance;
import dev.voidcraft.model.sensor.ScanTier;
import dev.voidcraft.model.sensor.SharePolicy;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.station.CommandDomain;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import dev.voidcraft.model.time.TickStamp;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;
import java.util.Objects;
import java.util.zip.CRC32;

/**
 * Turns a {@link KnowledgeSnapshot} into bytes and back, checksummed and versioned.
 *
 * <p>The frame follows the one ADR-0008 established for ship identity: an 8-byte CRC-32 over
 * everything after it, then a 4-byte schema version, then the body. The checksum is verified before
 * a byte of the body is interpreted, so a corrupted save fails loudly instead of restoring a
 * plausible-looking wrong contact set — which for sensor knowledge would mean an operator trusting
 * a plot the server never produced.
 *
 * <p>Every count is bounded on read before anything is allocated, and every enum arrives as a
 * range-checked ordinal, so a hand-edited save file is a decode failure rather than an
 * out-of-memory.
 */
public final class KnowledgeCodec {

    /** The schema version this build writes, and the newest it reads. */
    public static final int CURRENT_VERSION = 1;

    /**
     * The most contacts one saved observer may hold.
     *
     * <p>Format headroom rather than a derived cap: it sits above the deepest
     * {@code KnowledgeBudget} tier's per-observer contact cap so a later tier does not need a
     * schema change, and it bounds a decode before anything is allocated. The restore itself
     * enforces the live tier's cap, which is the number that actually governs.
     */
    public static final int MAXIMUM_CONTACTS = 256;

    /** The most believed values one saved contact may hold. */
    public static final int MAXIMUM_BELIEVED = 512;

    private static final int CHECKSUM_BYTES = Long.BYTES;
    private static final int TAG_EXISTENCE = 0;
    private static final int TAG_BUCKET = 1;
    private static final int TAG_EXACT = 2;
    private static final int TAG_VECTOR = 3;

    /**
     * Encodes a snapshot at {@link #CURRENT_VERSION}.
     *
     * @param snapshot the snapshot
     * @return the framed, checksummed bytes
     */
    public byte[] encode(KnowledgeSnapshot snapshot) {
        Objects.requireNonNull(snapshot, "snapshot");
        return frame(CURRENT_VERSION, body(snapshot));
    }

    /**
     * Decodes bytes from {@link #encode(KnowledgeSnapshot)}.
     *
     * @param data the framed bytes
     * @return the snapshot
     * @throws CorruptKnowledgeDataException the checksum fails or the body cannot be parsed
     * @throws UnsupportedKnowledgeSchemaException the version is not one this build reads
     */
    public KnowledgeSnapshot decode(byte[] data) {
        Objects.requireNonNull(data, "data");
        if (data.length < CHECKSUM_BYTES + Integer.BYTES) {
            throw new CorruptKnowledgeDataException(
                    "knowledge data too short to hold a header: " + data.length + " bytes");
        }
        try (DataInputStream in = new DataInputStream(new ByteArrayInputStream(data))) {
            long stored = in.readLong();
            CRC32 checksum = new CRC32();
            checksum.update(data, CHECKSUM_BYTES, data.length - CHECKSUM_BYTES);
            if (stored != checksum.getValue()) {
                throw new CorruptKnowledgeDataException("knowledge checksum does not match");
            }
            int version = in.readInt();
            if (version != CURRENT_VERSION) {
                throw new UnsupportedKnowledgeSchemaException(
                        "knowledge schema version " + version + " is not readable by this build");
            }
            return readBody(in);
        } catch (IOException | IllegalArgumentException failure) {
            throw new CorruptKnowledgeDataException("knowledge data is not decodable", failure);
        }
    }

    private static byte[] frame(int version, byte[] body) {
        ByteArrayOutputStream framed = new ByteArrayOutputStream(
                CHECKSUM_BYTES + Integer.BYTES + body.length);
        try (DataOutputStream out = new DataOutputStream(framed)) {
            ByteArrayOutputStream payload = new ByteArrayOutputStream(Integer.BYTES + body.length);
            try (DataOutputStream inner = new DataOutputStream(payload)) {
                inner.writeInt(version);
                inner.write(body);
            }
            byte[] bytes = payload.toByteArray();
            CRC32 checksum = new CRC32();
            checksum.update(bytes, 0, bytes.length);
            out.writeLong(checksum.getValue());
            out.write(bytes);
        } catch (IOException cannotHappen) {
            throw new UncheckedIOException(cannotHappen);
        }
        return framed.toByteArray();
    }

    private static byte[] body(KnowledgeSnapshot snapshot) {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (DataOutputStream out = new DataOutputStream(bytes)) {
            out.writeLong(snapshot.observer().value());
            out.writeLong(snapshot.ship().value());
            out.writeByte(snapshot.grants().size());
            for (CommandDomain domain : snapshot.grants()) {
                out.writeByte(domain.ordinal());
            }
            out.writeLong(snapshot.alliance());
            out.writeLong(snapshot.version());
            out.writeInt(snapshot.contacts().size());
            for (int index = 0; index < snapshot.contacts().size(); index++) {
                writeContact(out, snapshot.contacts().get(index), snapshot.ageTicks().get(index));
            }
        } catch (IOException cannotHappen) {
            throw new UncheckedIOException(cannotHappen);
        }
        return bytes.toByteArray();
    }

    private static void writeContact(DataOutputStream out, ContactRecord record, int age)
            throws IOException {
        out.writeLong(record.token().value());
        out.writeLong(record.target().value());
        out.writeByte(record.state().ordinal());
        out.writeByte(record.tier().ordinal());
        out.writeByte(record.observedTier().ordinal());
        out.writeShort(record.confidence().permille());
        out.writeInt(age);
        out.writeByte(record.provenance().ordinal());
        out.writeByte(record.share().ordinal());
        out.writeInt(record.heldTicks());
        out.writeBoolean(record.spoofed());
        writeEstimate(out, record.estimate());
        out.writeInt(record.believed().size());
        for (BelievedField believed : record.believed()) {
            out.writeByte(believed.field().ordinal());
            out.writeByte(believed.precision().ordinal());
            writeValue(out, believed.value());
        }
    }

    private static void writeEstimate(DataOutputStream out, ContactEstimate estimate)
            throws IOException {
        out.writeDouble(estimate.position().x());
        out.writeDouble(estimate.position().y());
        out.writeDouble(estimate.position().z());
        out.writeDouble(estimate.velocity().x());
        out.writeDouble(estimate.velocity().y());
        out.writeDouble(estimate.velocity().z());
        out.writeDouble(estimate.positionSigmaMetres());
        out.writeDouble(estimate.velocitySigmaMetresPerSecond());
        out.writeDouble(estimate.sizeMetres());
    }

    private static void writeValue(DataOutputStream out, DisclosedValue value) throws IOException {
        if (value instanceof DisclosedValue.Existence) {
            out.writeByte(TAG_EXISTENCE);
        } else if (value instanceof DisclosedValue.Bucket bucket) {
            out.writeByte(TAG_BUCKET);
            out.writeInt(bucket.index());
            out.writeInt(bucket.bucketCount());
        } else if (value instanceof DisclosedValue.Exact exact) {
            out.writeByte(TAG_EXACT);
            out.writeLong(exact.value());
        } else if (value instanceof DisclosedValue.Vector vector) {
            out.writeByte(TAG_VECTOR);
            out.writeLong(vector.x());
            out.writeLong(vector.y());
            out.writeLong(vector.z());
            out.writeInt(vector.quantum());
        } else {
            throw new IllegalArgumentException("unencodable value shape");
        }
    }

    private static KnowledgeSnapshot readBody(DataInputStream in) throws IOException {
        ObserverId observer = new ObserverId(in.readLong());
        ShipKey ship = new ShipKey(in.readLong());
        int grantCount = bounded(in.readUnsignedByte(), CommandDomain.values().length, "grants");
        Set<CommandDomain> grants = EnumSet.noneOf(CommandDomain.class);
        for (int grant = 0; grant < grantCount; grant++) {
            grants.add(constant(CommandDomain.values(), in.readUnsignedByte()));
        }
        long alliance = in.readLong();
        long version = in.readLong();
        int count = bounded(in.readInt(), MAXIMUM_CONTACTS, "contacts");
        List<ContactRecord> contacts = new ArrayList<>(count);
        List<Integer> ages = new ArrayList<>(count);
        for (int index = 0; index < count; index++) {
            ContactToken token = new ContactToken(in.readLong());
            ShipKey target = new ShipKey(in.readLong());
            ContactState state = constant(ContactState.values(), in.readUnsignedByte());
            ScanTier tier = constant(ScanTier.values(), in.readUnsignedByte());
            ScanTier observedTier = constant(ScanTier.values(), in.readUnsignedByte());
            Confidence confidence = new Confidence(in.readUnsignedShort());
            int age = in.readInt();
            Provenance provenance = constant(Provenance.values(), in.readUnsignedByte());
            SharePolicy share = constant(SharePolicy.values(), in.readUnsignedByte());
            int heldTicks = in.readInt();
            boolean spoofed = in.readBoolean();
            ContactEstimate estimate = readEstimate(in);
            int believedCount = bounded(in.readInt(), MAXIMUM_BELIEVED, "believed");
            List<BelievedField> believed = new ArrayList<>(believedCount);
            for (int field = 0; field < believedCount; field++) {
                KnowledgeField which = constant(KnowledgeField.values(), in.readUnsignedByte());
                DisclosurePrecision precision =
                        constant(DisclosurePrecision.values(), in.readUnsignedByte());
                believed.add(new BelievedField(which, readValue(in), precision));
            }
            contacts.add(new ContactRecord(token, target, state, tier, observedTier, confidence,
                    new TickStamp(0L), provenance, share, estimate, believed, heldTicks, spoofed));
            ages.add(age);
        }
        if (in.read() != -1) {
            throw new IllegalArgumentException("knowledge data carries trailing bytes");
        }
        return new KnowledgeSnapshot(observer, ship, grants, alliance, version, contacts, ages);
    }

    private static ContactEstimate readEstimate(DataInputStream in) throws IOException {
        WorldPoint position = new WorldPoint(in.readDouble(), in.readDouble(), in.readDouble());
        WorldVector velocity = new WorldVector(in.readDouble(), in.readDouble(), in.readDouble());
        return new ContactEstimate(
                position, velocity, in.readDouble(), in.readDouble(), in.readDouble());
    }

    private static DisclosedValue readValue(DataInputStream in) throws IOException {
        int tag = in.readUnsignedByte();
        return switch (tag) {
            case TAG_EXISTENCE -> DisclosedValue.Existence.PRESENT;
            case TAG_BUCKET -> new DisclosedValue.Bucket(in.readInt(), in.readInt());
            case TAG_EXACT -> new DisclosedValue.Exact(in.readLong());
            case TAG_VECTOR -> new DisclosedValue.Vector(
                    in.readLong(), in.readLong(), in.readLong(), in.readInt());
            default -> throw new IllegalArgumentException("unknown saved value tag");
        };
    }

    private static int bounded(int count, int cap, String what) {
        if (count < 0 || count > cap) {
            throw new IllegalArgumentException(what + " count is outside the permitted range");
        }
        return count;
    }

    private static <T> T constant(T[] values, int ordinal) {
        if (ordinal < 0 || ordinal >= values.length) {
            throw new IllegalArgumentException("unknown saved ordinal");
        }
        return values[ordinal];
    }
}
