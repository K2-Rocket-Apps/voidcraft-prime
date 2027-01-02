package dev.voidcraft.persistence.damage;

import dev.voidcraft.model.shield.ShieldHitSource;
import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.damage.ContactSource;
import dev.voidcraft.model.damage.DamageIngress;
import dev.voidcraft.model.damage.DamageIntegrityEntry;
import dev.voidcraft.model.damage.DamageKind;
import dev.voidcraft.model.damage.DamageRequest;
import dev.voidcraft.model.damage.DamageProvenance;
import dev.voidcraft.model.actor.ActorKey;
import dev.voidcraft.model.station.SessionKey;
import dev.voidcraft.model.damage.DamageStateSnapshot;
import dev.voidcraft.model.damage.QueuedDamage;
import dev.voidcraft.model.ship.ShipEpoch;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.zip.CRC32;

/** Checksummed, bounded schema for partial integrity and queued authoritative interactions. */
public final class DamageCodec {

    /**
     * Schema 8 adds each queued request's shield source (ADR-0063's 2026-12-28 amendment), one byte after its
     * blast shell. A snapshot whose queue names no source is still written at the lowest schema that holds it, so
     * a build from before the source can still read it; a schema 7 or older request reads as
     * {@link ShieldHitSource#OTHER}.
     *
     * <p>Schema 9 adds a ray's physical entry and a split blast's crew; schema 10 adds a continued ray's remaining
     * contacts (ADR-0149). A queue that needs neither keeps the earlier encoding.
     *
     * <p>Schema 11 (ADR-0108 Amendment 2) adds a torpedo's or missile's carry centre: the hull point its path meets
     * behind the face it struck, in the world on the request (after schema 10's remaining contacts) and in her own
     * cells on the queue entry (after its blast centre), so a round queued when the server stops still carries through
     * a face it collapses when the resolve runs after a restart. Only a queue that holds a carry is written at 11, so
     * every other queue is written byte for byte as schema 10's build writes it; schema 10 and older read as carrying
     * nothing.
     */
    // Version 9 adds physical ray entry and blast ownership. Version 10 persists
    // remaining contacts for a continued ray. Version 11 adds the carry centre.
    // Simpler queues keep the earlier encoding.
    static final int CURRENT_VERSION = 11;
    static final int MAX_INTEGRITY_ENTRIES = DamageStateSnapshot.MAX_INTEGRITY_ENTRIES;
    static final int MAX_QUEUE_ENTRIES = 4_096;
    static final int MAX_FILE_BYTES = 256 * 1024 * 1024;
    private static final int CHECKSUM_BYTES = Long.BYTES;

    public byte[] encode(DamageStateSnapshot snapshot) {
        if (snapshot.integrity().size() > MAX_INTEGRITY_ENTRIES
                || snapshot.queued().size() > MAX_QUEUE_ENTRIES) {
            throw new IllegalArgumentException("damage snapshot exceeds persistence bounds");
        }
        int version = snapshot.queued().stream()
                .anyMatch(queued -> queued.request().shieldSource() != ShieldHitSource.OTHER)
                        ? 8
                        : snapshot.queued().stream().anyMatch(queued ->
                                queued.request().provenance().flatMap(DamageProvenance::contact).isPresent())
                                ? 7 : 6;
        if (snapshot.queued().stream().map(QueuedDamage::request)
                .anyMatch(r -> r.ingress() == DamageIngress.INTERNAL_RAY_SUFFIX
                        || r.rayEntry().isPresent() || r.blastCrew().isPresent())) {
            version = 9;
        }
        if (snapshot.queued().stream().anyMatch(q -> q.request().ingress() == DamageIngress.INTERNAL_RAY_SUFFIX)) {
            version = 10;
        }
        if (snapshot.queued().stream().anyMatch(q -> q.request().carryCentre().isPresent())) {
            version = CURRENT_VERSION;
        }
        ByteArrayOutputStream body = new ByteArrayOutputStream();
        try (DataOutputStream out = new DataOutputStream(body)) {
            writeSnapshot(out, snapshot, version);
        } catch (IOException impossible) {
            throw new AssertionError("writing in memory cannot fail", impossible);
        }
        byte[] encoded = frame(version, body.toByteArray());
        if (encoded.length > MAX_FILE_BYTES) {
            throw new IllegalArgumentException("encoded damage snapshot exceeds the file bound");
        }
        return encoded;
    }

