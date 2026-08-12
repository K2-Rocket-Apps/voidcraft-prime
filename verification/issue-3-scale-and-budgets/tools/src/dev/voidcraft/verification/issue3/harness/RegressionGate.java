package dev.voidcraft.verification.issue3.harness;

import dev.voidcraft.verification.issue3.spec.Spec;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Compares a candidate benchmark result against a recorded baseline.
 *
 * <p>Four outcomes, in the order they are decided:</p>
 *
 * <ol>
 *   <li>{@code INCOMPARABLE} — the two runs do not describe the same experiment.
 *       A different fixture checksum, fixture revision, tier, workload, or host
 *       makes the percentage difference meaningless, and reporting one anyway is
 *       how a regression gets explained away as a fixture change.</li>
 *   <li>{@code FAIL_CORRECTNESS} — the correctness checksum moved. A change that
 *       improves speed but changes authoritative outcomes is a correctness
 *       change and is reviewed as one, however favourable the timings look.</li>
 *   <li>{@code FAIL_GATE} — a metric regressed past its approved threshold, or an
 *       absolute run exceeded the tier's approved budget. The threshold used is
 *       the larger of the approved percentage and the baseline's own measured
 *       run-to-run variation multiplied by the approved factor, so a noisy host
 *       cannot manufacture a regression and a tight one still catches a small
 *       real drift.</li>
 *   <li>{@code PASS}.</li>
 * </ol>
 */
public final class RegressionGate {

    public record Verdict(String outcome, List<String> reasons, Map<String, Double> deltaPct) {

        public boolean passed() {
            return "PASS".equals(outcome);
        }
    }

    /** Regression metric name to the report field that carries it. */
    private static final Map<String, String> METRIC_FIELDS = new LinkedHashMap<>();

    static {
        METRIC_FIELDS.put("tick-p50", "tick-p50-us");
        METRIC_FIELDS.put("tick-p95", "tick-p95-us");
        METRIC_FIELDS.put("tick-p99", "tick-p99-us");
        METRIC_FIELDS.put("alloc-per-tick", "alloc-kib-tick");
        METRIC_FIELDS.put("retained-heap", "retained-mib");
        METRIC_FIELDS.put("network-mean", "bytes-observer-mean-kib-s");
        METRIC_FIELDS.put("save-bytes", "save-bytes-kib");
        METRIC_FIELDS.put("snapshot-bytes", "snapshot-bytes-kib");
    }

    private static final List<String> IDENTITY_FIELDS = List.of(
            "tier-id", "workload-id", "fixture-id", "fixture-revision", "fixture-checksum",
            "fixture-seed", "host-profile");

    private RegressionGate() {
    }

