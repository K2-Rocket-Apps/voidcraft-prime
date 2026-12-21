package dev.voidcraft.model.collision;

import dev.voidcraft.model.damage.ContactSource;
import dev.voidcraft.model.ship.ShipEpoch;
import dev.voidcraft.model.space.Rotation;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.zip.CRC32;

/**
 * The on-disk form of one shard of contact episodes (Issue #647, A4): {@code <world>/voidcraft/collision/
 * ship-<key>.episodes} holds every open episode whose participant A is that ship.
 *
 * <p>Layout: the magic {@code VCCE}, a schema version, the shard's ship key, a count, the episodes, then a CRC32 of
 * every byte before it. Every amount is a {@code long}; geometry is written as the exact bits of its doubles, so a
 * round trip is bit for bit. Decoding refuses, never repairs: a short, long, oversized or bit-flipped file is
 * {@link CorruptEpisodeFileException}, a newer schema is {@link NewerEpisodeSchemaException} (the caller leaves it
 * byte for byte), and a record that does not balance is refused by {@link EpisodeRecord}'s own checks.
 */
public final class ContactEpisodeCodec {

    /** The schema this build writes and reads. */
    public static final short VERSION = 3;
    /** The schema before Issue #664 (B6) stored each episode's contact authorization; read as an impact. */
    public static final short VERSION_WITHOUT_AUTHORIZATION = 1;
    /** The largest shard file this build reads or writes. */
    public static final int MAX_BYTES = 32 * 1024 * 1024;
    /** The most episodes one shard holds. */
    public static final int MAX_EPISODES = 64;

    private static final int MAGIC = 0x56434345;
    private static final int MAX_STRING = 256;

    private ContactEpisodeCodec() {
    }

    /** A shard that cannot be read. */
    public static final class CorruptEpisodeFileException extends Exception {
        private static final long serialVersionUID = 1L;

        public CorruptEpisodeFileException(String message) {
            super(message);
        }
    }

    /** A shard written by a newer build: left exactly as it is. */
    public static final class NewerEpisodeSchemaException extends Exception {
        private static final long serialVersionUID = 1L;

        public NewerEpisodeSchemaException(String message) {
            super(message);
        }
    }

    /**
     * @param shard the shard's ship, which must be every record's participant A
     * @param episodes the episodes, at most {@link #MAX_EPISODES}
     * @return the bytes
     * @throws IllegalArgumentException when a record belongs to another shard, or the shard exceeds its bounds
     */
    public static byte[] encode(ShipKey shard, List<EpisodeRecord> episodes) {
        Objects.requireNonNull(shard, "shard");
        if (episodes.size() > MAX_EPISODES) {
            throw new IllegalArgumentException("a shard holds at most " + MAX_EPISODES + " episodes");
        }
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (DataOutputStream out = new DataOutputStream(bytes)) {
            out.writeInt(MAGIC);
            out.writeShort(VERSION);
            out.writeLong(shard.value());
            out.writeInt(episodes.size());
            for (EpisodeRecord episode : episodes) {
                if (!episode.id().a().equals(shard)) {
                    throw new IllegalArgumentException(episode.id() + " does not belong to the shard of " + shard);
                }
                write(out, episode);
            }
            CRC32 crc = new CRC32();
            byte[] body = bytes.toByteArray();
            crc.update(body);
            out.writeInt((int) crc.getValue());
        } catch (IOException impossible) {
            throw new UncheckedIOException(impossible);
        }
        byte[] result = bytes.toByteArray();
        if (result.length > MAX_BYTES) {
            throw new IllegalArgumentException("shard of " + shard + " would be " + result.length + " bytes");
        }
        return result;
    }

