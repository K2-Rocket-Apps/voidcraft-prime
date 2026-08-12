package dev.voidcraft.verification.issue3.spec;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

/**
 * Consistency rules over the approved budget specification.
 *
 * <p>Each rule has a stable code. {@code spec/negative/mutations.txt} carries at
 * least one mutation per code, and the runner fails if a declared code is never
 * fired, so this class cannot grow a rule that nothing exercises.</p>
 *
 * <p>The rules do two different jobs and it is worth naming both. Some check
 * that the specification agrees with accepted ADR-0002 — phase names,
 * over-budget policies, overflow policies, the lossless stream classes, the
 * acknowledgement-capacity formula, the topology completion arithmetic. Others
 * check that the numbers are internally feasible — that per-phase budgets sum to
 * the tier total, that the tier total leaves Minecraft its share, that a
 * snapshot can actually be transferred in its declared time over the declared
 * link, that a save can be written at the declared throughput.</p>
 */
public final class SpecRules {

    private static final double EPSILON = 1e-6;

    /** Tiers whose budgets must be non-decreasing with scale. Fleet is a mix, not a point on this chain. */
    private static final List<String> SCALE_CHAIN = List.of("tier-s-patrol", "tier-l-capital", "tier-m-mega");

    private static final Set<String> TIER_RECORD_FAMILIES = new LinkedHashSet<>(List.of(
            "tier-total", "command", "topology", "mutation", "journal", "memory", "network",
            "snapshot", "save-tier", "soak", "idle"));

    public static final List<String> ALL_CODES = List.of(
            "UNKNOWN_DIRECTIVE",
            "MALFORMED_RECORD",
            "MALFORMED_NUMBER",
            "DUPLICATE_RECORD",
            "POLICY_MISSING",
            "SAMPLING_MISSING",
            "SAMPLING_RESERVOIR_TOO_SMALL",
            "HARDWARE_ABSOLUTE_UNDECLARED",
            "REFERENCE_HOST_NOT_UNIQUE",
            "SHIP_CLASS_UNKNOWN",
            "ACTIVE_SYSTEM_SUM_MISMATCH",
            "TIER_UNKNOWN",
            "TIER_SHIP_COUNT_MISMATCH",
            "TIER_RECORD_MISSING",
            "TIER_NOT_MONOTONIC",
            "PHASE_SET_MISMATCH",
            "PHASE_NAME_MISMATCH",
            "PHASE_POLICY_MISMATCH",
            "PHASE_BUDGET_MISSING",
            "PHASE_BUDGET_UNKNOWN",
            "PHASE_BUDGET_NON_POSITIVE",
            "TIER_SUM_MISMATCH",
            "TIER_SHARE_EXCEEDED",
            "TIER_RESERVE_TOO_SMALL",
            "TIER_PERCENTILE_ORDER",
            "SERVER_TICK_TARGET_EXCEEDED",
            "QUEUE_POLICY_UNKNOWN",
            "QUEUE_CAPACITY_MISSING",
            "QUEUE_CAPACITY_NON_POSITIVE",
            "QUEUE_CAP_UNKNOWN",
            "ACK_CAPACITY_FORMULA",
            "COMPLETION_CAPACITY_TOO_SMALL",
            "RESYNC_BUFFER_CAPACITY_MISMATCH",
            "RESYNC_BUFFER_MARGIN_TOO_SMALL",
            "SNAPSHOT_TIMEOUT_TOO_SHORT",
            "JOB_BOUND_NON_POSITIVE",
            "JOURNAL_BOUND_NON_POSITIVE",
            "JOURNAL_GLOBAL_CAP_NOT_BINDING",
            "ALLOC_RATE_INCONSISTENT",
            "RETAINED_HEAP_EXCEEDS_SHARE",
            "GC_BOUND_ORDER",
            "STREAM_CLASS_SET_MISMATCH",
            "STREAM_CLASS_COUNT_MISMATCH",
            "STREAM_SHARE_SUM_MISMATCH",
            "STREAM_LOSSLESS_POLICY_VIOLATION",
            "STREAM_QUEUE_MISSING",
            "STREAM_QUEUE_POLICY_MISMATCH",
            "SENSOR_ENTITLEMENT_NOT_PROJECTION",
            "NETWORK_PERCENTILE_ORDER",
            "BURST_EXCEEDS_TICK_CEILING",
            "AGGREGATE_EGRESS_EXCEEDS_UPLINK",
            "SNAPSHOT_TIME_INFEASIBLE",
            "SNAPSHOT_RATE_EXCEEDS_LINK",
            "SAVE_CLASS_MISSING",
            "SAVE_WRITE_INFEASIBLE",
            "INDEX_BUILD_NOT_MONOTONIC",
            "SOAK_DRIFT_UNBOUNDED",
            "IDLE_WORK_NONZERO",
            "IDLE_COST_EXCEEDS_PHASE_BUDGET",
            "WORKER_CONCURRENCY_EXCEEDS_HARDWARE",
            "JOB_WALL_EXCEEDS_CEILING",
            "MUTATION_BUDGET_ORDER",
            "CADENCE_UNKNOWN_HOST",
            "CADENCE_ABSOLUTE_ON_NON_REFERENCE",
            "CADENCE_TRIGGER_UNRETAINED",
            "CADENCE_NO_WARMUP",
            "REGRESSION_METRIC_MISSING",
            "REGRESSION_THRESHOLD_NEGATIVE",
            "CORRECTNESS_THRESHOLD_NONZERO",
            "REPORT_FIELD_MISSING",
            "REPORT_FIELD_KIND_UNKNOWN",
            "WORKLOAD_SET_MISMATCH",
            "WORKLOAD_TICKS_NON_POSITIVE",
            "WORKLOAD_BACKPRESSURE_UNDECLARED");

    private SpecRules() {
    }

    public static List<Finding> evaluate(Spec spec) {
        List<Finding> findings = new ArrayList<>(spec.parseFindings());
        declarations(spec, findings);
        hardware(spec, findings);
        shipsAndTiers(spec, findings);
        phases(spec, findings);
        tierTotals(spec, findings);
        queues(spec, findings);
        journal(spec, findings);
        memory(spec, findings);
        streams(spec, findings);
        networkAndSnapshot(spec, findings);
        saveAndLoad(spec, findings);
        soakAndIdle(spec, findings);
        topology(spec, findings);
        cadenceAndRegression(spec, findings);
        reportAndWorkloads(spec, findings);
        findings.sort(Finding::compareTo);
        return findings;
    }

