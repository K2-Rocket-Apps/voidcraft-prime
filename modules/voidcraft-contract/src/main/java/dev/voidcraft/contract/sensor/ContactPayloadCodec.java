package dev.voidcraft.contract.sensor;

import dev.voidcraft.model.sensor.Confidence;
import dev.voidcraft.model.sensor.ContactState;
import dev.voidcraft.model.sensor.ContactToken;
import dev.voidcraft.model.sensor.DisclosedField;
import dev.voidcraft.model.sensor.DisclosedValue;
import dev.voidcraft.model.sensor.KnowledgeField;
import dev.voidcraft.model.sensor.Provenance;
import dev.voidcraft.model.sensor.ScanTier;
import dev.voidcraft.model.station.CommandDomain;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;

/**
 * The sensor-knowledge wire format: {@link KnowledgeProjection} and {@link KnowledgeDelta} to bytes
 * and back.
 *
 * <p><b>This class is the reason the boundary holds.</b> It takes a projection and nothing else. It
 * lives in {@code voidcraft-contract}, whose only ADR-0002 dependency edge is
 * {@code voidcraft-model}, so it cannot name a domain type, cannot reach a ship, and cannot consult
 * a truth object even if someone tried to make it. "Serializers consume an observer knowledge
 * projection, never raw enemy truth" is therefore a classpath fact rather than a review note.
 *
 * <p>Decoding is strict and bounded before it is trusting. Counts are checked against caps taken
 * from the format itself, every enum arrives as an ordinal that is range-checked, and the value
 * shapes are reconstructed through the same model constructors the server used — so a crafted
 * payload claiming an exact value under a banded field fails in
 * {@link ContactProjection}'s own validation, not in a consumer.
 */
public final class ContactPayloadCodec {

    /** The format version this build writes, and the only one it reads. */
    public static final int VERSION = 1;

    /**
     * The largest contact set one payload may carry.
     *
     * <p>It is a format headroom constant, not a derived one: it sits comfortably above the
     * deepest {@code KnowledgeBudget} tier's per-observer contact cap so a later tier can grow
     * without a format change, and it bounds a decode before anything is allocated.
     * {@code KnowledgeBudgetCostTest} asserts every tier stays under it.
     */
    public static final int MAXIMUM_CONTACTS = 256;

    /**
     * The largest number of disclosed field entries one contact may carry.
     *
     * <p>It sits just above the sum of every {@code DisclosureMatrix} entry cap, so a payload that
     * claims more than the matrix could ever produce is refused before it allocates.
     * {@code KnowledgeBudgetCostTest} asserts the matrix stays under it.
     */
    public static final int MAXIMUM_FIELD_ENTRIES = 128;

    private static final int TAG_EXISTENCE = 0;
    private static final int TAG_BUCKET = 1;
    private static final int TAG_EXACT = 2;
    private static final int TAG_VECTOR = 3;
    private static final int TAG_TACTICAL_BAND = 4;

    /**
     * Encodes a whole contact set.
     *
     * @param projection the observer's disclosed set
     * @return the bytes
     */
    public byte[] encode(KnowledgeProjection projection) {
        Objects.requireNonNull(projection, "projection");
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (DataOutputStream out = new DataOutputStream(bytes)) {
            out.writeInt(VERSION);
            out.writeLong(projection.version());
            writeContacts(out, projection.contacts());
        } catch (IOException cannotHappen) {
            throw new UncheckedIOException(cannotHappen);
        }
        return bytes.toByteArray();
    }

    /**
     * Decodes a whole contact set.
     *
     * @param data bytes from {@link #encode(KnowledgeProjection)}
     * @return the projection
     * @throws MalformedContactPayloadException the bytes are not a valid payload
     */
    public KnowledgeProjection decode(byte[] data) {
        Objects.requireNonNull(data, "data");
        try (DataInputStream in = new DataInputStream(new ByteArrayInputStream(data))) {
            requireVersion(in.readInt());
            long version = in.readLong();
            List<ContactProjection> contacts = readContacts(in);
            requireExhausted(in);
            return new KnowledgeProjection(version, contacts);
        } catch (IOException | IllegalArgumentException failure) {
            throw new MalformedContactPayloadException("contact payload is not decodable", failure);
        }
    }

    /**
     * Encodes a delta.
     *
     * @param delta the change set
     * @return the bytes
     */
    public byte[] encodeDelta(KnowledgeDelta delta) {
        Objects.requireNonNull(delta, "delta");
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (DataOutputStream out = new DataOutputStream(bytes)) {
            out.writeInt(VERSION);
            out.writeLong(delta.baseVersion());
            out.writeLong(delta.version());
            writeContacts(out, delta.changed());
            requireCount(delta.removed().size(), MAXIMUM_CONTACTS, "removed");
            out.writeInt(delta.removed().size());
            for (ContactToken token : delta.removed()) {
                out.writeLong(token.value());
            }
        } catch (IOException cannotHappen) {
            throw new UncheckedIOException(cannotHappen);
        }
        return bytes.toByteArray();
    }

    /**
     * Decodes a delta.
     *
     * @param data bytes from {@link #encodeDelta(KnowledgeDelta)}
     * @return the delta
     * @throws MalformedContactPayloadException the bytes are not a valid delta
     */
    public KnowledgeDelta decodeDelta(byte[] data) {
        Objects.requireNonNull(data, "data");
        try (DataInputStream in = new DataInputStream(new ByteArrayInputStream(data))) {
            requireVersion(in.readInt());
            long baseVersion = in.readLong();
            long version = in.readLong();
            List<ContactProjection> changed = readContacts(in);
            int removedCount = requireCount(in.readInt(), MAXIMUM_CONTACTS, "removed");
            List<ContactToken> removed = new ArrayList<>(removedCount);
            for (int index = 0; index < removedCount; index++) {
                removed.add(new ContactToken(in.readLong()));
            }
            requireExhausted(in);
            return new KnowledgeDelta(baseVersion, version, changed, removed);
        } catch (IOException | IllegalArgumentException failure) {
            throw new MalformedContactPayloadException("contact delta is not decodable", failure);
        }
    }