    public DamageStateSnapshot decode(byte[] bytes) {
        Decoded decoded = decodeFrame(bytes);
        if (decoded.version() != 1
                && decoded.version() != 2
                && decoded.version() != 3
                && decoded.version() != 4
                && decoded.version() != 5
                && decoded.version() != 6
                && decoded.version() != 7
                && decoded.version() != 8
                && decoded.version() != 9
                && decoded.version() != 10
                && decoded.version() != CURRENT_VERSION) {
            throw new UnsupportedDamageSchemaException(
                    "unsupported damage schema " + decoded.version());
        }
        try {
            DataInputStream in = new DataInputStream(new ByteArrayInputStream(decoded.body()));
            DamageStateSnapshot snapshot = readSnapshot(in, decoded.version());
            if (in.available() != 0) {
                throw new CorruptDamageDataException("damage body has trailing bytes");
            }
            return snapshot;
        } catch (EOFException truncated) {
            throw new CorruptDamageDataException("damage data is truncated", truncated);
        } catch (IOException failed) {
            throw new CorruptDamageDataException("failed to read damage data", failed);
        } catch (IllegalArgumentException malformed) {
            throw new CorruptDamageDataException("damage data is malformed", malformed);
        }
    }

    static byte[] frame(int version, byte[] body) {
        ByteArrayOutputStream payloadBytes = new ByteArrayOutputStream();
        try (DataOutputStream out = new DataOutputStream(payloadBytes)) {
            out.writeInt(version);
            out.write(body);
        } catch (IOException impossible) {
            throw new AssertionError("writing in memory cannot fail", impossible);
        }
        byte[] payload = payloadBytes.toByteArray();
        CRC32 checksum = new CRC32();
        checksum.update(payload);
        ByteArrayOutputStream framed = new ByteArrayOutputStream();
        try (DataOutputStream out = new DataOutputStream(framed)) {
            out.writeLong(checksum.getValue());
            out.write(payload);
        } catch (IOException impossible) {
            throw new AssertionError("writing in memory cannot fail", impossible);
        }
        return framed.toByteArray();
    }

    private static void writeSnapshot(DataOutputStream out, DamageStateSnapshot snapshot, int version)
            throws IOException {
        out.writeLong(snapshot.ship().value());
        out.writeLong(snapshot.generation());
        out.writeLong(snapshot.nextQueueId());
        out.writeLong(snapshot.nextAttemptSequence());
        out.writeLong(snapshot.lastAcceptedSequence());
        out.writeLong(snapshot.lastCommittedQueueId());
        out.writeInt(snapshot.integrity().size());
        for (DamageIntegrityEntry entry : snapshot.integrity()) {
            writeCell(out, entry.cell());
            writeBlockType(out, entry.type());
            out.writeInt(entry.maximum());
            out.writeInt(entry.remaining());
        }
        out.writeInt(snapshot.queued().size());
        for (QueuedDamage queued : snapshot.queued()) {
            writeQueued(out, queued, version);
        }
    }

    private static DamageStateSnapshot readSnapshot(DataInputStream in, int version)
            throws IOException {
        ShipKey ship = new ShipKey(in.readLong());
        long generation = in.readLong();
        long nextQueueId = in.readLong();
        long nextAttemptSequence = in.readLong();
        long lastAcceptedSequence = in.readLong();
        long lastCommittedQueueId = in.readLong();
        int integrityCount = boundedCount(
                in.readInt(), MAX_INTEGRITY_ENTRIES, "integrity entry");
        List<DamageIntegrityEntry> integrity = new ArrayList<>(integrityCount);
        for (int i = 0; i < integrityCount; i++) {
            integrity.add(new DamageIntegrityEntry(
                    readCell(in), readBlockType(in), in.readInt(), in.readInt()));
        }
        int queueCount = boundedCount(in.readInt(), MAX_QUEUE_ENTRIES, "queue entry");
        List<QueuedDamage> queue = new ArrayList<>(queueCount);
        for (int i = 0; i < queueCount; i++) {
            queue.add(readQueued(in, version));
        }
        return new DamageStateSnapshot(
                DamageStateSnapshot.SCHEMA_VERSION,
                ship,
                generation,
                nextQueueId,
                nextAttemptSequence,
                lastAcceptedSequence,
                lastCommittedQueueId,
                integrity,
                queue);
    }