    private static void declarations(Spec spec, List<Finding> findings) {
        for (String key : Adr0002.REQUIRED_POLICIES) {
            if (!spec.policy().containsKey(key)) {
                findings.add(new Finding("POLICY_MISSING", 0, "policy=" + key));
            }
        }
        for (String key : Adr0002.REQUIRED_SAMPLING) {
            if (!spec.sampling().containsKey(key)) {
                findings.add(new Finding("SAMPLING_MISSING", 0, "sampling=" + key));
            }
        }
        long rawMax = spec.samplingLong("raw-sample-max", -1);
        long reservoir = spec.samplingLong("reservoir-size", -1);
        if (rawMax > 0 && reservoir > 0 && (reservoir < 4096 || reservoir >= rawMax)) {
            findings.add(new Finding("SAMPLING_RESERVOIR_TOO_SMALL", spec.samplingLine("reservoir-size"),
                    "reservoir=" + reservoir + " rawSampleMax=" + rawMax
                            + " (a reservoir must hold at least 4096 samples and be smaller than the raw cap"
                            + " it exists to replace)"));
        }
    }

    private static void hardware(Spec spec, List<Finding> findings) {
        List<String> absolute = new ArrayList<>();
        for (Map.Entry<String, Map<String, String>> entry : spec.hardware().entrySet()) {
            String declared = entry.getValue().get("absolute-budgets");
            if (declared == null) {
                findings.add(new Finding("HARDWARE_ABSOLUTE_UNDECLARED", spec.hardwareLine(entry.getKey()),
                        "profile=" + entry.getKey()));
            } else if ("yes".equals(declared)) {
                absolute.add(entry.getKey());
            }
        }
        if (absolute.size() != 1) {
            findings.add(new Finding("REFERENCE_HOST_NOT_UNIQUE", 0,
                    "profilesWithAbsoluteBudgets=" + absolute
                            + " (exactly one reference host may assert a tier budget was met)"));
        }
    }

    private static void shipsAndTiers(Spec spec, List<Finding> findings) {
        for (Map.Entry<String, Map<String, Integer>> entry : spec.systemKinds().entrySet()) {
            Spec.ShipClass shipClass = spec.shipClasses().get(entry.getKey());
            if (shipClass == null) {
                findings.add(new Finding("SHIP_CLASS_UNKNOWN", 0, "system-kind class=" + entry.getKey()));
                continue;
            }
            int sum = entry.getValue().values().stream().mapToInt(Integer::intValue).sum();
            if (sum != shipClass.activeSystems()) {
                findings.add(new Finding("ACTIVE_SYSTEM_SUM_MISMATCH", shipClass.line(),
                        "class=" + shipClass.id() + " declared=" + shipClass.activeSystems() + " breakdown=" + sum));
            }
        }
        for (Spec.ShipClass shipClass : spec.shipClasses().values()) {
            if (!spec.systemKinds().containsKey(shipClass.id())) {
                findings.add(new Finding("ACTIVE_SYSTEM_SUM_MISMATCH", shipClass.line(),
                        "class=" + shipClass.id() + " has no system-kind breakdown"));
            }
        }
        for (Map.Entry<String, Map<String, Integer>> entry : spec.tierShips().entrySet()) {
            Spec.Tier tier = spec.tiers().get(entry.getKey());
            if (tier == null) {
                findings.add(new Finding("TIER_UNKNOWN", 0, "tier-ship tier=" + entry.getKey()));
                continue;
            }
            int ships = 0;
            for (Map.Entry<String, Integer> mix : entry.getValue().entrySet()) {
                if (!spec.shipClasses().containsKey(mix.getKey())) {
                    findings.add(new Finding("SHIP_CLASS_UNKNOWN", tier.line(),
                            "tier-ship tier=" + tier.id() + " class=" + mix.getKey()));
                }
                ships += mix.getValue();
            }
            if (ships != tier.activeShips()) {
                findings.add(new Finding("TIER_SHIP_COUNT_MISMATCH", tier.line(),
                        "tier=" + tier.id() + " declared=" + tier.activeShips() + " mix=" + ships));
            }
        }
        for (Spec.Tier tier : spec.tiers().values()) {
            if (!spec.tierShips().containsKey(tier.id())) {
                findings.add(new Finding("TIER_SHIP_COUNT_MISMATCH", tier.line(),
                        "tier=" + tier.id() + " has no ship mix"));
            }
            missingTierRecord(spec, tier.id(), findings);
        }
        monotonic(spec, findings);
    }

    private static void missingTierRecord(Spec spec, String tierId, List<Finding> findings) {
        for (String family : TIER_RECORD_FAMILIES) {
            boolean present = switch (family) {
                case "tier-total" -> spec.tierTotals().containsKey(tierId);
                case "command" -> spec.commands().containsKey(tierId);
                case "topology" -> spec.topology().containsKey(tierId);
                case "journal" -> spec.journal().containsKey(tierId);
                case "memory" -> spec.memory().containsKey(tierId);
                case "network" -> spec.network().containsKey(tierId);
                case "snapshot" -> spec.snapshot().containsKey(tierId);
                case "save-tier" -> spec.saveTiers().containsKey(tierId);
                case "soak" -> spec.soak().containsKey(tierId);
                case "idle" -> spec.idle().containsKey(tierId);
                default -> true;
            };
            if (!present) {
                findings.add(new Finding("TIER_RECORD_MISSING", 0, "tier=" + tierId + " family=" + family));
            }
        }
    }

    private static void monotonic(Spec spec, List<Finding> findings) {
        for (int index = 1; index < SCALE_CHAIN.size(); index++) {
            String smaller = SCALE_CHAIN.get(index - 1);
            String larger = SCALE_CHAIN.get(index);
            compareMonotonic(findings, "voidcraft-p95", smaller, larger,
                    value(spec.tierTotals().get(smaller), Spec.TierTotal::voidcraftP95),
                    value(spec.tierTotals().get(larger), Spec.TierTotal::voidcraftP95));
            compareMonotonic(findings, "retained-mib", smaller, larger,
                    value(spec.memory().get(smaller), Spec.MemoryBudget::retainedMib),
                    value(spec.memory().get(larger), Spec.MemoryBudget::retainedMib));
            compareMonotonic(findings, "alloc-kib-tick", smaller, larger,
                    value(spec.memory().get(smaller), Spec.MemoryBudget::allocKibTick),
                    value(spec.memory().get(larger), Spec.MemoryBudget::allocKibTick));
            compareMonotonic(findings, "network-p95", smaller, larger,
                    value(spec.network().get(smaller), Spec.NetworkBudget::p95KibSecond),
                    value(spec.network().get(larger), Spec.NetworkBudget::p95KibSecond));
            compareMonotonic(findings, "components", smaller, larger,
                    (double) spec.componentsOf(smaller), (double) spec.componentsOf(larger));
        }
    }

