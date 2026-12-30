package dev.voidcraft.contract.sensor;

import dev.voidcraft.contract.lock.LockProjection;
import dev.voidcraft.contract.pointdefense.PointDefenseProjection;
import dev.voidcraft.model.ewar.InterferenceBand;
import dev.voidcraft.model.lock.LockCause;
import dev.voidcraft.model.lock.LockState;
import dev.voidcraft.model.sensor.ContactToken;
import dev.voidcraft.model.sensor.ScanTier;
import dev.voidcraft.model.sensor.SubsystemClass;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalInt;

/**
 * The Science-picture wire format: {@link ScienceProjection} to bytes and back.
 *
 * <p>The disclosed-contact section is not reserialized here — it is {@link ContactPayloadCodec}'s
 * own encoding, embedded length-prefixed, so the one place that already enforces the
 * {@code DisclosureMatrix} boundary for contacts stays the only place that does. This codec adds
 * only the sections the replication projectors produce, which carry no field the matrix governs: a
 * scan-progress band is a pure function of an already-disclosed tier and confidence, a solution
 * summary is validated by {@link TargetSolutionProjection}'s own constructor, and a lock is
 * validated by {@link LockProjection}'s.
 *
 * <p>Decoding is strict and bounded before it is trusting, exactly like {@link ContactPayloadCodec}:
 * every count is checked against a cap before anything is allocated, every enum arrives as a
 * range-checked ordinal, and a crafted value is rejected by the target record's own constructor
 * rather than by this class.
 *
 * <p>Issue #36 appends two sections and bumps {@link #VERSION} for them: the observer's own locks,
 * and their own suite's interference band. Both are counted and bounded the same way — the lock
 * count is a bounded {@code int}, not a raw byte, because a count written as a byte with no upper
 * bound silently truncates a list instead of refusing it, which is the review finding ADR-0039's
 * Decision D13 records and the reason this codec writes no unbounded count anywhere.
 *
 * <p>Issue #156 appends one more section and bumps {@link #VERSION} for it: how the observer's own
 * hull's point-defense array is set, as a presence flag and, when present, one unsigned byte per
 * mode. There is no count to bound, so nothing here can be made to allocate; the three bytes are
 * range-safe by construction and {@link PointDefenseProjection}'s own constructor refuses the one
 * shape that is not a report at all, an array with no mounts.
 */
public final class ScienceProjectionCodec {

    /**
     * The base report format. Only a Tactical solution using a supplementary survey uses v5.
     *
     * <p>Version 2 adds Issue #36's lock and interference sections. A version-1 payload is refused
     * rather than read as a version-2 one with two sections missing, because a report that silently
     * lost its locks would read on a console as a crew who had let go of their target.
     *
     * <p>Version 3 adds Issue #156's point-defense section, and refuses a version-2 payload for the
     * same reason: a report that silently lost it would read on a Tactical console as an array
     * with nothing armed, which is the one thing a crew under fire must not be told by omission.
     *
     * <p>Version 4 adds the aim the seat chose to its solution (plan 3.1, ADR-0191): a kind byte and an argument.
     */
    public static final int VERSION = 4;
    private static final int PAGED_TACTICAL = 5;

    /**
     * The largest embedded {@link ContactPayloadCodec} section one report may carry.
     *
     * <p>A format headroom constant checked before the section is allocated, well above what a
     * {@code KnowledgeBudget}-capped contact set could ever encode to.
     */
    public static final int MAXIMUM_KNOWLEDGE_BYTES = 64 * 1024;

    /**
     * The largest uncertainty band or band count one progress entry may carry: the ceiling an
     * unsigned byte can hold. {@link ScanProgressProjection}'s own constructor only enforces a
     * positive band count, so this codec — not that record — is where a value too wide for its
     * wire width is refused before it silently truncates.
     */
    public static final int MAXIMUM_UNCERTAINTY_BAND = 255;

    private final ContactPayloadCodec knowledgeCodec = new ContactPayloadCodec();

    /**
     * Encodes one observer's whole Science picture.
     *
     * @param report the picture
     * @return the bytes
     */
    public byte[] encode(ScienceProjection report) {
        Objects.requireNonNull(report, "report");
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (DataOutputStream out = new DataOutputStream(bytes)) {
            out.writeInt(report.solution().filter(s -> s.surveyVersion() != 0).isPresent() ? PAGED_TACTICAL : VERSION);
            byte[] knowledge = knowledgeCodec.encode(report.knowledge());
            requireCount(knowledge.length, MAXIMUM_KNOWLEDGE_BYTES, "knowledge bytes");
            out.writeInt(knowledge.length);
            out.write(knowledge);
            writeProgress(out, report.progress());
            writeSolution(out, report.solution());
            writeLocks(out, report.locks());
            out.writeByte(report.interference().ordinal());
            writePointDefense(out, report.pointDefense());
        } catch (IOException cannotHappen) {
            throw new UncheckedIOException(cannotHappen);
        }
        return bytes.toByteArray();
    }