    /**
     * @param baselineVariancePct the baseline's own run-to-run spread for the timing
     *                            metrics, as a percentage, measured over the approved
     *                            number of repeat runs
     */
    public static Verdict compare(Spec spec, RunResult baseline, RunResult candidate,
                                  double baselineVariancePct) {
        List<String> reasons = new ArrayList<>();
        Map<String, Double> deltas = new LinkedHashMap<>();

        for (String field : IDENTITY_FIELDS) {
            String before = baseline.get(field);
            String after = candidate.get(field);
            if (before == null || after == null || !before.equals(after)) {
                reasons.add("incomparable runs: " + field + " " + before + " -> " + after);
            }
        }
        if (!reasons.isEmpty()) {
            return new Verdict("INCOMPARABLE", reasons, deltas);
        }

        String beforeChecksum = baseline.get("correctness-checksum");
        String afterChecksum = candidate.get("correctness-checksum");
        if (beforeChecksum == null || !beforeChecksum.equals(afterChecksum)) {
            reasons.add("correctness checksum changed: " + beforeChecksum + " -> " + afterChecksum);
            return new Verdict("FAIL_CORRECTNESS", reasons, deltas);
        }

        double varianceMultiple = spec.samplingDouble("regression-variance-multiple", 2.0);
        for (Map.Entry<String, String> metric : METRIC_FIELDS.entrySet()) {
            Spec.Regression regression = spec.regressions().get(metric.getKey());
            if (regression == null) {
                continue;
            }
            double before = baseline.number(metric.getValue());
            double after = candidate.number(metric.getValue());
            if (Double.isNaN(before) || Double.isNaN(after) || before <= 0) {
                continue;
            }
            double delta = (after - before) / before * 100.0;
            deltas.put(metric.getKey(), delta);
            double threshold = metric.getKey().startsWith("tick-")
                    ? Math.max(regression.thresholdPct(), varianceMultiple * baselineVariancePct)
                    : regression.thresholdPct();
            if (delta > threshold) {
                reasons.add(String.format(Locale.ROOT,
                        "%s regressed %.2f%% against a %.2f%% threshold (baseline variance %.2f%%)",
                        metric.getKey(), delta, threshold, baselineVariancePct));
            }
        }

        if ("absolute".equals(candidate.get("assertion-mode"))) {
            // Every per-tier budget the specification declares, not only the tick
            // percentiles: an absolute run that meets its timing budget while
            // doubling its allocation, retained heap, bandwidth or snapshot size
            // has still blown a budget this record approved.
            String tierId = candidate.get("tier-id");
            Spec.TierTotal total = spec.tierTotals().get(tierId);
            if (total != null) {
                overBudget(reasons, candidate, "tick-p50-us", total.voidcraftP50(), "ms", 1000);
                overBudget(reasons, candidate, "tick-p95-us", total.voidcraftP95(), "ms", 1000);
                overBudget(reasons, candidate, "tick-p99-us", total.voidcraftP99(), "ms", 1000);
            }
            Spec.MemoryBudget memory = spec.memory().get(tierId);
            if (memory != null) {
                overBudget(reasons, candidate, "alloc-kib-tick", memory.allocKibTick(), "KiB/tick", 1);
                overBudget(reasons, candidate, "alloc-kib-s", memory.allocKibSecond(), "KiB/s", 1);
                overBudget(reasons, candidate, "retained-mib", memory.retainedMib(), "MiB", 1);
                overBudget(reasons, candidate, "gc-p99-ms", memory.gcP99Ms(), "ms", 1);
                overBudget(reasons, candidate, "gc-max-ms", memory.gcMaxMs(), "ms", 1);
                overBudget(reasons, candidate, "gc-overhead-pct", memory.gcOverheadPct(), "%", 1);
            }
            Spec.NetworkBudget network = spec.network().get(tierId);
            if (network != null) {
                overBudget(reasons, candidate, "bytes-observer-mean-kib-s",
                        network.meanKibSecond(), "KiB/s", 1);
                overBudget(reasons, candidate, "bytes-observer-p95-kib-s",
                        network.p95KibSecond(), "KiB/s", 1);
            }
            Spec.SnapshotBudget snapshot = spec.snapshot().get(tierId);
            if (snapshot != null) {
                overBudget(reasons, candidate, "snapshot-bytes-kib", snapshot.bytesKib(), "KiB", 1);
                overBudget(reasons, candidate, "snapshot-seconds", snapshot.seconds(), "s", 1);
            }
            Spec.SaveTier save = spec.saveTiers().get(tierId);
            if (save != null) {
                overBudget(reasons, candidate, "save-enqueue-p95-ms", save.enqueueP95Ms(), "ms", 1);
            }
        }

        return new Verdict(reasons.isEmpty() ? "PASS" : "FAIL_GATE", reasons, deltas);
    }

    /** Records a reason when a reported field exceeds the tier budget it is measured against. */
    private static void overBudget(List<String> reasons, RunResult candidate, String field,
                                   double budget, String unit, double divisor) {
        double reported = candidate.number(field);
        if (Double.isNaN(reported) || reported / divisor <= budget) {
            return;
        }
        reasons.add(String.format(Locale.ROOT,
                "absolute run exceeded the approved %s budget: %.3f%s > %.3f%s",
                field, reported / divisor, unit, budget, unit));
    }
}