    private static void writeQueued(DataOutputStream out, QueuedDamage queued, int version) throws IOException {
        out.writeLong(queued.id());
        writeRequest(out, queued.request(), version);
        writeModelPoint(out, queued.localImpact());
        writeModelPoint(out, queued.localOrigin());
        writeOptionalModelVector(out, queued.localIncoming());
        out.writeBoolean(queued.internalCell().isPresent());
        if (queued.internalCell().isPresent()) {
            writeCell(out, queued.internalCell().orElseThrow());
        }
        out.writeLong(queued.eligibleTick());
        out.writeInt(queued.attempts());
        out.writeBoolean(queued.localBlastCentre().isPresent());
        if (queued.localBlastCentre().isPresent()) {
            writeModelPoint(out, queued.localBlastCentre().orElseThrow());
        }
        if (version >= 11) {
            out.writeBoolean(queued.localCarryCentre().isPresent());
            if (queued.localCarryCentre().isPresent()) {
                writeModelPoint(out, queued.localCarryCentre().orElseThrow());
            }
        }
    }

    private static QueuedDamage readQueued(DataInputStream in, int version) throws IOException {
        long id = in.readLong();
        DamageRequest request = readRequest(in, version);
        ModelPoint localImpact = readModelPoint(in);
        ModelPoint localOrigin = version >= 3 ? readModelPoint(in) : localImpact;
        Optional<ModelVector> localIncoming = readOptionalModelVector(in);
        Optional<BlockCell> internalCell = in.readBoolean()
                ? Optional.of(readCell(in)) : Optional.empty();
        long eligible = in.readLong();
        int attempts = in.readInt();
        Optional<ModelPoint> localBlastCentre = version >= 6 && in.readBoolean()
                ? Optional.of(readModelPoint(in)) : Optional.empty();
        Optional<ModelPoint> localCarryCentre = version >= 11 && in.readBoolean()
                ? Optional.of(readModelPoint(in)) : Optional.empty();
        return new QueuedDamage(
                id,
                request,
                localImpact,
                localOrigin,
                localIncoming,
                internalCell,
                eligible,
                attempts,
                localBlastCentre,
                localCarryCentre);
    }

    private static void writeRequest(DataOutputStream out, DamageRequest request, int version)
            throws IOException {
        out.writeLong(request.ship().ship().value());
        out.writeLong(request.ship().epoch().value());
        out.writeLong(request.frameVersion());
        writeWorldPoint(out, request.impact());
        writeWorldPoint(out, request.origin());
        out.writeBoolean(request.incoming().isPresent());
        if (request.incoming().isPresent()) {
            WorldVector vector = request.incoming().orElseThrow();
            out.writeDouble(vector.x());
            out.writeDouble(vector.y());
            out.writeDouble(vector.z());
        }
        out.writeInt(request.energy());
        out.writeInt(request.attackerFrequencyDeciGhz());
        out.writeInt(request.kind().ordinal());
        out.writeInt(request.ingress().ordinal());
        out.writeInt(request.blastRadiusCells());
        out.writeInt(request.maxTravelCells());
        out.writeUTF(request.causeRef());
        out.writeLong(request.sequence());
        out.writeBoolean(request.provenance().isPresent());
        if (request.provenance().isPresent()) {
            DamageProvenance provenance = request.provenance().orElseThrow();
            out.writeLong(provenance.actor().value());
            out.writeBoolean(provenance.sourceShip().isPresent());
            if (provenance.sourceShip().isPresent()) {
                out.writeLong(provenance.sourceShip().orElseThrow().value());
            }
            out.writeBoolean(provenance.stationSession().isPresent());
            if (provenance.stationSession().isPresent()) {
                SessionKey session = provenance.stationSession().orElseThrow();
                out.writeLong(session.session());
                out.writeLong(session.incarnation());
            }
            if (version >= 7) {
                out.writeBoolean(provenance.contact().isPresent());
                if (provenance.contact().isPresent()) {
                    writeContact(out, provenance.contact().orElseThrow());
                }
            }
        }
        out.writeBoolean(request.blastCentre().isPresent());
        if (request.blastCentre().isPresent()) {
            writeWorldPoint(out, request.blastCentre().orElseThrow());
        }
        out.writeBoolean(request.blastShell().isPresent());
        if (request.blastShell().isPresent()) {
            out.writeInt(request.blastShell().orElseThrow().innerDistSq());
            out.writeInt(request.blastShell().orElseThrow().outerDistSq());
        }
        if (version >= 8) {
            out.writeByte(request.shieldSource().wireId());
        }
        if (version >= 9) {
            out.writeBoolean(request.rayEntry().isPresent());
            if (request.rayEntry().isPresent()) writeWorldPoint(out, request.rayEntry().get());
            out.writeBoolean(request.blastCrew().isPresent());
            if (request.blastCrew().isPresent()) {
                var ids = new java.util.TreeSet<>(request.blastCrew().get());
                out.writeByte(ids.size());
                for (var id : ids) {
                    out.writeLong(id.getMostSignificantBits());
                    out.writeLong(id.getLeastSignificantBits());
                }
            }
        }
        if (version >= 10) out.writeByte(request.rayContactsLeft());
        if (version >= 11) {
            out.writeBoolean(request.carryCentre().isPresent());
            if (request.carryCentre().isPresent()) {
                writeWorldPoint(out, request.carryCentre().orElseThrow());
            }
        }
    }