    private static <T> Double value(T record, java.util.function.ToDoubleFunction<T> reader) {
        return record == null ? null : reader.applyAsDouble(record);
    }

    private static void compareMonotonic(List<Finding> findings, String metric, String smaller,
                                         String larger, Double small, Double large) {
        if (small == null || large == null) {
            return;
        }
        if (large + EPSILON < small) {
            findings.add(new Finding("TIER_NOT_MONOTONIC", 0,
                    "metric=" + metric + " " + smaller + "=" + small + " > " + larger + "=" + large));
        }
    }

    private static void phases(Spec spec, List<Finding> findings) {
        Set<String> declared = new TreeSet<>(spec.phases().keySet());
        Set<String> expected = new TreeSet<>(Adr0002.PHASE_NAMES.keySet());
        if (!declared.equals(expected)) {
            findings.add(new Finding("PHASE_SET_MISMATCH", 0,
                    "declared=" + declared + " adr0002=" + expected));
        }
        for (Spec.PhaseDecl phase : spec.phases().values()) {
            String expectedName = Adr0002.PHASE_NAMES.get(phase.id());
            if (expectedName != null && !expectedName.equals(phase.name())) {
                findings.add(new Finding("PHASE_NAME_MISMATCH", phase.line(),
                        "phase=" + phase.id() + " declared=" + phase.name() + " adr0002=" + expectedName));
            }
            List<String> expectedPolicies = Adr0002.PHASE_POLICIES.get(phase.id());
            if (expectedPolicies != null && !expectedPolicies.equals(phase.policies())) {
                findings.add(new Finding("PHASE_POLICY_MISMATCH", phase.line(),
                        "phase=" + phase.id() + " declared=" + phase.policies() + " adr0002=" + expectedPolicies));
            }
        }
        for (String phaseId : spec.phaseBudget().keySet()) {
            if (!spec.phases().containsKey(phaseId)) {
                findings.add(new Finding("PHASE_BUDGET_UNKNOWN", 0, "phase-budget phase=" + phaseId));
            }
        }
        for (String phaseId : spec.phases().keySet()) {
            Map<String, Double> byTier = spec.phaseBudget().getOrDefault(phaseId, Map.of());
            for (String tierId : spec.tiers().keySet()) {
                Double budget = byTier.get(tierId);
                if (budget == null) {
                    findings.add(new Finding("PHASE_BUDGET_MISSING", 0,
                            "phase=" + phaseId + " tier=" + tierId));
                } else if (!(budget > 0)) {
                    findings.add(new Finding("PHASE_BUDGET_NON_POSITIVE", spec.phaseBudgetLine(phaseId, tierId),
                            "phase=" + phaseId + " tier=" + tierId + " budget=" + budget));
                }
            }
            for (String tierId : byTier.keySet()) {
                if (!spec.tiers().containsKey(tierId)) {
                    findings.add(new Finding("TIER_UNKNOWN", spec.phaseBudgetLine(phaseId, tierId),
                            "phase-budget phase=" + phaseId + " tier=" + tierId));
                }
            }
        }
    }

    private static void tierTotals(Spec spec, List<Finding> findings) {
        double nominalTick = spec.policyDouble("nominal-tick-ms", 50);
        double sharePct = spec.policyDouble("max-voidcraft-share-pct", 50);
        double minReserve = spec.policyDouble("min-reserve-ms", 25);
        double serverP50Target = spec.policyDouble("server-tick-p50-ms", 40);
        double serverP95Target = spec.policyDouble("server-tick-p95-ms", 50);
        double serverP99Target = spec.policyDouble("server-tick-p99-ms", 75);

        for (Spec.TierTotal total : spec.tierTotals().values()) {
            if (!spec.tiers().containsKey(total.tierId())) {
                findings.add(new Finding("TIER_UNKNOWN", total.line(), "tier-total tier=" + total.tierId()));
                continue;
            }
            double sum = 0;
            boolean complete = true;
            for (String phaseId : spec.phases().keySet()) {
                Double budget = spec.phaseBudget().getOrDefault(phaseId, Map.of()).get(total.tierId());
                if (budget == null) {
                    complete = false;
                } else {
                    sum += budget;
                }
            }
            if (complete && Math.abs(sum - total.voidcraftP95()) > EPSILON) {
                findings.add(new Finding("TIER_SUM_MISMATCH", total.line(),
                        "tier=" + total.tierId() + " phaseSum=" + round(sum)
                                + " declaredVoidcraftP95=" + total.voidcraftP95()));
            }
            double allowed = nominalTick * sharePct / 100.0;
            if (total.voidcraftP95() > allowed + EPSILON) {
                findings.add(new Finding("TIER_SHARE_EXCEEDED", total.line(),
                        "tier=" + total.tierId() + " voidcraftP95=" + total.voidcraftP95()
                                + " maxShare=" + round(allowed) + "ms of a " + nominalTick + "ms tick"));
            }
            double reserve = total.serverP95() - total.voidcraftP95();
            if (reserve + EPSILON < minReserve) {
                findings.add(new Finding("TIER_RESERVE_TOO_SMALL", total.line(),
                        "tier=" + total.tierId() + " reserveForMinecraftAndVs=" + round(reserve)
                                + " minimum=" + minReserve));
            }
            if (total.voidcraftP95() <= total.voidcraftP50()
                    || total.voidcraftP99() <= total.voidcraftP95()
                    || total.serverP95() <= total.serverP50()
                    || total.serverP99() <= total.serverP95()
                    || total.voidcraftP50() > total.serverP50()
                    || total.voidcraftP95() > total.serverP95()
                    || total.voidcraftP99() > total.serverP99()) {
                findings.add(new Finding("TIER_PERCENTILE_ORDER", total.line(),
                        "tier=" + total.tierId()
                                + " voidcraft=" + total.voidcraftP50() + "/" + total.voidcraftP95()
                                + "/" + total.voidcraftP99()
                                + " server=" + total.serverP50() + "/" + total.serverP95()
                                + "/" + total.serverP99()));
            }
            if (total.serverP50() > serverP50Target + EPSILON
                    || total.serverP95() > serverP95Target + EPSILON
                    || total.serverP99() > serverP99Target + EPSILON) {
                findings.add(new Finding("SERVER_TICK_TARGET_EXCEEDED", total.line(),
                        "tier=" + total.tierId() + " serverP50=" + total.serverP50()
                                + " serverP95=" + total.serverP95()
                                + " serverP99=" + total.serverP99()));
            }
        }
    }