    /**
     * @param expected the ship the file is named after
     * @param data the file's bytes
     * @return the episodes
     * @throws CorruptEpisodeFileException when the file cannot be believed
     * @throws NewerEpisodeSchemaException when a newer build wrote it
     */
    public static List<EpisodeRecord> decode(ShipKey expected, byte[] data)
            throws CorruptEpisodeFileException, NewerEpisodeSchemaException {
        Objects.requireNonNull(expected, "expected");
        Objects.requireNonNull(data, "data");
        if (data.length > MAX_BYTES) {
            throw new CorruptEpisodeFileException("shard is " + data.length + " bytes, above " + MAX_BYTES);
        }
        if (data.length < 22) {
            throw new CorruptEpisodeFileException("shard is truncated (" + data.length + " bytes)");
        }
        try (DataInputStream in = new DataInputStream(new ByteArrayInputStream(data))) {
            if (in.readInt() != MAGIC) {
                throw new CorruptEpisodeFileException("not a contact episode shard");
            }
            short version = in.readShort();
            if (version > VERSION) {
                throw new NewerEpisodeSchemaException("schema " + version + " is newer than " + VERSION);
            }
            if (version < VERSION_WITHOUT_AUTHORIZATION) {
                throw new CorruptEpisodeFileException("unknown schema " + version);
            }
            CRC32 crc = new CRC32();
            crc.update(data, 0, data.length - 4);
            int stored = ((data[data.length - 4] & 0xff) << 24) | ((data[data.length - 3] & 0xff) << 16)
                    | ((data[data.length - 2] & 0xff) << 8) | (data[data.length - 1] & 0xff);
            if (stored != (int) crc.getValue()) {
                throw new CorruptEpisodeFileException("checksum mismatch");
            }
            long shard = in.readLong();
            if (shard != expected.value()) {
                throw new CorruptEpisodeFileException("file named for " + expected + " holds ship#" + shard);
            }
            int count = in.readInt();
            if (count < 0 || count > MAX_EPISODES) {
                throw new CorruptEpisodeFileException("episode count " + count + " out of range");
            }
            List<EpisodeRecord> episodes = new ArrayList<>(count);
            for (int i = 0; i < count; i++) {
                EpisodeRecord episode = read(in, version);
                if (!episode.id().a().equals(expected)) {
                    throw new CorruptEpisodeFileException(episode.id() + " does not belong to " + expected);
                }
                episodes.add(episode);
            }
            if (in.available() != 4) {
                throw new CorruptEpisodeFileException("trailing bytes after the episodes");
            }
            return List.copyOf(episodes);
        } catch (IOException | RuntimeException unreadable) {
            throw new CorruptEpisodeFileException("unreadable shard: " + unreadable);
        }
    }