    private static DamageRequest readRequest(DataInputStream in, int version) throws IOException {
        ShipHandle ship = new ShipHandle(
                new ShipKey(in.readLong()), new ShipEpoch(in.readLong()));
        long frameVersion = in.readLong();
        WorldPoint impact = readWorldPoint(in);
        WorldPoint origin = version >= 3 ? readWorldPoint(in) : impact;
        Optional<WorldVector> incoming = in.readBoolean()
                ? Optional.of(new WorldVector(in.readDouble(), in.readDouble(), in.readDouble()))
                : Optional.empty();
        int energy = in.readInt();
        int frequency = in.readInt();
        DamageKind kind = ordinal(DamageKind.values(), in.readInt(), "damage kind");
        if (kind == DamageKind.CONTACT) {
            throw new CorruptDamageDataException("CONTACT plans cannot be restored as queued weapon requests");
        }
        int ingressOrdinal = in.readInt();
        DamageIngress ingress = version < 3 && ingressOrdinal == 0
                ? DamageIngress.LEGACY_EXTERNAL
                : ordinal(DamageIngress.values(), ingressOrdinal, "damage ingress");
        if (version < 9 && ingress == DamageIngress.INTERNAL_RAY_SUFFIX) {
            throw new IllegalArgumentException("unexpected ray continuation in old damage snapshot");
        }
        int radius = in.readInt();
        int range = in.readInt();
        String cause = in.readUTF();
        long sequence = in.readLong();
        Optional<DamageProvenance> provenance = Optional.empty();
        if (version >= 2 && in.readBoolean()) {
            ActorKey actor = new ActorKey(in.readLong());
            Optional<ShipKey> sourceShip = version >= 4
                    ? in.readBoolean() ? Optional.of(new ShipKey(in.readLong())) : Optional.empty()
                    : Optional.of(new ShipKey(in.readLong()));
            Optional<SessionKey> station = in.readBoolean()
                    ? Optional.of(new SessionKey(in.readLong(), in.readLong()))
                    : Optional.empty();
            Optional<ContactSource> contact = version >= 7 && in.readBoolean()
                    ? Optional.of(readContact(in)) : Optional.empty();
            provenance = Optional.of(new DamageProvenance(actor, sourceShip, station, contact));
        }
        Optional<WorldPoint> blastCentre = version >= 5 && in.readBoolean()
                ? Optional.of(readWorldPoint(in)) : Optional.empty();
        Optional<dev.voidcraft.model.damage.BlastShell> blastShell = version >= 6 && in.readBoolean()
                ? Optional.of(new dev.voidcraft.model.damage.BlastShell(in.readInt(), in.readInt()))
                : Optional.empty();
        ShieldHitSource shieldSource = version >= 8
                ? ShieldHitSource.fromWireId(in.readUnsignedByte()) : ShieldHitSource.OTHER;
        Optional<WorldPoint> entry = version >= 9 && in.readBoolean()
                ? Optional.of(readWorldPoint(in)) : Optional.empty();
        Optional<java.util.Set<java.util.UUID>> crew = Optional.empty();
        if (version >= 9 && in.readBoolean()) {
            int size = in.readUnsignedByte();
            if (size > dev.voidcraft.model.damage.PersonnelCombatTuning.MAX_BODIES_PER_SHOT) {
                throw new IOException("Oversized blast crew");
            }
            var ids = new java.util.HashSet<java.util.UUID>();
            for (int i = 0; i < size; i++) {
                if (!ids.add(new java.util.UUID(in.readLong(), in.readLong()))) {
                    throw new IOException("Duplicate blast crew member");
                }
            }
            crew = Optional.of(ids);
        }
        int contactsLeft = version >= 10 ? in.readUnsignedByte()
                : dev.voidcraft.model.damage.PersonnelCombatTuning.MAX_BODIES_PER_SHOT;
        Optional<WorldPoint> carryCentre = version >= 11 && in.readBoolean()
                ? Optional.of(readWorldPoint(in)) : Optional.empty();
        return new DamageRequest(
                ship,
                frameVersion,
                impact,
                origin,
                incoming,
                energy,
                frequency,
                kind,
                ingress,
                radius,
                range,
                cause,
                sequence,
                provenance,
                blastCentre,
                blastShell,
                shieldSource,
                entry,
                crew,
                contactsLeft,
                carryCentre);
    }

