package dev.voidcraft.contract.sensor;

import dev.voidcraft.contract.lock.LockProjection;
import dev.voidcraft.contract.pointdefense.PointDefenseProjection;
import dev.voidcraft.model.ewar.InterferenceBand;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * One observer's whole Science picture for one tick: their disclosed contacts, their own scan
 * progress on each, their designated firing solution when they hold one, their own locks, and the
 * one honest self-observation their own sensor suite makes about being interfered with, plus — for a
 * seat that may command it — how their own hull's point-defense array is set.
 *
 * <p>The parts are bundled rather than sent as independent streams because they are always read
 * together by the same console and must never disagree about which tick they describe.
 * {@link #progress} is a narrowing of {@link #knowledge}'s own contacts (every entry is one this
 * observer's own {@code ScienceProjector} produced from a contact they already hold), and
 * {@link #solution} is present only for the observer who actually holds the designation it
 * describes — {@code TargetSolutionProjection}'s own javadoc is the reason nothing here can name a
 * target or component.
 *
 * <p>{@link #locks} and {@link #interference} are Issue #36's additions and obey the same rule.
 * Each lock is keyed by the observer's own contact token and carries no target identity, for the
 * reason {@link LockProjection}'s javadoc gives: the server-side lock record is not on this
 * module's compile classpath. {@link #interference} is a fact about this observer's own hardware
 * and is a band rather than a strength, so it names no emitter, no bearing, no range and no count
 * of sources: what a real electronic-warfare suite knows about being jammed, and nothing about
 * who is doing it.
 *
 * <p>{@link #pointDefense} is Issue #156's addition and follows the same rule as the solution: it
 * is present only for a seat entitled to it, and it carries a count per mode and nothing that names
 * a mount. A seat that holds no {@code WEAPONS} domain, or whose hull has no operational
 * point-defense mount, has none.
 *
 * @param knowledge the observer's disclosed contact set
 * @param progress scan progress for the projectable contacts in {@code knowledge}
 * @param solution this observer's own designated firing solution, empty when they hold none
 * @param locks this observer's own locks, at most {@link LockProjection#MAXIMUM_PER_OBSERVER}
 * @param interference how hard this observer's own sensor suite is being interfered with
 * @param pointDefense how this observer's own hull's point-defense array is set, empty when the seat
 *     is not entitled to it or the hull has no such mount
 */
public record ScienceProjection(
        KnowledgeProjection knowledge,
        List<ScanProgressProjection> progress,
        Optional<TargetSolutionProjection> solution,
        List<LockProjection> locks,
        InterferenceBand interference,
        Optional<PointDefenseProjection> pointDefense) {

    public ScienceProjection {
        Objects.requireNonNull(knowledge, "knowledge");
        Objects.requireNonNull(progress, "progress");
        Objects.requireNonNull(solution, "solution");
        Objects.requireNonNull(locks, "locks");
        Objects.requireNonNull(interference, "interference");
        Objects.requireNonNull(pointDefense, "pointDefense");
        progress = List.copyOf(progress);
        locks = List.copyOf(locks);
        if (progress.size() > ContactPayloadCodec.MAXIMUM_CONTACTS) {
            throw new IllegalArgumentException(
                    "progress count is outside the permitted range, got " + progress.size());
        }
        if (locks.size() > LockProjection.MAXIMUM_PER_OBSERVER) {
            throw new IllegalArgumentException(
                    "lock count is outside the permitted range, got " + locks.size());
        }
    }
}