    private static void write(DataOutputStream out, EpisodeRecord e) throws IOException {
        EpisodeId id = e.id();
        writeString(out, id.dimension().namespace());
        writeString(out, id.dimension().path());
        out.writeLong(id.a().value());
        out.writeLong(id.b().map(ShipKey::value).orElse(0L));
        out.writeLong(id.generation());
        out.writeLong(id.ordinal());
        out.writeLong(id.firstCallback());
        writeCell(out, id.anchorA());
        out.writeLong(e.a().epoch().value());
        out.writeLong(e.b().map(handle -> handle.epoch().value()).orElse(0L));
        out.writeByte(e.state().ordinal());
        out.writeByte(e.held().ordinal());
        out.writeByte(e.patches().size());
        for (EpisodeRecord.Patch patch : e.patches()) {
            writeCell(out, patch.cellA());
            writeTriple(out, patch.pointA().x(), patch.pointA().y(), patch.pointA().z());
            writeCell(out, patch.cellB());
            out.writeBoolean(patch.pointB().isPresent());
            if (patch.pointB().isPresent()) {
                ModelPoint p = patch.pointB().get();
                writeTriple(out, p.x(), p.y(), p.z());
            }
            writeTriple(out, patch.world().x(), patch.world().y(), patch.world().z());
            writeTriple(out, patch.normal().x(), patch.normal().y(), patch.normal().z());
        }
        writeMark(out, e.first());
        writeMark(out, e.last());
        writeMark(out, e.watermark());
        out.writeInt(e.apart());
        out.writeBoolean(e.separated());
        out.writeBoolean(e.armed());
        out.writeLong(e.pulses());
        out.writeLong(e.continuing());
        out.writeByte(e.entries().size());
        for (EpisodeRecord.Entry entry : e.entries()) {
            out.writeByte(entry.type().ordinal());
            out.writeLong(entry.pulse());
            writeMark(out, entry.source());
            out.writeLong(entry.joules());
            out.writeLong(entry.capped());
            out.writeByte(entry.basis().ordinal());
            out.writeInt(entry.patches());
        }
        out.writeByte(e.slices().size());
        for (EpisodeRecord.Slice slice : e.slices()) {
            out.writeLong(slice.sequence());
            out.writeLong(slice.toA());
            out.writeLong(slice.toB());
            out.writeByte(slice.state().ordinal());
            out.writeLong(slice.consumedA());
            out.writeLong(slice.consumedB());
            out.writeLong(slice.refused());
            out.writeLong(slice.euA());
            out.writeLong(slice.euB());
            out.writeInt(slice.calibrationVersion());
            out.writeLong(slice.tick());
        }
        out.writeLong(e.nextSlice());
        WorkLedger ledger = e.ledger();
        out.writeLong(ledger.generated());
        out.writeLong(ledger.pending());
        out.writeLong(ledger.reserved());
        out.writeLong(ledger.consumed());
        for (WorkLedger.ReleaseReason reason : WorkLedger.ReleaseReason.values()) {
            if (reason.ordinal() <= WorkLedger.ReleaseReason.DORMANT_EXPIRED.ordinal()) {
                out.writeLong(ledger.released(reason));
            }
        }
        out.writeLong(e.sequence());
        out.writeByte(e.history().size());
        for (EpisodeRecord.Transition transition : e.history()) {
            out.writeLong(transition.sequence());
            out.writeByte(transition.from().ordinal());
            out.writeByte(transition.to().ordinal());
            out.writeByte(transition.reason().ordinal());
            out.writeLong(transition.tick());
            writeMark(out, transition.at());
        }
        out.writeLong(e.openedTick());
        out.writeLong(e.progressTick());
        out.writeLong(e.dormantSince());
        ContactAuthorization authorization = e.authorization();
        out.writeByte(authorization.kind().ordinal());
        out.writeByte(authorization.cause().ordinal());
        out.writeDouble(authorization.tolerance());
        out.writeDouble(authorization.closingSpeed());
        out.writeBoolean(authorization.exceeded());
        out.writeLong(ledger.released(WorkLedger.ReleaseReason.RESPONSE_LIMIT));
        out.writeLong(ledger.released(WorkLedger.ReleaseReason.RESISTED));
        out.writeBoolean(e.progress().isPresent());
        if (e.progress().isPresent()) {
            var progress = e.progress().get();
            out.writeLong(progress.allowance());
            writeSide(out, progress.a());
            writeSide(out, progress.b());
        }
    }

    private static void writeSide(DataOutputStream out, Optional<CrushProgress.Side> side) throws IOException {
        out.writeBoolean(side.isPresent());
        if (side.isEmpty()) { return; }
        var wave = side.get();
        out.writeByte(wave.ordinal());
        var r = wave.orientation();
        writeTriple(out, r.x(), r.y(), r.z());
        out.writeDouble(r.w());
        out.writeLong(wave.frameVersion());
        out.writeByte(wave.responsibility().ordinal());
        writeTriple(out, wave.centre().x(), wave.centre().y(), wave.centre().z());
        writeTriple(out, wave.area(), wave.closing(), wave.force());
        out.writeDouble(wave.pressure());
        out.writeBoolean(wave.opening());
        out.writeShort(wave.layer());
        out.writeShort(wave.waiting().size());
        for (var candidate : wave.waiting()) {
            var cell = candidate.cell();
            out.writeByte(candidate.faces());
            out.writeShort(cell.x() - (int) wave.centre().x());
            out.writeShort(cell.y() - (int) wave.centre().y());
            out.writeShort(cell.z() - (int) wave.centre().z());
        }
    }