    private static void queues(Spec spec, List<Finding> findings) {
        for (Spec.QueueDecl queue : spec.queues().values()) {
            if (!Adr0002.QUEUE_OVERFLOW_POLICIES.contains(queue.overflow())) {
                findings.add(new Finding("QUEUE_POLICY_UNKNOWN", queue.line(),
                        "queue=" + queue.id() + " policy=" + queue.overflow()
                                + " permitted=" + new TreeSet<>(Adr0002.QUEUE_OVERFLOW_POLICIES)));
            }
            for (String tierId : spec.tiers().keySet()) {
                Integer capacity = spec.capacity(queue.id(), tierId);
                if (capacity == null) {
                    findings.add(new Finding("QUEUE_CAPACITY_MISSING", queue.line(),
                            "queue=" + queue.id() + " tier=" + tierId));
                } else if (capacity <= 0) {
                    findings.add(new Finding("QUEUE_CAPACITY_NON_POSITIVE",
                            spec.queueCapacityLine(queue.id(), tierId),
                            "queue=" + queue.id() + " tier=" + tierId + " capacity=" + capacity));
                }
            }
        }
        for (String queueId : spec.queueCapacity().keySet()) {
            if (!spec.queues().containsKey(queueId)) {
                findings.add(new Finding("QUEUE_CAP_UNKNOWN", 0, "queue-cap queue=" + queueId));
            }
        }

        int resyncPolicy = (int) spec.policyDouble("resync-buffer-capacity", -1);
        for (Spec.Tier tier : spec.tiers().values()) {
            Spec.CommandBudget command = spec.commands().get(tier.id());
            if (command != null) {
                int required = command.desiredCapacity() + command.validationBudget()
                        + 2 * (command.desiredCapacity() + command.actionCapacity());
                if (command.ackCapacity() != required) {
                    findings.add(new Finding("ACK_CAPACITY_FORMULA", command.line(),
                            "tier=" + tier.id() + " declared=" + command.ackCapacity() + " adr0002Formula="
                                    + required + " (desired + validationBudget + 2*(desired + action))"));
                }
                Integer desired = spec.capacity("voidcraft.queue.command.desired-state", tier.id());
                Integer action = spec.capacity("voidcraft.queue.command.action", tier.id());
                Integer ack = spec.capacity("voidcraft.queue.command.acknowledgement", tier.id());
                if (desired != null && desired != command.desiredCapacity()
                        || action != null && action != command.actionCapacity()
                        || ack != null && ack != command.ackCapacity()) {
                    findings.add(new Finding("ACK_CAPACITY_FORMULA", command.line(),
                            "tier=" + tier.id() + " command record and queue-cap records disagree:"
                                    + " desired=" + desired + "/" + command.desiredCapacity()
                                    + " action=" + action + "/" + command.actionCapacity()
                                    + " ack=" + ack + "/" + command.ackCapacity()));
                }
            }
            Spec.TopologyBudget topologyBudget = spec.topology().get(tier.id());
            Integer pending = spec.capacity("voidcraft.queue.topology.pending", tier.id());
            Integer completion = spec.capacity("voidcraft.queue.topology.completion", tier.id());
            if (topologyBudget != null && pending != null && completion != null
                    && completion < pending + topologyBudget.workers()) {
                findings.add(new Finding("COMPLETION_CAPACITY_TOO_SMALL",
                        spec.queueCapacityLine("voidcraft.queue.topology.completion", tier.id()),
                        "tier=" + tier.id() + " completion=" + completion + " pending=" + pending
                                + " workers=" + topologyBudget.workers()
                                + " (ADR-0002 requires room for every pending and running job)"));
            }
            Integer resync = spec.capacity("voidcraft.queue.replication.resync-buffer", tier.id());
            if (resync != null && resyncPolicy > 0 && resync != resyncPolicy) {
                findings.add(new Finding("RESYNC_BUFFER_CAPACITY_MISMATCH",
                        spec.queueCapacityLine("voidcraft.queue.replication.resync-buffer", tier.id()),
                        "tier=" + tier.id() + " capacity=" + resync + " policy=" + resyncPolicy));
            }
            // The buffer has to outlast the baseline it is buffering behind. A
            // capacity equal to the baseline's tick count overflows at exactly the
            // completion boundary and restarts forever, which is a livelock wearing
            // backpressure's name.
            Spec.SnapshotBudget snapshotBudget = spec.snapshot().get(tier.id());
            double chunkRate = spec.policyDouble("snapshot-chunk-kib", 8)
                    * spec.policyDouble("snapshot-chunks-per-tick", 1);
            double margin = spec.policyDouble("resync-buffer-margin", 1.5);
            if (resync != null && snapshotBudget != null && chunkRate > 0) {
                double baselineTicks = snapshotBudget.bytesKib() / chunkRate;
                double required = baselineTicks * margin;
                if (resync < required - EPSILON) {
                    findings.add(new Finding("RESYNC_BUFFER_MARGIN_TOO_SMALL",
                            spec.queueCapacityLine("voidcraft.queue.replication.resync-buffer", tier.id()),
                            "tier=" + tier.id() + " capacity=" + resync + " baselineTicks="
                                    + round(baselineTicks) + " margin=" + margin
                                    + " required=" + round(required)));
                }
            }
        }
    }

