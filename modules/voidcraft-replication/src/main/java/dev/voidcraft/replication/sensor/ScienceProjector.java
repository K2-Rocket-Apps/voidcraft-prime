package dev.voidcraft.replication.sensor;

import dev.voidcraft.contract.sensor.ScanProgressProjection;
import dev.voidcraft.contract.sensor.TargetSolutionProjection;
import dev.voidcraft.domain.sensor.ContactRecord;
import dev.voidcraft.domain.sensor.ObserverKnowledge;
import dev.voidcraft.domain.targeting.SubsystemAimPoint;
import dev.voidcraft.domain.targeting.TargetSolution;
import dev.voidcraft.model.sensor.ScanThresholds;
import dev.voidcraft.model.sensor.ScanTier;
import dev.voidcraft.model.sensor.SensorCapability;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalInt;

/**
 * Builds the two presentation views this issue adds: scan progress for Science and a firing
 * solution summary for Tactical.
 *
 * <p>Both are derived rather than stored, so neither can disagree with the ledger. And both are
 * narrowings: the Science view is computed entirely from the observer's own held time and their own
 * arrays, and the Tactical view drops every field of {@code TargetSolution} that names the target
 * or its components. The narrowing for Tactical is enforced by the module graph rather than by this
 * class — {@code TargetSolution} lives in {@code voidcraft-domain}, which the contract module and
 * its codecs cannot name — so this is where the two worlds meet and it is the only place they do.
 */
public final class ScienceProjector {

    private final ScanThresholds thresholds;
    private final int uncertaintyBands;

    /**
     * @param thresholds the configured hold times a scan progresses against
     */
    public ScienceProjector(ScanThresholds thresholds) {
        this(thresholds, ScanProgressProjection.DEFAULT_UNCERTAINTY_BANDS);
    }

    /**
     * @param thresholds the configured hold times a scan progresses against
     * @param uncertaintyBands how many bands the uncertainty scale has, positive
     */
    public ScienceProjector(ScanThresholds thresholds, int uncertaintyBands) {
        this.thresholds = Objects.requireNonNull(thresholds, "thresholds");
        if (uncertaintyBands < 1) {
            throw new IllegalArgumentException(
                    "band count must be positive, got " + uncertaintyBands);
        }
        this.uncertaintyBands = uncertaintyBands;
    }

    /**
     * Scan progress for every contact one observer holds and can be shown.
     *
     * @param knowledge the observer's knowledge
     * @param suite the observer's ship's current sensor envelope, empty when it has no working
     *     arrays
     * @return one projection per projectable contact
     */
    public List<ScanProgressProjection> progress(
            ObserverKnowledge knowledge, Optional<SensorCapability> suite) {
        Objects.requireNonNull(knowledge, "knowledge");
        Objects.requireNonNull(suite, "suite");
        List<ScanProgressProjection> progress = new ArrayList<>();
        for (ContactRecord record : knowledge.contacts()) {
            if (!record.state().projectable()) {
                continue;
            }
            progress.add(progressOf(record, suite));
        }
        return List.copyOf(progress);
    }

    /**
     * Scan progress for one contact.
     *
     * @param record the observer's contact
     * @param suite the observer's ship's current sensor envelope
     * @return the projection
     */
    public ScanProgressProjection progressOf(
            ContactRecord record, Optional<SensorCapability> suite) {
        Objects.requireNonNull(record, "record");
        Objects.requireNonNull(suite, "suite");
        ScanTier reachable = suite.map(SensorCapability::bestTier).orElse(ScanTier.NONE);
        return new ScanProgressProjection(
                record.token(),
                record.tier(),
                reachable,
                progressPermille(record, suite, reachable),
                ScanProgressProjection.uncertaintyBandOf(
                        record.tier(), record.confidence(), uncertaintyBands),
                uncertaintyBands);
    }

    /**
     * How far this observer is towards the next tier their hardware can reach.
     *
     * <p>Held time over required time, and nothing else. A contact already at the deepest tier the
     * ship's arrays can earn reports full progress rather than zero: there is nothing left to wait
     * for, and reporting no progress would read as a scan that had stalled.
     */
    private int progressPermille(
            ContactRecord record, Optional<SensorCapability> suite, ScanTier reachable) {
        if (suite.isEmpty() || record.tier().atLeast(reachable)) {
            return 1000;
        }
        int required = switch (record.tier()) {
            case NONE, BASIC -> thresholds.betterHoldTicks();
            case BETTER -> suite.get().deepScanTicks();
            case DEEP -> 0;
        };
        if (required <= 0) {
            return 1000;
        }
        long progress = (long) record.heldTicks() * 1000L / required;
        return (int) Math.max(0L, Math.min(1000L, progress));
    }

    /**
     * The Tactical summary of one server-side solution.
     *
     * @param solution the server's solution
     * @param analysisFreshTicks how long an analysis stays fresh enough to aim with, positive
     * @return what its owner may be shown
     */
    public TargetSolutionProjection solution(TargetSolution solution, int analysisFreshTicks) {
        Objects.requireNonNull(solution, "solution");
        return solution(solution, analysisFreshTicks, solution.subsystem()
                .map(point -> (dev.voidcraft.model.targeting.AimSpec)
                        new dev.voidcraft.model.targeting.AimSpec.Subsystem(point.index()))
                .orElseGet(dev.voidcraft.model.targeting.AimSpec::centre));
    }

    /**
     * The Tactical summary of one server-side solution, with the aim its seat chose (plan 3.1).
     *
     * @param solution the server's solution
     * @param analysisFreshTicks how long an analysis stays fresh enough to aim with, positive
     * @param chosen the aim the seat's designation names
     * @return what its owner may be shown
     */
    public TargetSolutionProjection solution(
            TargetSolution solution, int analysisFreshTicks, dev.voidcraft.model.targeting.AimSpec chosen) {
        Objects.requireNonNull(solution, "solution");
        Objects.requireNonNull(chosen, "chosen");
        Optional<SubsystemAimPoint> aim = solution.subsystem();
        return new TargetSolutionProjection(
                solution.contact(),
                solution.tier(),
                solution.quality().partsPerThousand(),
                solution.ageTicks(),
                aim.map(point -> OptionalInt.of(point.index())).orElseGet(OptionalInt::empty),
                aim.map(SubsystemAimPoint::subsystemClass),
                aim.map(point -> point.stale(analysisFreshTicks)).orElse(false),
                chosen,
                chosen instanceof dev.voidcraft.model.targeting.AimSpec.Salvo
                        ? aim.map(SubsystemAimPoint::surveyVersion).orElse(0) : 0);
    }
}