    /**
     * Decodes one observer's whole Science picture.
     *
     * @param data bytes from {@link #encode(ScienceProjection)}
     * @return the picture
     * @throws MalformedScienceProjectionException the bytes are not a valid report
     */
    public ScienceProjection decode(byte[] data) {
        Objects.requireNonNull(data, "data");
        try (DataInputStream in = new DataInputStream(new ByteArrayInputStream(data))) {
            int version = in.readInt();
            requireVersion(version);
            int knowledgeLength = requireCount(in.readInt(), MAXIMUM_KNOWLEDGE_BYTES, "knowledge bytes");
            byte[] knowledgeBytes = in.readNBytes(knowledgeLength);
            if (knowledgeBytes.length != knowledgeLength) {
                throw new IllegalArgumentException("knowledge section is shorter than declared");
            }
            KnowledgeProjection knowledge = knowledgeCodec.decode(knowledgeBytes);
            List<ScanProgressProjection> progress = readProgress(in);
            Optional<TargetSolutionProjection> solution = readSolution(in, version == PAGED_TACTICAL);
            if (version == PAGED_TACTICAL && solution.map(TargetSolutionProjection::surveyVersion).orElse(0) == 0) {
                throw new IllegalArgumentException("paged Tactical solution missing its map version");
            }
            List<LockProjection> locks = readLocks(in);
            InterferenceBand interference =
                    constant(InterferenceBand.values(), in.readUnsignedByte(), "interference");
            Optional<PointDefenseProjection> pointDefense = readPointDefense(in);
            requireExhausted(in);
            return new ScienceProjection(knowledge, progress, solution, locks, interference, pointDefense);
        } catch (IOException | IllegalArgumentException | MalformedContactPayloadException failure) {
            throw new MalformedScienceProjectionException("science report is not decodable", failure);
        }
    }

    private void writeProgress(DataOutputStream out, List<ScanProgressProjection> progress)
            throws IOException {
        requireCount(progress.size(), ContactPayloadCodec.MAXIMUM_CONTACTS, "progress");
        out.writeInt(progress.size());
        for (ScanProgressProjection entry : progress) {
            out.writeLong(entry.contact().value());
            out.writeByte(entry.tier().ordinal());
            out.writeByte(entry.deepestReachable().ordinal());
            out.writeShort(entry.progressPermille());
            requireCount(entry.uncertaintyBandCount(), MAXIMUM_UNCERTAINTY_BAND, "uncertaintyBandCount");
            requireCount(entry.uncertaintyBand(), MAXIMUM_UNCERTAINTY_BAND, "uncertaintyBand");
            out.writeByte(entry.uncertaintyBand());
            out.writeByte(entry.uncertaintyBandCount());
        }
    }

    private List<ScanProgressProjection> readProgress(DataInputStream in) throws IOException {
        int count = requireCount(in.readInt(), ContactPayloadCodec.MAXIMUM_CONTACTS, "progress");
        List<ScanProgressProjection> progress = new ArrayList<>(count);
        for (int index = 0; index < count; index++) {
            ContactToken token = new ContactToken(in.readLong());
            ScanTier tier = constant(ScanTier.values(), in.readUnsignedByte(), "tier");
            ScanTier deepestReachable = constant(ScanTier.values(), in.readUnsignedByte(), "deepestReachable");
            int progressPermille = in.readUnsignedShort();
            int uncertaintyBand = in.readUnsignedByte();
            int uncertaintyBandCount = in.readUnsignedByte();
            progress.add(new ScanProgressProjection(
                    token, tier, deepestReachable, progressPermille, uncertaintyBand, uncertaintyBandCount));
        }
        return progress;
    }