    private static void journal(Spec spec, List<Finding> findings) {
        for (Spec.JournalBudget budget : spec.journal().values()) {
            Spec.Tier tier = spec.tiers().get(budget.tierId());
            if (tier == null) {
                findings.add(new Finding("TIER_UNKNOWN", budget.line(), "journal tier=" + budget.tierId()));
                continue;
            }
            if (budget.detailRing() <= 0 || budget.aggregateTable() <= 0 || budget.globalDetail() <= 0
                    || budget.globalAggregate() <= 0 || budget.perTickAppend() <= 0) {
                findings.add(new Finding("JOURNAL_BOUND_NON_POSITIVE", budget.line(),
                        "tier=" + budget.tierId() + " one of the five ADR-0002 D6 bounds is not positive"));
            }
            long perShipDetail = (long) budget.detailRing() * tier.activeShips();
            long perShipAggregate = (long) budget.aggregateTable() * tier.activeShips();
            if (budget.globalDetail() >= perShipDetail || budget.globalAggregate() >= perShipAggregate) {
                findings.add(new Finding("JOURNAL_GLOBAL_CAP_NOT_BINDING", budget.line(),
                        "tier=" + budget.tierId()
                                + " globalDetail=" + budget.globalDetail() + " perShipTotal=" + perShipDetail
                                + " globalAggregate=" + budget.globalAggregate()
                                + " perShipAggregateTotal=" + perShipAggregate
                                + " (a global cap that a per-ship sum never reaches is not a cap)"));
            }
        }
    }

    private static void memory(Spec spec, List<Finding> findings) {
        double ticksPerSecond = spec.policyDouble("ticks-per-second", 20);
        double sharePct = spec.policyDouble("retained-heap-share-max-pct", 25);
        double heapGib = referenceNumber(spec, "heap-gib", -1);
        for (Spec.MemoryBudget budget : spec.memory().values()) {
            if (!spec.tiers().containsKey(budget.tierId())) {
                findings.add(new Finding("TIER_UNKNOWN", budget.line(), "memory tier=" + budget.tierId()));
                continue;
            }
            double expectedRate = budget.allocKibTick() * ticksPerSecond;
            if (Math.abs(expectedRate - budget.allocKibSecond()) > EPSILON) {
                findings.add(new Finding("ALLOC_RATE_INCONSISTENT", budget.line(),
                        "tier=" + budget.tierId() + " perTick=" + budget.allocKibTick()
                                + " declaredRate=" + budget.allocKibSecond() + " expected=" + round(expectedRate)));
            }
            if (heapGib > 0) {
                double allowed = heapGib * 1024.0 * sharePct / 100.0;
                if (budget.retainedMib() > allowed + EPSILON) {
                    findings.add(new Finding("RETAINED_HEAP_EXCEEDS_SHARE", budget.line(),
                            "tier=" + budget.tierId() + " retained=" + budget.retainedMib()
                                    + "MiB allowed=" + round(allowed) + "MiB of a " + heapGib + "GiB heap"));
                }
            }
            if (budget.gcP99Ms() > budget.gcMaxMs() || budget.gcOverheadPct() <= 0
                    || budget.gcOverheadPct() > 20) {
                findings.add(new Finding("GC_BOUND_ORDER", budget.line(),
                        "tier=" + budget.tierId() + " gcP99=" + budget.gcP99Ms() + " gcMax=" + budget.gcMaxMs()
                                + " overheadPct=" + budget.gcOverheadPct()));
            }
        }
    }

    private static void streams(Spec spec, List<Finding> findings) {
        Set<String> declared = new TreeSet<>(spec.streamClasses().keySet());
        Set<String> expected = new TreeSet<>(Adr0002.STREAM_CLASSES);
        if (!declared.equals(expected)) {
            findings.add(new Finding("STREAM_CLASS_SET_MISMATCH", 0,
                    "declared=" + declared + " required=" + expected));
        }
        int declaredCount = (int) spec.policyDouble("replication-stream-classes", -1);
        if (declaredCount > 0 && declaredCount != spec.streamClasses().size()) {
            findings.add(new Finding("STREAM_CLASS_COUNT_MISMATCH", 0,
                    "policy=" + declaredCount + " streamClassRecords=" + spec.streamClasses().size()));
        }
        double shareSum = 0;
        for (Spec.StreamClass streamClass : spec.streamClasses().values()) {
            shareSum += streamClass.byteSharePct();
            if (!Adr0002.QUEUE_OVERFLOW_POLICIES.contains(streamClass.overflow())) {
                findings.add(new Finding("QUEUE_POLICY_UNKNOWN", streamClass.line(),
                        "stream-class=" + streamClass.id() + " policy=" + streamClass.overflow()));
            }
            if (Adr0002.LOSSLESS_STREAM_CLASSES.contains(streamClass.id())
                    && !"REJECT_NEW".equals(streamClass.overflow())) {
                findings.add(new Finding("STREAM_LOSSLESS_POLICY_VIOLATION", streamClass.line(),
                        "stream-class=" + streamClass.id() + " policy=" + streamClass.overflow()
                                + " (ADR-0002 D6: this class may neither coalesce nor drop; an undeliverable"
                                + " payload flags the observer for resync)"));
            }
            if ("sensor-knowledge".equals(streamClass.id())
                    && !"observer-projection".equals(streamClass.entitlement())) {
                findings.add(new Finding("SENSOR_ENTITLEMENT_NOT_PROJECTION", streamClass.line(),
                        "stream-class=" + streamClass.id() + " entitlement=" + streamClass.entitlement()));
            }
            String queueId = "voidcraft.queue.replication." + streamClass.id();
            Spec.QueueDecl queue = spec.queues().get(queueId);
            if (queue == null) {
                findings.add(new Finding("STREAM_QUEUE_MISSING", streamClass.line(),
                        "stream-class=" + streamClass.id() + " expectedQueue=" + queueId));
            } else if (!queue.overflow().equals(streamClass.overflow())) {
                findings.add(new Finding("STREAM_QUEUE_POLICY_MISMATCH", queue.line(),
                        "queue=" + queueId + " policy=" + queue.overflow()
                                + " streamClassPolicy=" + streamClass.overflow()));
            }
        }
        if (!spec.streamClasses().isEmpty() && Math.abs(shareSum - 100.0) > EPSILON) {
            findings.add(new Finding("STREAM_SHARE_SUM_MISMATCH", 0,
                    "byteSharePctSum=" + round(shareSum) + " expected=100"));
        }
        for (Spec.QueueDecl queue : spec.queues().values()) {
            if (!"-".equals(queue.streamClass()) && !spec.streamClasses().containsKey(queue.streamClass())) {
                findings.add(new Finding("STREAM_QUEUE_MISSING", queue.line(),
                        "queue=" + queue.id() + " references unknown stream-class=" + queue.streamClass()));
            }
        }
    }

