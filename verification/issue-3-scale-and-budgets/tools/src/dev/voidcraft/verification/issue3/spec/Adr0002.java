package dev.voidcraft.verification.issue3.spec;

import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * The parts of accepted ADR-0002 that Issue #3's numbers must attach to,
 * transcribed as constants.
 *
 * <p>Issue #3 owns the numbers; ADR-0002 owns the places they attach and the
 * vocabulary they use. Holding that vocabulary here rather than in the spec
 * file means a budget file cannot quietly redefine an accepted contract: a
 * renamed phase, a changed over-budget policy, or an invented overflow policy
 * is a finding, not a silent edit.</p>
 *
 * <p>{@code BOUNDED_INPUT} is not a fourth over-budget policy. ADR-0002's D2
 * table declares P1's bound as the result ring's capacity rather than one of
 * {@code DEFER}/{@code SHED}/{@code DEGRADE}; this constant names that existing
 * declared value so the table can be machine-checked.</p>
 */
public final class Adr0002 {

    /** Phase id to phase name, in ADR-0002 D2 order. */
    public static final Map<String, String> PHASE_NAMES;

    /** Phase id to its declared over-budget policy list, from ADR-0002 D2. */
    public static final Map<String, List<String>> PHASE_POLICIES;

    /** The only overflow policies ADR-0002 permits a queue to declare. */
    public static final Set<String> QUEUE_OVERFLOW_POLICIES =
            Set.of("COALESCE", "DROP_OLDEST", "REJECT_NEW");

    /**
     * Replication stream classes named by the Issue #3 acceptance criterion and
     * matching ADR-0002 D6's six per-observer queues.
     */
    public static final Set<String> STREAM_CLASSES;

    /**
     * Stream classes that ADR-0002 D6 says may neither coalesce nor drop: if the
     * payload cannot be delivered the observer is flagged for resync rather than
     * left believing nothing happened.
     */
    public static final Set<String> LOSSLESS_STREAM_CLASSES =
            Set.of("lifecycle-snapshot", "causal-event");

    /** Canonical fixtures the Issue #3 scope requires. */
    public static final Set<String> REQUIRED_WORKLOADS;

    /** Policy keys the rule engine reads; a missing one is a finding, not a default. */
    public static final Set<String> REQUIRED_POLICIES;

    /** Sampling keys the rule engine reads. */
    public static final Set<String> REQUIRED_SAMPLING;

    /** Regression metrics that must carry an approved threshold. */
    public static final Set<String> REQUIRED_REGRESSION_METRICS;

    /**
     * Report fields required by the Issue #3 acceptance criterion. The spec file
     * may add fields; it may not drop one of these.
     */
    public static final Set<String> REQUIRED_REPORT_FIELDS;