    private static Optional<CrushProgress.Side> readSide(DataInputStream in) throws IOException {
        if (!in.readBoolean()) { return Optional.empty(); }
        int ordinal = in.readUnsignedByte();
        var rotation = new Rotation(in.readDouble(), in.readDouble(), in.readDouble(), in.readDouble());
        long frame = in.readLong();
        var role = pick(ContactSource.Responsibility.values(), in.readUnsignedByte());
        var centre = new ModelPoint(in.readDouble(), in.readDouble(), in.readDouble());
        double area = in.readDouble();
        double speed = in.readDouble();
        double force = in.readDouble();
        double pressure = in.readDouble();
        boolean opening = in.readBoolean();
        int layer = in.readUnsignedShort();
        int count = bounded(in.readUnsignedShort(), CrushProgress.Side.MAX_WAITING);
        List<CrushProgress.Candidate> cells = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            int mask = in.readUnsignedByte();
            var cell = new BlockCell((int) centre.x() + in.readShort(), (int) centre.y() + in.readShort(),
                    (int) centre.z() + in.readShort());
            cells.add(new CrushProgress.Candidate(cell, mask));
        }
        return Optional.of(new CrushProgress.Side(ordinal, rotation, frame, role, centre, area, speed, force,
                layer, pressure, opening, cells));
    }

    private static EpisodeRecord read(DataInputStream in, short version) throws IOException {
        DimensionKey dimension = new DimensionKey(readString(in), readString(in));
        ShipKey a = new ShipKey(in.readLong());
        long bValue = in.readLong();
        Optional<ShipKey> b = bValue == 0 ? Optional.empty() : Optional.of(new ShipKey(bValue));
        EpisodeId id = new EpisodeId(dimension, a, b, in.readLong(), in.readLong(), in.readLong(), readCell(in));
        ShipHandle handleA = new ShipHandle(a, new ShipEpoch(in.readLong()));
        long epochB = in.readLong();
        Optional<ShipHandle> handleB = b.map(key -> new ShipHandle(key, new ShipEpoch(epochB)));
        if (b.isEmpty() && epochB != 0) {
            throw new IOException("terrain carries an epoch");
        }
        EpisodeState state = pick(EpisodeState.values(), in.readUnsignedByte());
        EpisodeState held = pick(EpisodeState.values(), in.readUnsignedByte());
        int patchCount = bounded(in.readUnsignedByte(), EpisodeRecord.MAX_PATCHES);
        List<EpisodeRecord.Patch> patches = new ArrayList<>(patchCount);
        for (int i = 0; i < patchCount; i++) {
            BlockCell cellA = readCell(in);
            ModelPoint pointA = new ModelPoint(in.readDouble(), in.readDouble(), in.readDouble());
            BlockCell cellB = readCell(in);
            Optional<ModelPoint> pointB = in.readBoolean()
                    ? Optional.of(new ModelPoint(in.readDouble(), in.readDouble(), in.readDouble()))
                    : Optional.empty();
            WorldPoint world = new WorldPoint(in.readDouble(), in.readDouble(), in.readDouble());
            WorldVector normal = new WorldVector(in.readDouble(), in.readDouble(), in.readDouble());
            patches.add(new EpisodeRecord.Patch(cellA, pointA, cellB, pointB, world, normal));
        }
        EpisodeRecord.Mark first = readMark(in);
        EpisodeRecord.Mark last = readMark(in);
        EpisodeRecord.Mark watermark = readMark(in);
        int apart = in.readInt();
        boolean separated = in.readBoolean();
        boolean armed = in.readBoolean();
        long pulses = in.readLong();
        long continuing = in.readLong();
        int entryCount = bounded(in.readUnsignedByte(), EpisodeRecord.MAX_ENTRIES);
        List<EpisodeRecord.Entry> entries = new ArrayList<>(entryCount);
        for (int i = 0; i < entryCount; i++) {
            entries.add(new EpisodeRecord.Entry(pick(EpisodeRecord.EntryType.values(), in.readUnsignedByte()),
                    in.readLong(), readMark(in), in.readLong(), in.readLong(),
                    pick(ContactTrace.Basis.values(), in.readUnsignedByte()), in.readInt()));
        }
        int sliceCount = bounded(in.readUnsignedByte(), EpisodeRecord.MAX_SLICES);
        List<EpisodeRecord.Slice> slices = new ArrayList<>(sliceCount);
        for (int i = 0; i < sliceCount; i++) {
            long sequence = in.readLong();
            long toA = in.readLong();
            long toB = in.readLong();
            EpisodeRecord.SliceState sliceState = pick(EpisodeRecord.SliceState.values(), in.readUnsignedByte());
            slices.add(new EpisodeRecord.Slice(sequence, toA, toB, sliceState, in.readLong(), in.readLong(),
                    in.readLong(), in.readLong(), in.readLong(), in.readInt(), in.readLong()));
        }
        long nextSlice = in.readLong();
        long generated = in.readLong();
        long pending = in.readLong();
        long reserved = in.readLong();
        long consumed = in.readLong();
        Map<WorkLedger.ReleaseReason, Long> released = new EnumMap<>(WorkLedger.ReleaseReason.class);
        for (WorkLedger.ReleaseReason reason : WorkLedger.ReleaseReason.values()) {
            if (reason.ordinal() <= WorkLedger.ReleaseReason.DORMANT_EXPIRED.ordinal()) {
                released.put(reason, in.readLong());
            }
        }
        long sequence = in.readLong();
        int historyCount = bounded(in.readUnsignedByte(), EpisodeRecord.MAX_HISTORY);
        List<EpisodeRecord.Transition> history = new ArrayList<>(historyCount);
        for (int i = 0; i < historyCount; i++) {
            history.add(new EpisodeRecord.Transition(in.readLong(), pick(EpisodeState.values(), in.readUnsignedByte()),
                    pick(EpisodeState.values(), in.readUnsignedByte()),
                    pick(EpisodeReason.values(), in.readUnsignedByte()), in.readLong(), readMark(in)));
        }
        long openedTick = in.readLong();
        long progressTick = in.readLong();
        long dormantSince = in.readLong();
        ContactAuthorization authorization = ContactAuthorization.LEGACY;
        if (version >= 2) {
            authorization = new ContactAuthorization(pick(ContactAuthorization.Kind.values(), in.readUnsignedByte()),
                    pick(ContactAuthorization.Cause.values(), in.readUnsignedByte()), in.readDouble(),
                    in.readDouble(), in.readBoolean());
        }
        if (version >= 3) {
            released.put(WorkLedger.ReleaseReason.RESPONSE_LIMIT, in.readLong());
            released.put(WorkLedger.ReleaseReason.RESISTED, in.readLong());
        }
        Optional<CrushProgress> progress = version >= 3 && in.readBoolean()
                ? Optional.of(new CrushProgress(in.readLong(), readSide(in), readSide(in))) : Optional.empty();
        WorkLedger ledger = new WorkLedger(generated, pending, reserved, consumed, released);
        return new EpisodeRecord(id, handleA, handleB, state, held, patches, first, last, watermark, apart,
                separated, armed, pulses, continuing, entries, slices, nextSlice, ledger, sequence, history,
                openedTick, progressTick, dormantSince, authorization, progress);
    }

    private static <T> T pick(T[] values, int ordinal) throws IOException {
        if (ordinal >= values.length) {
            throw new IOException("unknown constant " + ordinal);
        }
        return values[ordinal];
    }

    private static int bounded(int count, int max) throws IOException {
        if (count > max) {
            throw new IOException("count " + count + " above " + max);
        }
        return count;
    }

    private static void writeString(DataOutputStream out, String value) throws IOException {
        if (value.length() > MAX_STRING) {
            throw new IllegalArgumentException("string too long");
        }
        out.writeUTF(value);
    }

    private static String readString(DataInputStream in) throws IOException {
        String value = in.readUTF();
        if (value.length() > MAX_STRING) {
            throw new IOException("string too long");
        }
        return value;
    }

    private static void writeCell(DataOutputStream out, BlockCell cell) throws IOException {
        out.writeInt(cell.x());
        out.writeInt(cell.y());
        out.writeInt(cell.z());
    }

    private static BlockCell readCell(DataInputStream in) throws IOException {
        return new BlockCell(in.readInt(), in.readInt(), in.readInt());
    }

    private static void writeTriple(DataOutputStream out, double x, double y, double z) throws IOException {
        out.writeDouble(x);
        out.writeDouble(y);
        out.writeDouble(z);
    }

    private static void writeMark(DataOutputStream out, EpisodeRecord.Mark mark) throws IOException {
        out.writeLong(mark.generation());
        out.writeLong(mark.callback());
    }

    private static EpisodeRecord.Mark readMark(DataInputStream in) throws IOException {
        return new EpisodeRecord.Mark(in.readLong(), in.readLong());
    }
}