    private static void networkAndSnapshot(Spec spec, List<Finding> findings) {
        double ticksPerSecond = spec.policyDouble("ticks-per-second", 20);
        double linkPct = spec.policyDouble("link-utilisation-max-pct", 50);
        double chunkKib = spec.policyDouble("snapshot-chunk-kib", 8);
        double chunksPerTick = spec.policyDouble("snapshot-chunks-per-tick", 1);
        double uplinkKibSecond = kibPerSecond(referenceNumber(spec, "uplink-mbit", -1));
        double constrainedDownlinkKibSecond = kibPerSecond(profileNumber(spec, "constrained-client",
                "downlink-mbit", -1));
        double baselineRate = chunkKib * chunksPerTick * ticksPerSecond;

        for (Spec.NetworkBudget budget : spec.network().values()) {
            Spec.Tier tier = spec.tiers().get(budget.tierId());
            if (tier == null) {
                findings.add(new Finding("TIER_UNKNOWN", budget.line(), "network tier=" + budget.tierId()));
                continue;
            }
            if (budget.meanKibSecond() > budget.p95KibSecond() + EPSILON
                    || budget.burstMultiple() < 1.0 || budget.interestSetMax() <= 0) {
                findings.add(new Finding("NETWORK_PERCENTILE_ORDER", budget.line(),
                        "tier=" + budget.tierId() + " mean=" + budget.meanKibSecond()
                                + " p95=" + budget.p95KibSecond() + " burst=" + budget.burstMultiple()
                                + " interestSetMax=" + budget.interestSetMax()));
            }
            double burstRate = budget.p95KibSecond() * budget.burstMultiple();
            double tickCeilingRate = budget.tickCeilingKib() * ticksPerSecond;
            if (burstRate > tickCeilingRate + EPSILON) {
                findings.add(new Finding("BURST_EXCEEDS_TICK_CEILING", budget.line(),
                        "tier=" + budget.tierId() + " burstRate=" + round(burstRate)
                                + "KiB/s tickCeilingRate=" + round(tickCeilingRate) + "KiB/s"));
            }
            if (uplinkKibSecond > 0) {
                double aggregate = budget.p95KibSecond() * tier.observers();
                double allowed = uplinkKibSecond * linkPct / 100.0;
                if (aggregate > allowed + EPSILON) {
                    findings.add(new Finding("AGGREGATE_EGRESS_EXCEEDS_UPLINK", budget.line(),
                            "tier=" + budget.tierId() + " observers=" + tier.observers()
                                    + " aggregate=" + round(aggregate) + "KiB/s allowed=" + round(allowed)
                                    + "KiB/s"));
                }
            }
            Spec.SnapshotBudget snapshotBudget = spec.snapshot().get(budget.tierId());
            if (snapshotBudget != null && baselineRate > 0) {
                double seconds = snapshotBudget.bytesKib() / baselineRate;
                if (seconds > snapshotBudget.seconds() + EPSILON) {
                    findings.add(new Finding("SNAPSHOT_TIME_INFEASIBLE", snapshotBudget.line(),
                            "tier=" + budget.tierId() + " bytes=" + snapshotBudget.bytesKib()
                                    + "KiB at " + round(baselineRate) + "KiB/s needs " + round(seconds)
                                    + "s but declares " + snapshotBudget.seconds() + "s"));
                }
            }
            if (constrainedDownlinkKibSecond > 0) {
                double demand = baselineRate + budget.p95KibSecond();
                double allowed = constrainedDownlinkKibSecond * linkPct / 100.0;
                if (demand > allowed + EPSILON) {
                    findings.add(new Finding("SNAPSHOT_RATE_EXCEEDS_LINK", budget.line(),
                            "tier=" + budget.tierId() + " baseline+steady=" + round(demand)
                                    + "KiB/s allowed=" + round(allowed)
                                    + "KiB/s on the constrained client profile"));
                }
            }
        }
    }

    private static void saveAndLoad(Spec spec, List<Finding> findings) {
        double throughput = spec.policyDouble("save-throughput-kib-s", -1);
        for (Spec.ShipClass shipClass : spec.shipClasses().values()) {
            if (!spec.saveClasses().containsKey(shipClass.id())) {
                findings.add(new Finding("SAVE_CLASS_MISSING", shipClass.line(),
                        "class=" + shipClass.id()));
            }
        }
        for (Spec.SaveClass saveClass : spec.saveClasses().values()) {
            if (!spec.shipClasses().containsKey(saveClass.classId())) {
                findings.add(new Finding("SHIP_CLASS_UNKNOWN", saveClass.line(),
                        "save-class class=" + saveClass.classId()));
            }
        }
        List<Spec.ShipClass> ordered = new ArrayList<>(spec.shipClasses().values());
        ordered.sort((left, right) -> Integer.compare(left.components(), right.components()));
        for (int index = 1; index < ordered.size(); index++) {
            Spec.SaveClass smaller = spec.saveClasses().get(ordered.get(index - 1).id());
            Spec.SaveClass larger = spec.saveClasses().get(ordered.get(index).id());
            if (smaller == null || larger == null) {
                continue;
            }
            if (larger.indexBuildMs() + EPSILON < smaller.indexBuildMs()
                    || larger.stateKib() + EPSILON < smaller.stateKib()) {
                findings.add(new Finding("INDEX_BUILD_NOT_MONOTONIC", larger.line(),
                        "class=" + larger.classId() + " has fewer components than " + smaller.classId()
                                + " would imply: state=" + larger.stateKib() + "/" + smaller.stateKib()
                                + " indexBuild=" + larger.indexBuildMs() + "/" + smaller.indexBuildMs()));
            }
        }
        for (Spec.SaveTier saveTier : spec.saveTiers().values()) {
            if (!spec.tiers().containsKey(saveTier.tierId())) {
                findings.add(new Finding("TIER_UNKNOWN", saveTier.line(), "save-tier tier=" + saveTier.tierId()));
                continue;
            }
            double totalKib = 0;
            for (Map.Entry<String, Integer> mix : spec.tierShips().getOrDefault(saveTier.tierId(), Map.of())
                    .entrySet()) {
                Spec.SaveClass saveClass = spec.saveClasses().get(mix.getKey());
                if (saveClass != null) {
                    totalKib += saveClass.stateKib() * mix.getValue();
                }
            }
            if (throughput > 0) {
                double writeMs = totalKib / throughput * 1000.0;
                if (writeMs > saveTier.asyncWriteMs() + EPSILON) {
                    findings.add(new Finding("SAVE_WRITE_INFEASIBLE", saveTier.line(),
                            "tier=" + saveTier.tierId() + " state=" + round(totalKib) + "KiB at "
                                    + throughput + "KiB/s needs " + round(writeMs) + "ms but declares "
                                    + saveTier.asyncWriteMs() + "ms"));
                }
            }
        }
    }