    static {
        Map<String, String> names = new LinkedHashMap<>();
        names.put("voidcraft.tick.p0", "RECONCILE_LIFECYCLE");
        names.put("voidcraft.tick.p1", "INGEST_PHYSICS_RESULTS");
        names.put("voidcraft.tick.p2", "APPLY_STRUCTURE_EVENTS");
        names.put("voidcraft.tick.p3", "INGEST_COMMANDS");
        names.put("voidcraft.tick.p4", "PUBLISH_TOPOLOGY");
        names.put("voidcraft.tick.p5", "SOLVE_POWER");
        names.put("voidcraft.tick.p6", "SOLVE_SYSTEMS");
        names.put("voidcraft.tick.p7", "RESOLVE_INTERACTIONS");
        names.put("voidcraft.tick.p8", "COMMIT");
        names.put("voidcraft.tick.p9", "DERIVE_REPLICATION");
        names.put("voidcraft.tick.p10", "PERSIST_AND_PUBLISH");
        PHASE_NAMES = Map.copyOf(names);

        Map<String, List<String>> policies = new LinkedHashMap<>();
        policies.put("voidcraft.tick.p0", List.of("DEFER"));
        policies.put("voidcraft.tick.p1", List.of("BOUNDED_INPUT"));
        policies.put("voidcraft.tick.p2", List.of("DEFER"));
        policies.put("voidcraft.tick.p3", List.of("DEFER", "SHED"));
        policies.put("voidcraft.tick.p4", List.of("DEFER"));
        policies.put("voidcraft.tick.p5", List.of("DEGRADE"));
        policies.put("voidcraft.tick.p6", List.of("DEGRADE"));
        policies.put("voidcraft.tick.p7", List.of("DEFER"));
        policies.put("voidcraft.tick.p8", List.of("DEFER"));
        policies.put("voidcraft.tick.p9", List.of("DEGRADE"));
        policies.put("voidcraft.tick.p10", List.of("DEFER"));
        PHASE_POLICIES = Map.copyOf(policies);

        STREAM_CLASSES = new LinkedHashSet<>(List.of(
                "lifecycle-snapshot", "durable-delta", "high-rate-presentation",
                "causal-event", "topology-summary", "sensor-knowledge"));

        REQUIRED_WORKLOADS = new LinkedHashSet<>(List.of(
                "normal-operation", "combat", "damage-burst",
                "pathological-topology", "late-join", "soak"));

        REQUIRED_POLICIES = new LinkedHashSet<>(List.of(
                "nominal-tick-ms", "ticks-per-second", "max-voidcraft-share-pct", "min-reserve-ms",
                "server-tick-p95-ms", "server-tick-p99-ms", "save-throughput-kib-s",
                "job-wall-ceiling-ms", "snapshot-chunk-kib", "snapshot-chunks-per-tick",
                "snapshot-concurrent-transfers", "resync-buffer-capacity", "resync-replay-per-tick",
                "resync-min-interval-s", "link-utilisation-max-pct", "retained-heap-share-max-pct",
                "worker-cores-reserved", "replication-stream-classes", "cadence-refresh-ticks",
                "server-tick-p50-ms", "snapshot-transfer-timeout-s", "resync-buffer-margin"));

        REQUIRED_SAMPLING = new LinkedHashSet<>(List.of(
                "raw-sample-max", "reservoir-size", "histogram-min-us", "histogram-max-us",
                "histogram-buckets", "percentile-tolerance-pct",
                "regression-runs", "regression-variance-multiple"));

        REQUIRED_REGRESSION_METRICS = new LinkedHashSet<>(List.of(
                "tick-p50", "tick-p95", "tick-p99", "alloc-per-tick", "retained-heap", "network-mean",
                "save-bytes", "snapshot-bytes", "correctness-checksum", "absolute-budget"));

        REQUIRED_REPORT_FIELDS = new LinkedHashSet<>(List.of(
                "host-profile", "os", "kernel", "jdk-version", "jvm-flags",
                "minecraft-version", "fabric-version", "vs-version", "voidcraft-version", "commit-sha",
                "tier-id", "workload-id", "fixture-id", "fixture-revision", "fixture-checksum",
                "fixture-seed", "warmup-ticks", "measure-ticks", "profiler",
                "raw-artifact", "baseline-artifact",
                "tick-mean-us", "tick-p50-us", "tick-p95-us", "tick-p99-us", "tick-max-us",
                "alloc-kib-tick", "alloc-kib-s", "alloc-source", "retained-mib",
                "gc-p99-ms", "gc-max-ms", "gc-overhead-pct",
                "queue-high-water", "queue-coalesced", "queue-dropped", "queue-rejected",
                "deferred-work", "returned-obligations", "degradation-events",
                "physics-rejections", "journal-dropped-facts",
                "bytes-observer-mean-kib-s", "bytes-observer-p95-kib-s", "packets-observer-s",
                "snapshot-bytes-kib", "snapshot-seconds", "resync-count",
                "save-bytes-kib", "save-enqueue-p95-ms", "load-ms",
                "correctness-checksum", "assertion-mode"));
    }

    private Adr0002() {
    }
}