    private void writeSolution(DataOutputStream out, Optional<TargetSolutionProjection> solution)
            throws IOException {
        out.writeBoolean(solution.isPresent());
        if (solution.isEmpty()) {
            return;
        }
        TargetSolutionProjection value = solution.get();
        out.writeLong(value.contact().value());
        out.writeByte(value.tier().ordinal());
        out.writeShort(value.qualityPermille());
        out.writeInt(value.ageTicks());
        out.writeBoolean(value.subsystemIndex().isPresent());
        if (value.subsystemIndex().isPresent()) {
            if (value.surveyVersion() == 0) {
                out.writeInt(value.subsystemIndex().getAsInt());
            } else {
                out.writeByte(value.subsystemIndex().getAsInt());
                out.writeShort(value.surveyVersion());
            }
            out.writeByte(value.subsystemClass().orElseThrow().ordinal());
        }
        out.writeBoolean(value.staleSubsystem());
        out.writeByte(value.aim().kind());
        out.writeInt(value.aim().argument());
    }

    private Optional<TargetSolutionProjection> readSolution(DataInputStream in, boolean paged) throws IOException {
        if (!in.readBoolean()) {
            return Optional.empty();
        }
        ContactToken token = new ContactToken(in.readLong());
        ScanTier tier = constant(ScanTier.values(), in.readUnsignedByte(), "tier");
        int qualityPermille = in.readUnsignedShort();
        int ageTicks = in.readInt();
        boolean hasSubsystem = in.readBoolean();
        OptionalInt subsystemIndex = OptionalInt.empty();
        Optional<SubsystemClass> subsystemClass = Optional.empty();
        int surveyVersion = 0;
        if (hasSubsystem) {
            subsystemIndex = OptionalInt.of(paged ? in.readUnsignedByte() : in.readInt());
            surveyVersion = paged ? in.readUnsignedShort() : 0;
            subsystemClass =
                    Optional.of(constant(SubsystemClass.values(), in.readUnsignedByte(), "subsystemClass"));
        }
        boolean staleSubsystem = in.readBoolean();
        dev.voidcraft.model.targeting.AimSpec aim =
                dev.voidcraft.model.targeting.AimSpec.decode(in.readUnsignedByte(), in.readInt());
        return Optional.of(new TargetSolutionProjection(
                token, tier, qualityPermille, ageTicks, subsystemIndex, subsystemClass, staleSubsystem, aim,
                surveyVersion));
    }

    private void writeLocks(DataOutputStream out, List<LockProjection> locks) throws IOException {
        requireCount(locks.size(), LockProjection.MAXIMUM_PER_OBSERVER, "locks");
        out.writeInt(locks.size());
        for (LockProjection lock : locks) {
            out.writeLong(lock.contact().value());
            out.writeByte(lock.state().ordinal());
            out.writeByte(lock.cause().ordinal());
            out.writeShort(lock.deliveredQualityPermille());
            out.writeShort(lock.progressPermille());
            out.writeByte(lock.interference().ordinal());
        }
    }

    private List<LockProjection> readLocks(DataInputStream in) throws IOException {
        int count = requireCount(in.readInt(), LockProjection.MAXIMUM_PER_OBSERVER, "locks");
        List<LockProjection> locks = new ArrayList<>(count);
        for (int index = 0; index < count; index++) {
            ContactToken contact = new ContactToken(in.readLong());
            LockState state = constant(LockState.values(), in.readUnsignedByte(), "lock state");
            LockCause cause = constant(LockCause.values(), in.readUnsignedByte(), "lock cause");
            int deliveredQualityPermille = in.readUnsignedShort();
            int progressPermille = in.readUnsignedShort();
            InterferenceBand interference = constant(
                    InterferenceBand.values(), in.readUnsignedByte(), "lock interference");
            locks.add(new LockProjection(
                    contact, state, cause, deliveredQualityPermille, progressPermille, interference));
        }
        return locks;
    }

    private void writePointDefense(DataOutputStream out, Optional<PointDefenseProjection> pointDefense)
            throws IOException {
        out.writeBoolean(pointDefense.isPresent());
        if (pointDefense.isEmpty()) {
            return;
        }
        PointDefenseProjection value = pointDefense.get();
        out.writeByte(value.off());
        out.writeByte(value.auto());
        out.writeByte(value.manual());
    }

    private Optional<PointDefenseProjection> readPointDefense(DataInputStream in) throws IOException {
        if (!in.readBoolean()) {
            return Optional.empty();
        }
        // Read as unsigned: a count above 127 must not arrive as a negative one.
        int off = in.readUnsignedByte();
        int auto = in.readUnsignedByte();
        int manual = in.readUnsignedByte();
        return Optional.of(new PointDefenseProjection(off, auto, manual));
    }

    private static void requireVersion(int version) {
        if (version != VERSION && version != PAGED_TACTICAL) {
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