    private static void soakAndIdle(Spec spec, List<Finding> findings) {
        for (Spec.SoakBudget budget : spec.soak().values()) {
            if (!spec.tiers().containsKey(budget.tierId())) {
                findings.add(new Finding("TIER_UNKNOWN", budget.line(), "soak tier=" + budget.tierId()));
                continue;
            }
            boolean bad = budget.heapDriftPct() <= 0 || budget.heapDriftPct() > 5.0
                    || budget.p99DriftPct() <= 0 || budget.p99DriftPct() > 15.0
                    || budget.resyncPerObserverHour() <= 0 || budget.resyncPerObserverHour() > 10.0
                    || budget.gateHours() <= 0 || budget.releaseHours() + EPSILON < budget.gateHours();
            if (bad) {
                findings.add(new Finding("SOAK_DRIFT_UNBOUNDED", budget.line(),
                        "tier=" + budget.tierId() + " heapDrift=" + budget.heapDriftPct()
                                + " p99Drift=" + budget.p99DriftPct()
                                + " resyncPerObserverHour=" + budget.resyncPerObserverHour()
                                + " gateHours=" + budget.gateHours()
                                + " releaseHours=" + budget.releaseHours()));
            }
        }
        for (Spec.IdleBudget budget : spec.idle().values()) {
            Spec.Tier tier = spec.tiers().get(budget.tierId());
            if (tier == null) {
                findings.add(new Finding("TIER_UNKNOWN", budget.line(), "idle tier=" + budget.tierId()));
                continue;
            }
            if (budget.solves() != 0 || budget.payloads() != 0) {
                findings.add(new Finding("IDLE_WORK_NONZERO", budget.line(),
                        "tier=" + budget.tierId() + " solves=" + budget.solves()
                                + " payloads=" + budget.payloads()
                                + " (an idle fleet performs no solve and produces no payload)"));
            }
            Double p0 = spec.phaseBudget().getOrDefault("voidcraft.tick.p0", Map.of()).get(budget.tierId());
            if (p0 != null) {
                double idleMs = budget.perShipMicros() * tier.activeShips() / 1000.0;
                if (idleMs > p0 + EPSILON) {
                    findings.add(new Finding("IDLE_COST_EXCEEDS_PHASE_BUDGET", budget.line(),
                            "tier=" + budget.tierId() + " idleFleetCost=" + round(idleMs)
                                    + "ms exceeds the P0 lifecycle budget of " + p0 + "ms"));
                }
            }
        }
    }

    private static void topology(Spec spec, List<Finding> findings) {
        double cores = referenceNumber(spec, "cores", -1);
        double reserved = spec.policyDouble("worker-cores-reserved", 0);
        double wallCeiling = spec.policyDouble("job-wall-ceiling-ms", -1);
        for (Spec.TopologyBudget budget : spec.topology().values()) {
            if (!spec.tiers().containsKey(budget.tierId())) {
                findings.add(new Finding("TIER_UNKNOWN", budget.line(), "topology tier=" + budget.tierId()));
                continue;
            }
            if (cores > 0 && budget.workers() > cores - reserved) {
                findings.add(new Finding("WORKER_CONCURRENCY_EXCEEDS_HARDWARE", budget.line(),
                        "tier=" + budget.tierId() + " workers=" + budget.workers()
                                + " referenceCores=" + round(cores) + " reserved=" + round(reserved)));
            }
            if (wallCeiling > 0 && budget.jobWallMs() > wallCeiling) {
                findings.add(new Finding("JOB_WALL_EXCEEDS_CEILING", budget.line(),
                        "tier=" + budget.tierId() + " jobWallMs=" + budget.jobWallMs()
                                + " ceiling=" + wallCeiling));
            }
            if (budget.workers() <= 0 || budget.jobInputMax() <= 0 || budget.jobOutputMax() <= 0
                    || budget.dirtyRegionsPerTick() <= 0) {
                findings.add(new Finding("JOB_BOUND_NON_POSITIVE", budget.line(),
                        "tier=" + budget.tierId() + " workers=" + budget.workers()
                                + " inputMax=" + budget.jobInputMax()
                                + " outputMax=" + budget.jobOutputMax()
                                + " dirtyRegionsPerTick=" + budget.dirtyRegionsPerTick()));
            }
        }
        // A transfer slot released by a stalled client must not be reclaimed so
        // eagerly that a healthy transfer of the largest baseline is killed by it.
        double timeoutSeconds = spec.policyDouble("snapshot-transfer-timeout-s", -1);
        double baselineRate = spec.policyDouble("snapshot-chunk-kib", 8)
                * spec.policyDouble("snapshot-chunks-per-tick", 1)
                * spec.policyDouble("ticks-per-second", 20);
        double largestBaseline = 0;
        for (Spec.SnapshotBudget snapshotBudget : spec.snapshot().values()) {
            largestBaseline = Math.max(largestBaseline, snapshotBudget.bytesKib());
        }
        if (timeoutSeconds > 0 && baselineRate > 0 && largestBaseline > 0
                && timeoutSeconds * baselineRate < largestBaseline * 1.5 - EPSILON) {
            findings.add(new Finding("SNAPSHOT_TIMEOUT_TOO_SHORT", 0,
                    "timeout=" + timeoutSeconds + "s at " + round(baselineRate) + "KiB/s carries "
                            + round(timeoutSeconds * baselineRate) + "KiB, but the largest baseline is "
                            + round(largestBaseline) + "KiB"));
        }
        if (timeoutSeconds <= 0) {
            findings.add(new Finding("SNAPSHOT_TIMEOUT_TOO_SHORT", 0,
                    "no positive snapshot-transfer-timeout-s is declared, so a stalled client"
                            + " could hold a baseline transfer slot for ever"));
        }
        for (Spec.MutationBudget budget : spec.mutationBudgets().values()) {
            if (!spec.tiers().containsKey(budget.tierId())) {
                findings.add(new Finding("TIER_UNKNOWN", budget.line(), "mutation tier=" + budget.tierId()));
                continue;
            }
            if (budget.commitUnitsPerTick() <= 0 || budget.maxPlanUnits() <= budget.commitUnitsPerTick()) {
                findings.add(new Finding("MUTATION_BUDGET_ORDER", budget.line(),
                        "tier=" + budget.tierId() + " commitUnitsPerTick=" + budget.commitUnitsPerTick()
                                + " maxPlanUnits=" + budget.maxPlanUnits()
                                + " (a plan must be able to exceed one tick's budget or ADR-0002's"
                                + " forward-progress guarantee is unreachable)"));
            }
        }
        for (int index = 1; index < SCALE_CHAIN.size(); index++) {
            Spec.MutationBudget smaller = spec.mutationBudgets().get(SCALE_CHAIN.get(index - 1));
            Spec.MutationBudget larger = spec.mutationBudgets().get(SCALE_CHAIN.get(index));
            if (smaller != null && larger != null) {
                compareMonotonic(findings, "commit-units-per-tick", SCALE_CHAIN.get(index - 1),
                        SCALE_CHAIN.get(index), (double) smaller.commitUnitsPerTick(),
                        (double) larger.commitUnitsPerTick());
            }
        }
    }