    private static void writeContact(DataOutputStream out, ContactSource source) throws IOException {
        out.writeUTF(source.dimension().namespace());
        out.writeUTF(source.dimension().path());
        out.writeBoolean(source.otherShip().isPresent());
        if (source.otherShip().isPresent()) {
            ShipHandle other = source.otherShip().orElseThrow();
            out.writeLong(other.ship().value());
            out.writeLong(other.epoch().value());
        } else {
            writeCell(out, source.terrainCell().orElseThrow());
        }
    }

    private static ContactSource readContact(DataInputStream in) throws IOException {
        var dimension = new DimensionKey(in.readUTF(), in.readUTF());
        if (in.readBoolean()) {
            var handle = new ShipHandle(new ShipKey(in.readLong()), new ShipEpoch(in.readLong()));
            return ContactSource.ship(dimension, handle);
        }
        return ContactSource.terrain(dimension, readCell(in));
    }

    private static void writeBlockType(DataOutputStream out, BlockTypeId type) throws IOException {
        out.writeUTF(type.namespace());
        out.writeUTF(type.path());
    }

    private static BlockTypeId readBlockType(DataInputStream in) throws IOException {
        return new BlockTypeId(in.readUTF(), in.readUTF());
    }

    private static void writeCell(DataOutputStream out, BlockCell cell) throws IOException {
        out.writeInt(cell.x());
        out.writeInt(cell.y());
        out.writeInt(cell.z());
    }

    private static BlockCell readCell(DataInputStream in) throws IOException {
        return new BlockCell(in.readInt(), in.readInt(), in.readInt());
    }

    private static void writeWorldPoint(DataOutputStream out, WorldPoint point) throws IOException {
        out.writeDouble(point.x());
        out.writeDouble(point.y());
        out.writeDouble(point.z());
    }

    private static WorldPoint readWorldPoint(DataInputStream in) throws IOException {
        return new WorldPoint(in.readDouble(), in.readDouble(), in.readDouble());
    }

    private static void writeModelPoint(DataOutputStream out, ModelPoint point) throws IOException {
        out.writeDouble(point.x());
        out.writeDouble(point.y());
        out.writeDouble(point.z());
    }

    private static ModelPoint readModelPoint(DataInputStream in) throws IOException {
        return new ModelPoint(in.readDouble(), in.readDouble(), in.readDouble());
    }

    private static void writeOptionalModelVector(
            DataOutputStream out, Optional<ModelVector> optional) throws IOException {
        out.writeBoolean(optional.isPresent());
        if (optional.isPresent()) {
            ModelVector vector = optional.orElseThrow();
            out.writeDouble(vector.x());
            out.writeDouble(vector.y());
            out.writeDouble(vector.z());
        }
    }

    private static Optional<ModelVector> readOptionalModelVector(DataInputStream in)
            throws IOException {
        return in.readBoolean()
                ? Optional.of(new ModelVector(in.readDouble(), in.readDouble(), in.readDouble()))
                : Optional.empty();
    }

    private static int boundedCount(int count, int maximum, String label) {
        if (count < 0 || count > maximum) {
            throw new CorruptDamageDataException(label + " count out of range: " + count);
        }
        return count;
    }

    private static <T> T ordinal(T[] values, int index, String label) {
        if (index < 0 || index >= values.length) {
            throw new CorruptDamageDataException("unknown " + label + " ordinal " + index);
        }
        return values[index];
    }

    private static Decoded decodeFrame(byte[] bytes) {
        if (bytes.length > MAX_FILE_BYTES) {
            throw new CorruptDamageDataException("damage data exceeds the bounded file size");
        }
        if (bytes.length < CHECKSUM_BYTES + Integer.BYTES) {
            throw new CorruptDamageDataException("damage data is too short");
        }
        try {
            DataInputStream in = new DataInputStream(new ByteArrayInputStream(bytes));
            long expected = in.readLong();
            byte[] payload = in.readAllBytes();
            CRC32 checksum = new CRC32();
            checksum.update(payload);
            if (checksum.getValue() != expected) {
                throw new CorruptDamageDataException("damage checksum mismatch");
            }
            DataInputStream payloadIn = new DataInputStream(new ByteArrayInputStream(payload));
            return new Decoded(payloadIn.readInt(), payloadIn.readAllBytes());
        } catch (EOFException truncated) {
            throw new CorruptDamageDataException("damage data is truncated", truncated);
        } catch (IOException failed) {
            throw new CorruptDamageDataException("failed to read damage data", failed);
        }
    }

    private record Decoded(int version, byte[] body) {
    }
}