    private void writeContacts(DataOutputStream out, List<ContactProjection> contacts)
            throws IOException {
        // Bounded on the way out as well as on the way in. A codec that can emit a payload it
        // refuses to read back turns a server-side accounting slip into a client-side decode
        // failure, which is the hardest kind of bug to attribute.
        requireCount(contacts.size(), MAXIMUM_CONTACTS, "contacts");
        out.writeInt(contacts.size());
        for (ContactProjection contact : contacts) {
            out.writeLong(contact.token().value());
            out.writeByte(contact.state().ordinal());
            out.writeByte(contact.tier().ordinal());
            out.writeShort(contact.confidence().permille());
            out.writeInt(contact.ageTicks());
            out.writeByte(contact.provenance().ordinal());
            out.writeByte(contact.grants().size());
            for (CommandDomain domain : contact.grants()) {
                out.writeByte(domain.ordinal());
            }
            requireCount(contact.fields().size(), MAXIMUM_FIELD_ENTRIES, "fields");
            out.writeInt(contact.fields().size());
            for (DisclosedField entry : contact.fields()) {
                out.writeByte(entry.field().ordinal());
                writeValue(out, entry.field(), entry.value());
            }
        }
    }

    private List<ContactProjection> readContacts(DataInputStream in) throws IOException {
        int count = requireCount(in.readInt(), MAXIMUM_CONTACTS, "contacts");
        List<ContactProjection> contacts = new ArrayList<>(count);
        for (int index = 0; index < count; index++) {
            ContactToken token = new ContactToken(in.readLong());
            ContactState state = constant(ContactState.values(), in.readUnsignedByte(), "state");
            ScanTier tier = constant(ScanTier.values(), in.readUnsignedByte(), "tier");
            Confidence confidence = new Confidence(in.readUnsignedShort());
            int ageTicks = in.readInt();
            Provenance provenance =
                    constant(Provenance.values(), in.readUnsignedByte(), "provenance");
            int grantCount =
                    requireCount(in.readUnsignedByte(), CommandDomain.values().length, "grants");
            Set<CommandDomain> grants = EnumSet.noneOf(CommandDomain.class);
            for (int grant = 0; grant < grantCount; grant++) {
                grants.add(constant(CommandDomain.values(), in.readUnsignedByte(), "domain"));
            }
            int fieldCount = requireCount(in.readInt(), MAXIMUM_FIELD_ENTRIES, "fields");
            List<DisclosedField> fields = new ArrayList<>(fieldCount);
            for (int field = 0; field < fieldCount; field++) {
                KnowledgeField which =
                        constant(KnowledgeField.values(), in.readUnsignedByte(), "field");
                fields.add(new DisclosedField(which, readValue(in, which)));
            }
            contacts.add(new ContactProjection(
                    token, state, tier, confidence, ageTicks, provenance, grants, fields));
        }
        return contacts;
    }

    private static int tacticalScale(KnowledgeField field) {
        return switch (field) {
            case SHIELD_ASPECT -> 6;
            case HULL_POLARIZATION -> 2;
            default -> 0;
        };
    }

    private void writeValue(DataOutputStream out, KnowledgeField field, DisclosedValue value) throws IOException {
        if (value instanceof DisclosedValue.Existence) {
            out.writeByte(TAG_EXISTENCE);
        } else if (value instanceof DisclosedValue.Bucket bucket) {
            if (tacticalScale(field) == bucket.bucketCount()) {
                out.writeByte(TAG_TACTICAL_BAND);
                out.writeByte(bucket.index());
            } else {
                out.writeByte(TAG_BUCKET);
                out.writeInt(bucket.index());
                out.writeInt(bucket.bucketCount());
            }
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
            throw new IllegalArgumentException(
                    "unencodable value shape: " + value.getClass().getSimpleName());
        }
    }

    private DisclosedValue readValue(DataInputStream in, KnowledgeField field) throws IOException {
        int tag = in.readUnsignedByte();
        return switch (tag) {
            case TAG_EXISTENCE -> DisclosedValue.Existence.PRESENT;
            case TAG_BUCKET -> new DisclosedValue.Bucket(in.readInt(), in.readInt());
            case TAG_TACTICAL_BAND -> new DisclosedValue.Bucket(in.readUnsignedByte(), tacticalScale(field));
            case TAG_EXACT -> new DisclosedValue.Exact(in.readLong());
            case TAG_VECTOR -> new DisclosedValue.Vector(
                    in.readLong(), in.readLong(), in.readLong(), in.readInt());
            default -> throw new IllegalArgumentException("unknown value tag");
        };
    }

    private static void requireVersion(int version) {
        if (version != VERSION) {
            throw new IllegalArgumentException("unsupported payload version");
        }
    }

    private static int requireCount(int count, int cap, String what) {
        if (count < 0 || count > cap) {
            throw new IllegalArgumentException(what + " count is outside the permitted range");
        }
        return count;
    }

    private static <T> T constant(T[] values, int ordinal, String what) {
        if (ordinal < 0 || ordinal >= values.length) {
            throw new IllegalArgumentException("unknown " + what + " ordinal");
        }
        return values[ordinal];
    }

    private static void requireExhausted(DataInputStream in) throws IOException {
        if (in.read() != -1) {
            throw new IllegalArgumentException("payload carries trailing bytes");
        }
    }
}