    private static void cadenceAndRegression(Spec spec, List<Finding> findings) {
        for (Spec.Cadence cadence : spec.cadences()) {
            Map<String, String> profile = spec.hardware().get(cadence.hostProfile());
            if (profile == null) {
                findings.add(new Finding("CADENCE_UNKNOWN_HOST", cadence.line(),
                        "trigger=" + cadence.trigger() + " host=" + cadence.hostProfile()));
            } else if ("absolute".equals(cadence.assertion())
                    && !"yes".equals(profile.get("absolute-budgets"))) {
                findings.add(new Finding("CADENCE_ABSOLUTE_ON_NON_REFERENCE", cadence.line(),
                        "trigger=" + cadence.trigger() + " host=" + cadence.hostProfile()
                                + " asserts absolute tier budgets on a host that is not the reference server"));
            }
            if (!spec.tiers().containsKey(cadence.tierId())) {
                findings.add(new Finding("TIER_UNKNOWN", cadence.line(),
                        "cadence tier=" + cadence.tierId()));
            }
            if (!spec.retention().containsKey(cadence.trigger())) {
                findings.add(new Finding("CADENCE_TRIGGER_UNRETAINED", cadence.line(),
                        "trigger=" + cadence.trigger() + " has no retention record"));
            }
            if (cadence.warmupTicks() <= 0 || cadence.measureTicks() <= cadence.warmupTicks()) {
                findings.add(new Finding("CADENCE_NO_WARMUP", cadence.line(),
                        "trigger=" + cadence.trigger() + " warmup=" + cadence.warmupTicks()
                                + " measure=" + cadence.measureTicks()));
            }
        }
        for (String metric : Adr0002.REQUIRED_REGRESSION_METRICS) {
            if (!spec.regressions().containsKey(metric)) {
                findings.add(new Finding("REGRESSION_METRIC_MISSING", 0, "metric=" + metric));
            }
        }
        for (Spec.Regression regression : spec.regressions().values()) {
            if (regression.thresholdPct() < 0) {
                findings.add(new Finding("REGRESSION_THRESHOLD_NEGATIVE", regression.line(),
                        "metric=" + regression.metric() + " threshold=" + regression.thresholdPct()));
            }
            if ("correctness-checksum".equals(regression.metric())
                    && (Math.abs(regression.thresholdPct()) > EPSILON
                    || !"fail-correctness".equals(regression.policy()))) {
                findings.add(new Finding("CORRECTNESS_THRESHOLD_NONZERO", regression.line(),
                        "metric=" + regression.metric() + " threshold=" + regression.thresholdPct()
                                + " policy=" + regression.policy()
                                + " (any checksum change is a correctness change, however fast the run was)"));
            }
        }
    }

    private static void reportAndWorkloads(Spec spec, List<Finding> findings) {
        for (String field : Adr0002.REQUIRED_REPORT_FIELDS) {
            String kind = spec.reportFields().get(field);
            if (kind == null || !"required".equals(kind)) {
                findings.add(new Finding("REPORT_FIELD_MISSING", 0,
                        "field=" + field + " declaredAs=" + kind));
            }
        }
        for (Map.Entry<String, String> entry : spec.reportFields().entrySet()) {
            if (!"required".equals(entry.getValue()) && !"optional".equals(entry.getValue())) {
                findings.add(new Finding("REPORT_FIELD_KIND_UNKNOWN", 0,
                        "field=" + entry.getKey() + " kind=" + entry.getValue()));
            }
        }
        Set<String> declared = new TreeSet<>(spec.workloads().keySet());
        Set<String> required = new TreeSet<>(Adr0002.REQUIRED_WORKLOADS);
        if (!declared.containsAll(required)) {
            findings.add(new Finding("WORKLOAD_SET_MISMATCH", 0,
                    "declared=" + declared + " required=" + required));
        }
        for (Spec.Workload workload : spec.workloads().values()) {
            if (workload.ticks() <= 0 || workload.damagePerThousand() < 0
                    || workload.commandsPerObserverSecond() < 0 || workload.editsPerThousand() < 0
                    || workload.observerChurnPerThousand() < 0) {
                findings.add(new Finding("WORKLOAD_TICKS_NON_POSITIVE", workload.line(),
                        "workload=" + workload.id() + " ticks=" + workload.ticks()));
            }
            if (!"yes".equals(workload.backpressure()) && !"no".equals(workload.backpressure())) {
                findings.add(new Finding("WORKLOAD_BACKPRESSURE_UNDECLARED", workload.line(),
                        "workload=" + workload.id() + " backpressure=" + workload.backpressure()
                                + " (whether the budgets absorb a fixture is a decision, not a default)"));
            }
        }
    }

    private static double referenceNumber(Spec spec, String key, double fallback) {
        for (Map.Entry<String, Map<String, String>> entry : spec.hardware().entrySet()) {
            if ("yes".equals(entry.getValue().get("absolute-budgets"))) {
                return number(entry.getValue().get(key), fallback);
            }
        }
        return fallback;
    }

    private static double profileNumber(Spec spec, String profile, String key, double fallback) {
        Map<String, String> values = spec.hardware().get(profile);
        return values == null ? fallback : number(values.get(key), fallback);
    }

    private static double number(String text, double fallback) {
        if (text == null) {
            return fallback;
        }
        try {
            return Double.parseDouble(text);
        } catch (NumberFormatException failure) {
            return fallback;
        }
    }

    private static double kibPerSecond(double megabitPerSecond) {
        return megabitPerSecond <= 0 ? -1 : megabitPerSecond * 1_000_000.0 / 8.0 / 1024.0;
    }

    private static String round(double value) {
        return String.format(Locale.ROOT, "%.3f", value);
    }
}
