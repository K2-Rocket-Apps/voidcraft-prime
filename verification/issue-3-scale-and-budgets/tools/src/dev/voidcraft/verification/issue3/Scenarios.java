package dev.voidcraft.verification.issue3;

import dev.voidcraft.verification.issue3.fixture.Digest;
import dev.voidcraft.verification.issue3.fixture.Fixture;
import dev.voidcraft.verification.issue3.fixture.FixtureGenerator;
import dev.voidcraft.verification.issue3.harness.Percentiles;
import dev.voidcraft.verification.issue3.harness.RegressionGate;
import dev.voidcraft.verification.issue3.harness.ReportSchema;
import dev.voidcraft.verification.issue3.harness.RunResult;
import dev.voidcraft.verification.issue3.harness.SampleStore;
import dev.voidcraft.verification.issue3.harness.SplitMix64;
import dev.voidcraft.verification.issue3.harness.WorkloadProbe;
import dev.voidcraft.verification.issue3.spec.Adr0002;
import dev.voidcraft.verification.issue3.spec.DocumentCheck;
import dev.voidcraft.verification.issue3.spec.Finding;
import dev.voidcraft.verification.issue3.spec.Mutations;
import dev.voidcraft.verification.issue3.spec.Spec;
import dev.voidcraft.verification.issue3.spec.SpecRules;

import java.lang.management.ManagementFactory;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

/** Every Issue #3 scenario, each returning its checks and a trace. */
public final class Scenarios {

    public record Result(String name, String requirement, List<String> checks, List<String> trace,
                         List<RunResult> reports) {
    }

    private static final long FIXTURE_SEED = 20260811L;
    private static final String HARNESS_HOST = "harness-host-a";

    private final Spec spec;
    private final String specDigest;
    private final List<String> specLines;
    private final List<String> mutationLines;
    private final Map<String, List<String>> documents;

    public Scenarios(List<String> specLines, List<String> mutationLines,
                     Map<String, List<String>> documents) {
        this.specLines = List.copyOf(specLines);
        this.mutationLines = List.copyOf(mutationLines);
        this.documents = new LinkedHashMap<>(documents);
        this.spec = Spec.parse(specLines);
        this.specDigest = Digest.ofLines(specLines);
    }

    public List<Result> all() {
        List<Result> results = new ArrayList<>();
        results.add(specConsistency());
        results.add(budgetAttachment());
        results.add(documentConsistency());
        results.add(specMutationSweep());
        results.add(fixtureDeterminism());
        results.add(fixtureShape());
        results.add(percentileCorrectness());
        results.add(sampleBounding());
        results.add(harnessFeasibility());
        results.add(blockIndependence());
        results.add(idleCost());
        results.add(topologyBurst());
        results.add(slowClient());
        results.add(lateJoinAndResync());
        results.add(reportSchema());
        results.add(regressionGateScenario());
        return results;
    }

    // ------------------------------------------------------------------
    // 1. The approved specification is internally consistent.
    // ------------------------------------------------------------------
    private Result specConsistency() {
        Check check = new Check();
        List<String> trace = new ArrayList<>();
        List<Finding> findings = SpecRules.evaluate(spec);
        for (Finding finding : findings) {
            trace.add("finding " + finding.render());
        }
        check.equal(findings.size(), 0, "the approved specification reports no rule violation");

        // Recomputed here rather than trusted from the rule engine: a checker that
        // grades its own homework is not evidence.
        double nominal = spec.policyDouble("nominal-tick-ms", 50);
        double sharePct = spec.policyDouble("max-voidcraft-share-pct", 50);
        for (Spec.Tier tier : spec.tiers().values()) {
            Spec.TierTotal total = spec.tierTotals().get(tier.id());
            double sum = 0;
            for (String phaseId : Adr0002.PHASE_NAMES.keySet()) {
                sum += spec.phaseBudget().get(phaseId).get(tier.id());
            }
            trace.add(String.format(Locale.ROOT,
                    "tier %s phaseSum=%.2fms declared=%.2fms share=%.1f%% reserve=%.2fms",
                    tier.id(), sum, total.voidcraftP95(),
                    total.voidcraftP95() / nominal * 100.0,
                    total.serverP95() - total.voidcraftP95()));
            check.within(sum, total.voidcraftP95(), 1e-6,
                    "tier " + tier.id() + " phase budgets sum to the declared Voidcraft p95");
            check.that(total.voidcraftP95() <= nominal * sharePct / 100.0,
                    "tier " + tier.id() + " leaves Minecraft, Valkyrien Skies, and I/O at least half the tick");
            check.that(total.serverP95() - total.voidcraftP95()
                            >= spec.policyDouble("min-reserve-ms", 25),
                    "tier " + tier.id() + " reserves the declared non-Voidcraft headroom");
        }

        for (Map.Entry<String, Integer> mix : spec.tierShips().get("tier-m-mega").entrySet()) {
            trace.add("tier-m-mega mix " + mix.getKey() + " x" + mix.getValue());
        }
        check.that(spec.blocksOf("tier-m-mega") >= 1_000_000,
                "the mega tier declares at least a million authored blocks");
        check.that(spec.componentsOf("tier-m-mega") > spec.componentsOf("tier-l-capital"),
                "the mega tier carries more components than the capital tier");
        return new Result("spec-consistency",
                "Acceptance: approved tiers, budgets, and envelopes are internally consistent.",
                check.passed(), trace, List.of());
    }

    // ------------------------------------------------------------------
    // 2. The numbers attach to ADR-0002's places and vocabulary.
    // ------------------------------------------------------------------
    private Result budgetAttachment() {
        Check check = new Check();
        List<String> trace = new ArrayList<>();

        check.equal(new TreeSet<>(spec.phases().keySet()),
                new TreeSet<>(Adr0002.PHASE_NAMES.keySet()),
                "every ADR-0002 tick phase has a budget id and no others exist");
        for (Map.Entry<String, String> phase : Adr0002.PHASE_NAMES.entrySet()) {
            Spec.PhaseDecl declared = spec.phases().get(phase.getKey());
            check.equal(declared.name(), phase.getValue(),
                    "phase " + phase.getKey() + " keeps its ADR-0002 name");
            check.equal(declared.policies(), Adr0002.PHASE_POLICIES.get(phase.getKey()),
                    "phase " + phase.getKey() + " keeps its ADR-0002 over-budget policy");
            for (Spec.Tier tier : spec.tiers().values()) {
                Double budget = spec.phaseBudget().get(phase.getKey()).get(tier.id());
                trace.add("budget " + phase.getKey() + " " + tier.id() + " " + budget + "ms");
                check.that(budget != null && budget > 0,
                        "phase " + phase.getKey() + " has a positive budget at tier " + tier.id());
            }
        }

        for (Spec.QueueDecl queue : spec.queues().values()) {
            check.that(Adr0002.QUEUE_OVERFLOW_POLICIES.contains(queue.overflow()),
                    "queue " + queue.id() + " declares an ADR-0002 overflow policy");
        }
        check.equal(new TreeSet<>(spec.streamClasses().keySet()),
                new TreeSet<>(Adr0002.STREAM_CLASSES),
                "the replication contract separates exactly the six required stream classes");
        for (String lossless : Adr0002.LOSSLESS_STREAM_CLASSES) {
            check.equal(spec.streamClasses().get(lossless).overflow(), "REJECT_NEW",
                    "stream class " + lossless + " may neither coalesce nor drop");
        }
        check.equal(spec.streamClasses().get("sensor-knowledge").entitlement(), "observer-projection",
                "sensor knowledge is replicated from a per-observer projection, never a truth object");

        for (Spec.Tier tier : spec.tiers().values()) {
            Spec.CommandBudget command = spec.commands().get(tier.id());
            int required = command.desiredCapacity() + command.validationBudget()
                    + 2 * (command.desiredCapacity() + command.actionCapacity());
            check.equal(command.ackCapacity(), required,
                    "tier " + tier.id() + " sizes the acknowledgement channel by ADR-0002's formula");
            Spec.TopologyBudget topology = spec.topology().get(tier.id());
            int pending = spec.capacity("voidcraft.queue.topology.pending", tier.id());
            int completion = spec.capacity("voidcraft.queue.topology.completion", tier.id());
            check.that(completion >= pending + topology.workers(),
                    "tier " + tier.id() + " can hold every pending and running topology job");
            Spec.MutationBudget mutation = spec.mutationBudgets().get(tier.id());
            check.that(mutation.maxPlanUnits() > mutation.commitUnitsPerTick(),
                    "tier " + tier.id() + " allows a plan larger than one tick's commit budget,"
                            + " so ADR-0002's forward-progress guarantee is reachable");
        }
        return new Result("budget-attachment",
                "Acceptance: budgets attach to ADR-0002 phases, queues, and stream classes.",
                check.passed(), trace, List.of());
    }

    // ------------------------------------------------------------------
    // 3. The numbers printed in the documents are the numbers in the file.
    // ------------------------------------------------------------------
    private Result documentConsistency() {
        Check check = new Check();
        List<String> trace = new ArrayList<>();
        for (Map.Entry<String, Map<String, Long>> tier
                : DocumentCheck.derivedTotals(spec).entrySet()) {
            trace.add("derived " + tier.getKey() + " " + tier.getValue());
        }
        check.that(!documents.isEmpty(),
                "the documents that quote these budgets were supplied to the checker");
        for (Map.Entry<String, List<String>> document : documents.entrySet()) {
            DocumentCheck.Report report = DocumentCheck.check(spec, document.getKey(),
                    document.getValue());
            for (String skipped : report.skipped()) {
                trace.add("skipped " + skipped);
            }
            for (DocumentCheck.Mismatch mismatch : report.mismatches()) {
                trace.add("MISMATCH " + mismatch.render());
            }
            trace.add(document.getKey() + " cells checked: " + report.checked().size());
            check.equal(report.mismatches(), List.of(),
                    document.getKey() + " quotes the specification's numbers exactly");
            check.that(report.checked().size() >= 60,
                    document.getKey() + " has a substantial marked table to check ("
                            + report.checked().size() + " cells)");
        }

        // A positive control: a document with one digit changed must be caught,
        // or this scenario is checking nothing.
        String victim = documents.keySet().iterator().next();
        List<String> corrupted = new ArrayList<>();
        boolean changed = false;
        for (String line : documents.get(victim)) {
            if (!changed && line.contains("| 600,000 |")) {
                corrupted.add(line.replace("| 600,000 |", "| 604,000 |"));
                changed = true;
            } else {
                corrupted.add(line);
            }
        }
        check.that(changed, "the positive control found the capital tier's block count to corrupt");
        DocumentCheck.Report corruptedReport = DocumentCheck.check(spec, victim + "(corrupted)",
                corrupted);
        trace.add("positive control mismatches: " + corruptedReport.mismatches().size());
        check.that(corruptedReport.mismatches().size() == 1
                        && corruptedReport.mismatches().get(0).column().equals("blocks"),
                "a single wrong digit in a derived total is detected, which is the defect this rule exists for");
        return new Result("doc-consistency",
                "Definition of done: the decision record and the performance plan quote the approved numbers.",
                check.passed(), trace, List.of());
    }

    // ------------------------------------------------------------------
    // 4. The rule engine detects, rather than defining its own result.
    // ------------------------------------------------------------------
    private Result specMutationSweep() {
        Check check = new Check();
        List<String> trace = new ArrayList<>();
        List<Mutations.Mutation> mutations = Mutations.parse(mutationLines);
        Set<String> covered = new LinkedHashSet<>();
        for (Mutations.Mutation mutation : mutations) {
            Mutations.Applied applied = Mutations.apply(mutation, specLines);
            Set<String> produced = new TreeSet<>();
            for (Finding finding : SpecRules.evaluate(Spec.parse(applied.lines()))) {
                produced.add(finding.code());
            }
            trace.add("mutation " + mutation.id() + " -> " + produced);
            check.equal(produced, mutation.expected(),
                    "mutation " + mutation.id() + " produces exactly " + mutation.expected());
            covered.addAll(produced);
        }
        Set<String> uncovered = new TreeSet<>(SpecRules.ALL_CODES);
        uncovered.removeAll(covered);
        check.equal(uncovered, new TreeSet<String>(),
                "every declared rule code is fired by at least one negative fixture");
        check.that(mutations.size() >= SpecRules.ALL_CODES.size() - 4,
                "the negative fixture set is at least as large as the rule set minus its cascades");
        return new Result("spec-mutation-sweep",
                "Required test: the specification checker detects seeded defects exactly.",
                check.passed(), trace, List.of());
    }

    // ------------------------------------------------------------------
    // 4. Fixture generation is deterministic, and its seeds are recorded.
    // ------------------------------------------------------------------
    private Result fixtureDeterminism() {
        Check check = new Check();
        List<String> trace = new ArrayList<>();
        for (String tierId : spec.tiers().keySet()) {
            Fixture first = FixtureGenerator.generate(spec, specDigest, tierId, "normal-operation",
                    FIXTURE_SEED);
            Fixture second = FixtureGenerator.generate(spec, specDigest, tierId, "normal-operation",
                    FIXTURE_SEED);
            trace.add("fixture " + first.fixtureId() + " revision=" + first.revision()
                    + " lines=" + first.body().size() + " digest=" + first.digest());
            check.equal(second.digest(), first.digest(),
                    "fixture " + tierId + " regenerates to the same digest");
            check.equal(second.body(), first.body(),
                    "fixture " + tierId + " regenerates byte-for-byte");

            Fixture otherSeed = FixtureGenerator.generate(spec, specDigest, tierId, "normal-operation",
                    FIXTURE_SEED + 1);
            check.that(!otherSeed.digest().equals(first.digest()),
                    "fixture " + tierId + " changes when its declared seed changes");

            Fixture otherWorkload = FixtureGenerator.generate(spec, specDigest, tierId, "combat",
                    FIXTURE_SEED);
            check.that(!otherWorkload.digest().equals(first.digest()),
                    "fixture " + tierId + " changes when its workload changes");

            check.that(first.body().contains("declared-seed " + FIXTURE_SEED),
                    "fixture " + tierId + " records its declared seed in the fixture body");
            check.that(first.body().contains("spec-digest " + specDigest),
                    "fixture " + tierId + " records the specification digest it was generated from");
            check.that(first.body().contains("fixture-revision " + FixtureGenerator.REVISION),
                    "fixture " + tierId + " records its format revision");
        }

        // A different specification must not silently produce the same fixture.
        List<String> mutated = new ArrayList<>(specLines);
        mutated.add("# a comment that changes the specification digest");
        Fixture fromMutatedSpec = FixtureGenerator.generate(Spec.parse(mutated),
                Digest.ofLines(mutated), "tier-s-patrol", "normal-operation", FIXTURE_SEED);
        Fixture fromApprovedSpec = FixtureGenerator.generate(spec, specDigest, "tier-s-patrol",
                "normal-operation", FIXTURE_SEED);
        check.that(!fromMutatedSpec.digest().equals(fromApprovedSpec.digest()),
                "a fixture generated from a different specification carries a different digest");
        return new Result("fixture-determinism",
                "Required test: fixture generation is deterministic and records every seed.",
                check.passed(), trace, List.of());
    }

    // ------------------------------------------------------------------
    // 5. A generated fixture matches the tier it claims to represent.
    // ------------------------------------------------------------------
    private Result fixtureShape() {
        Check check = new Check();
        List<String> trace = new ArrayList<>();
        Set<String> requiredPathologies = new LinkedHashSet<>(List.of(
                "long-conduit-loop", "bridge-heavy-graph", "checkerboard-seal-patch",
                "split-merge-candidate", "dense-component-cluster", "door-cluster"));
        for (String tierId : spec.tiers().keySet()) {
            Fixture fixture = FixtureGenerator.generate(spec, specDigest, tierId, "combat", FIXTURE_SEED);
            Spec.Tier tier = spec.tiers().get(tierId);
            trace.add(String.format(Locale.ROOT,
                    "%s ships=%d blocks=%d components=%d compartments=%d conduits=%d systems=%d observers=%d",
                    tierId, fixture.ships().size(), fixture.blockCount(), fixture.componentCount(),
                    fixture.compartmentCount(), fixture.conduitCount(), fixture.activeSystemCount(),
                    fixture.observers().size()));
            check.equal(fixture.ships().size(), tier.activeShips(),
                    tierId + " generates the declared number of concurrently active ships");
            check.equal(fixture.componentCount(), (int) spec.componentsOf(tierId),
                    tierId + " generates the declared component count");
            check.equal(fixture.compartmentCount(), (int) spec.compartmentsOf(tierId),
                    tierId + " generates the declared compartment count");
            check.equal(fixture.blockCount(), spec.blocksOf(tierId),
                    tierId + " declares the tier's authored block count");
            check.equal(fixture.activeSystemCount(), (int) spec.activeSystemsOf(tierId),
                    tierId + " generates the declared active-system count");
            check.equal(fixture.observers().size(), tier.observers(),
                    tierId + " places the declared number of observers");
            Set<String> kinds = new LinkedHashSet<>();
            for (Fixture.Pathology pathology : fixture.pathologies()) {
                kinds.add(pathology.kind());
            }
            check.equal(new TreeSet<>(kinds), new TreeSet<>(requiredPathologies),
                    tierId + " carries every pathological topology feature the scope names");
            Spec.NetworkBudget network = spec.network().get(tierId);
            for (Fixture.Observer observer : fixture.observers()) {
                check.that(observer.interestSize() <= network.interestSetMax(),
                        tierId + " observer " + observer.observerId()
                                + " stays inside the declared interest-set bound");
            }
        }
        return new Result("fixture-shape",
                "Acceptance: fixtures realise the approved tier counts and pathological features.",
                check.passed(), trace, List.of());
    }

    // ------------------------------------------------------------------
    // 6. The percentile definition the budgets are written against.
    // ------------------------------------------------------------------
    private Result percentileCorrectness() {
        Check check = new Check();
        List<String> trace = new ArrayList<>();

        long[] tenValues = {10, 20, 30, 40, 50, 60, 70, 80, 90, 100};
        check.equal(Percentiles.nearestRank(tenValues.clone(), 50), 50L,
                "nearest-rank p50 of 10..100 is 50");
        check.equal(Percentiles.nearestRank(tenValues.clone(), 95), 100L,
                "nearest-rank p95 of 10..100 is 100");
        check.equal(Percentiles.nearestRank(tenValues.clone(), 99), 100L,
                "nearest-rank p99 of 10..100 is 100");
        check.equal(Percentiles.nearestRank(tenValues.clone(), 100), 100L,
                "nearest-rank p100 is the maximum");
        check.equal(Percentiles.nearestRank(tenValues.clone(), 0), 10L,
                "nearest-rank p0 is the minimum");
        check.equal(Percentiles.nearestRank(new long[] {7}, 99), 7L,
                "a single sample answers every percentile");
        check.equal(Percentiles.nearestRank(new long[] {5, 5, 5, 5}, 95), 5L,
                "ties do not interpolate a value no tick took");
        long[] hundred = new long[100];
        for (int index = 0; index < 100; index++) {
            hundred[index] = index + 1;
        }
        check.equal(Percentiles.nearestRank(hundred.clone(), 95), 95L,
                "nearest-rank p95 of 1..100 is 95");
        check.equal(Percentiles.nearestRank(hundred.clone(), 99), 99L,
                "nearest-rank p99 of 1..100 is 99");
        check.violates(() -> Percentiles.nearestRank(new long[0], 50), "no samples",
                "an empty sample set is refused rather than answered with zero");
        check.violates(() -> Percentiles.nearestRank(new long[] {1}, 101), "percentile out of range",
                "a percentile outside 0..100 is refused");

        double tolerance = spec.samplingDouble("percentile-tolerance-pct", 1.0);
        SampleStore store = newStore(0x1234L);
        SplitMix64 random = new SplitMix64(0xABCDEFL);
        long[] raw = new long[50_000];
        for (int index = 0; index < raw.length; index++) {
            // A skewed distribution with a heavy tail, which is what a tick
            // histogram actually looks like and where naive percentile code fails.
            double base = 120_000 + random.nextDouble() * 40_000;
            double tail = random.nextDouble() < 0.02 ? random.nextDouble() * 3_000_000 : 0;
            raw[index] = (long) (base + tail);
            store.record(raw[index]);
        }
        for (double percentile : new double[] {50, 95, 99}) {
            long exact = Percentiles.nearestRank(raw.clone(), percentile);
            long viaStore = store.exactPercentileNanos(percentile);
            long viaHistogram = store.histogramPercentileNanos(percentile);
            trace.add(String.format(Locale.ROOT, "p%.0f exact=%dns histogram=%dns error=%.4f%%",
                    percentile, exact, viaHistogram,
                    Percentiles.relativeErrorPct(viaHistogram, exact)));
            check.equal(viaStore, exact, "the sample store's exact p" + (int) percentile
                    + " equals the independently computed value");
            check.within(viaHistogram, exact, tolerance,
                    "the bounded histogram answers p" + (int) percentile
                            + " within the approved tolerance");
        }
        check.equal(store.histogramUnderflow(), 0L,
                "no sample fell below the configured histogram floor");
        check.equal(store.histogramOverflow(), 0L,
                "no sample rose above the configured histogram ceiling");

        // The two assertions above are vacuously true unless something proves the
        // counters can move. A review reproduced exactly that: replacing the
        // underflow and overflow branches with a clamp into the edge buckets left
        // the whole suite passing, because no scenario ever fed an out-of-range
        // sample. A 2.5-second stall tick would then have been reported as a
        // 2-second tick with no trace at all.
        double floorUs = spec.samplingDouble("histogram-min-us", 1);
        double ceilingUs = spec.samplingDouble("histogram-max-us", 2000000);
        long belowFloor = (long) (floorUs * 1000 / 2);
        long aboveCeiling = (long) (ceilingUs * 1000 * 1.5);
        SampleStore ranged = newStore(0x777L);
        ranged.record(belowFloor);
        ranged.record(150_000);
        ranged.record(aboveCeiling);
        trace.add("range witness: floor=" + floorUs + "us ceiling=" + ceilingUs
                + "us underflow=" + ranged.histogramUnderflow()
                + " overflow=" + ranged.histogramOverflow()
                + " max=" + ranged.maximumNanos() + "ns");
        check.equal(ranged.count(), 3L, "every out-of-range sample is still counted");
        check.equal(ranged.histogramUnderflow(), 1L,
                "a sample below the histogram floor increments the underflow counter"
                        + " rather than being clamped into the first bucket");
        check.equal(ranged.histogramOverflow(), 1L,
                "a sample above the histogram ceiling increments the overflow counter"
                        + " rather than being clamped into the last bucket");
        check.equal(ranged.maximumNanos(), aboveCeiling,
                "the true maximum survives even when the histogram cannot bucket it");
        check.equal(ranged.exactPercentileNanos(100), aboveCeiling,
                "the exact percentile path reports the real worst tick, not the histogram ceiling");
        return new Result("percentile-correctness",
                "Required test: the harness emits the percentiles the budgets are written against.",
                check.passed(), trace, List.of());
    }

    // ------------------------------------------------------------------
    // 7. Retention stays bounded for a soak-length run.
    // ------------------------------------------------------------------
    private Result sampleBounding() {
        Check check = new Check();
        List<String> trace = new ArrayList<>();
        int rawMax = (int) spec.samplingLong("raw-sample-max", 200000);
        int reservoirSize = (int) spec.samplingLong("reservoir-size", 65536);
        double tolerance = spec.samplingDouble("percentile-tolerance-pct", 1.0);

        long soakTicks = spec.workloads().get("soak").ticks();
        trace.add("soak workload declares " + soakTicks + " ticks; raw cap is " + rawMax);
        check.that(soakTicks > rawMax,
                "the declared soak run is longer than the raw sample cap, so the bound has to work");

        SampleStore store = newStore(0x5EEDL);
        SplitMix64 random = new SplitMix64(0x1111L);
        long[] all = new long[rawMax * 2];
        for (int index = 0; index < all.length; index++) {
            all[index] = 100_000 + (long) (random.nextDouble() * 900_000);
            store.record(all[index]);
        }
        check.equal(store.count(), (long) all.length, "every sample is counted");
        check.that(store.rawTruncated(), "the raw buffer stops growing at its declared cap");
        check.equal(store.rawCount(), rawMax, "the raw buffer holds exactly its declared cap");
        check.equal(store.reservoirCount(), reservoirSize,
                "the archived reservoir holds exactly its declared size");
        check.violates(() -> store.exactPercentileNanos(95), "truncated",
                "a truncated raw buffer refuses to answer an exact percentile rather than answering wrongly");
        for (double percentile : new double[] {50, 95, 99}) {
            long exact = Percentiles.nearestRank(all.clone(), percentile);
            long viaHistogram = store.histogramPercentileNanos(percentile);
            trace.add(String.format(Locale.ROOT, "soak-length p%.0f exact=%dns histogram=%dns error=%.4f%%",
                    percentile, exact, viaHistogram, Percentiles.relativeErrorPct(viaHistogram, exact)));
            check.within(viaHistogram, exact, tolerance,
                    "the histogram still answers p" + (int) percentile + " past the raw cap");
        }

        SampleStore replay = newStore(0x5EEDL);
        for (long sample : all) {
            replay.record(sample);
        }
        check.equal(replay.reservoirSamples(), store.reservoirSamples(),
                "the archived reservoir is reproducible from the same stream and seed");
        SampleStore otherSeed = newStore(0x5EEEL);
        for (long sample : all) {
            otherSeed.record(sample);
        }
        check.that(!otherSeed.reservoirSamples().equals(store.reservoirSamples()),
                "a different reservoir seed selects a different archived sample");
        return new Result("sample-bounding",
                "Acceptance: artifact retention is bounded and percentiles survive a soak-length run.",
                check.passed(), trace, List.of());
    }

    // ------------------------------------------------------------------
    // 8. The harness feasibility proof.
    // ------------------------------------------------------------------
    private Result harnessFeasibility() {
        Check check = new Check();
        List<String> trace = new ArrayList<>();
        List<RunResult> reports = new ArrayList<>();
        for (String tierId : List.of("tier-s-patrol", "tier-l-capital")) {
            Fixture fixture = FixtureGenerator.generate(spec, specDigest, tierId, "normal-operation",
                    FIXTURE_SEED);
            Spec.Workload workload = spec.workloads().get("normal-operation");
            WorkloadProbe.Options options = WorkloadProbe.Options.of(400, 2000);
            WorkloadProbe.Result result = new WorkloadProbe(spec, fixture, workload, options).run();
            trace.add(WorkloadProbe.summarise(result));

            long p50 = result.samples().exactPercentileNanos(50);
            long p95 = result.samples().exactPercentileNanos(95);
            long p99 = result.samples().exactPercentileNanos(99);
            long max = result.samples().maximumNanos();
            trace.add(String.format(Locale.ROOT,
                    "%s exact p50=%dus p95=%dus p99=%dus max=%dus mean=%.1fus",
                    tierId, p50 / 1000, p95 / 1000, p99 / 1000, max / 1000,
                    result.samples().meanNanos() / 1000.0));
            check.equal(result.counters().ticks, 2000L, tierId + " measured the requested tick count");
            check.that(p50 <= p95 && p95 <= p99 && p99 <= max,
                    tierId + " emits ordered p50, p95, p99, and maximum tick times");
            check.equal(result.samples().histogramUnderflow(), 0L,
                    tierId + " produced no tick below the configured histogram floor");
            check.that(result.allocatedBytes() > 0,
                    tierId + " measured a non-zero allocation figure");
            check.equal(result.allocationSource(),
                    "com.sun.management.ThreadMXBean.getCurrentThreadAllocatedBytes",
                    tierId + " names the source of its allocation figure");
            check.that(result.counters().workUnits > 0, tierId + " performed measurable work");

            WorkloadProbe.Result repeat = new WorkloadProbe(spec, fixture, workload, options).run();
            check.equal(repeat.correctnessChecksum(), result.correctnessChecksum(),
                    tierId + " produces the same correctness checksum on a second run");
            check.equal(repeat.counters().snapshot(), result.counters().snapshot(),
                    tierId + " produces identical counters on a second run despite different timings");

            // Warm-up length is a report field, not a workload parameter: changing
            // it must not change what the run computed.
            WorkloadProbe.Result longerWarmup = new WorkloadProbe(spec, fixture, workload,
                    WorkloadProbe.Options.of(900, 2000)).run();
            check.equal(longerWarmup.correctnessChecksum(), result.correctnessChecksum(),
                    tierId + " produces the same correctness checksum under a different warm-up length");

            WorkloadProbe.Result combat = new WorkloadProbe(spec,
                    FixtureGenerator.generate(spec, specDigest, tierId, "combat", FIXTURE_SEED),
                    spec.workloads().get("combat"), options).run();
            check.that(!combat.correctnessChecksum().equals(result.correctnessChecksum()),
                    tierId + " produces a different correctness checksum for a different workload");

            // Every queue stayed inside the capacity the specification declares.
            for (Map.Entry<String, Long> entry : result.queueHighWater().entrySet()) {
                Integer capacity = spec.capacity(entry.getKey(), tierId);
                if (capacity != null) {
                    check.that(entry.getValue() <= capacity,
                            tierId + " queue " + entry.getKey() + " stayed within its declared capacity");
                }
            }
            check.equal(result.counters().topologyCompletionRefusals, 0L,
                    tierId + " never refused a topology completion, as the capacity arithmetic requires");
            check.equal(result.counters().structureEventsRejected, 0L,
                    tierId + " sized the structure-event queue for its declared workload");
            check.equal(result.counters().dirtyRegionsMarked,
                    result.counters().topologyJobsScheduled + result.counters().dirtyRegionsOutstanding,
                    tierId + " lost no topology obligation: every marked region was scheduled or is still dirty");

            RunResult report = instrumentReport(fixture, workload, options, result);
            reports.add(report);
            List<String> problems = ReportSchema.validate(spec, report);
            check.equal(problems, List.of(), tierId + " emits a report that satisfies the approved schema");
        }
        return new Result("harness-feasibility",
                "Required test: a harness that emits the required percentiles and a correctness checksum.",
                check.passed(), trace, reports);
    }

    // ------------------------------------------------------------------
    // 9. Nothing measured is proportional to block count.
    // ------------------------------------------------------------------
    private Result blockIndependence() {
        Check check = new Check();
        List<String> trace = new ArrayList<>();
        String tierId = "tier-l-capital";
        Spec.Workload workload = spec.workloads().get("combat");
        WorkloadProbe.Options options = WorkloadProbe.Options.of(200, 800);

        Fixture normal = FixtureGenerator.generate(spec, specDigest, tierId, "combat", FIXTURE_SEED, 1);
        Fixture inflated = FixtureGenerator.generate(spec, specDigest, tierId, "combat", FIXTURE_SEED, 16);
        trace.add("blocks x1=" + normal.blockCount() + " x16=" + inflated.blockCount());
        check.equal(inflated.blockCount(), normal.blockCount() * 16,
                "the inflated fixture really does carry sixteen times the authored blocks");
        check.equal(inflated.componentCount(), normal.componentCount(),
                "component count is unchanged by the block inflation");
        check.equal(inflated.compartmentCount(), normal.compartmentCount(),
                "compartment count is unchanged by the block inflation");
        check.equal(inflated.derivedSeed(), normal.derivedSeed(),
                "both fixtures were generated from the identical random stream");
        check.that(!inflated.digest().equals(normal.digest()),
                "the two fixtures are nevertheless distinguishable by digest");

        WorkloadProbe.Result normalResult = new WorkloadProbe(spec, normal, workload, options).run();
        WorkloadProbe.Result inflatedResult = new WorkloadProbe(spec, inflated, workload, options).run();
        trace.add("work x1=" + normalResult.counters().workUnits
                + " x16=" + inflatedResult.counters().workUnits);
        check.equal(inflatedResult.counters().workUnits, normalResult.counters().workUnits,
                "measured work is identical at sixteen times the block count");
        check.equal(inflatedResult.counters().activeSystemsSolved,
                normalResult.counters().activeSystemsSolved,
                "solver work scales with active systems, not with blocks");
        check.equal(inflatedResult.counters().payloadsBuilt, normalResult.counters().payloadsBuilt,
                "replication work scales with changed observers, not with blocks");
        return new Result("block-independence",
                "Invariant: no measured work is proportional to total hull blocks.",
                check.passed(), trace, List.of());
    }

    // ------------------------------------------------------------------
    // 10. Idle ships cost almost nothing.
    // ------------------------------------------------------------------
    private Result idleCost() {
        Check check = new Check();
        List<String> trace = new ArrayList<>();
        String tierId = "tier-fleet";
        Fixture fixture = FixtureGenerator.generate(spec, specDigest, tierId, "normal-operation",
                FIXTURE_SEED);
        Spec.Workload idle = new Spec.Workload("idle-fleet", 4000, 0, 0, 0, 0, "no", 0);
        int cadence = (int) spec.policyDouble("cadence-refresh-ticks", 100);
        long measured = 1000;
        WorkloadProbe.Result result = new WorkloadProbe(spec, fixture, idle,
                WorkloadProbe.Options.of(0, measured)).run();
        trace.add("idle fleet: solved=" + result.counters().activeSystemsSolved
                + " payloads=" + result.counters().payloadsBuilt
                + " cadenceRefreshes=" + result.counters().cadenceRefreshes);

        long expectedRefreshes = (measured + cadence - 1) / cadence;
        check.equal(result.counters().cadenceRefreshes, expectedRefreshes,
                "the bounded cadence refresh runs exactly as often as the policy declares");
        check.equal(result.counters().activeSystemsSolved,
                expectedRefreshes * fixture.activeSystemCount(),
                "an idle fleet solves only on the cadence refresh and never otherwise");
        check.equal(result.counters().payloadsBuilt, 0L,
                "an idle fleet produces no replication payload at all");
        check.equal(result.counters().observersSkippedUnchanged,
                measured * fixture.observers().size(),
                "every unchanged observer costs a lookup rather than a rebuilt payload");
        check.equal(result.counters().commandsOffered, 0L, "an idle fleet receives no command");
        check.equal(result.counters().plansOffered, 0L, "an idle fleet resolves no interaction");
        check.equal(result.counters().dirtyRegionsMarked, 0L, "an idle fleet dirties no region");

        Spec.IdleBudget budget = spec.idle().get(tierId);
        Spec.Tier tier = spec.tiers().get(tierId);
        double declaredMs = budget.perShipMicros() * tier.activeShips() / 1000.0;
        double p0 = spec.phaseBudget().get("voidcraft.tick.p0").get(tierId);
        trace.add(String.format(Locale.ROOT,
                "declared idle fleet cost %.3fms against a P0 budget of %.3fms", declaredMs, p0));
        check.that(declaredMs <= p0,
                "the declared idle cost for a full fleet fits inside the lifecycle phase budget");
        check.equal(budget.solves(), 0, "the specification declares zero idle solves");
        check.equal(budget.payloads(), 0, "the specification declares zero idle payloads");
        return new Result("idle-cost",
                "Invariant: idle ships and distant irrelevant state have near-zero recurring cost.",
                check.passed(), trace, List.of());
    }

    // ------------------------------------------------------------------
    // 11. A topology burst is expressed as backpressure, not as loss.
    // ------------------------------------------------------------------
    private Result topologyBurst() {
        Check check = new Check();
        List<String> trace = new ArrayList<>();
        String tierId = "tier-l-capital";

        // Part one: every canonical workload runs at every tier, every declared
        // bound holds, and each fixture behaves the way the specification claims.
        // The soak workload declares 288,000 ticks; 600 of them are enough to show
        // its bounds hold, and the trace says so rather than implying a full soak.
        for (String sweepTier : spec.tiers().keySet()) {
            for (String workloadId : Adr0002.REQUIRED_WORKLOADS) {
                Spec.Workload canonical = spec.workloads().get(workloadId);
                Fixture canonicalFixture = FixtureGenerator.generate(spec, specDigest, sweepTier,
                        workloadId, FIXTURE_SEED);
                WorkloadProbe.Result canonicalResult = new WorkloadProbe(spec, canonicalFixture,
                        canonical, WorkloadProbe.Options.of(100, 600)).run();
                WorkloadProbe.Counters c = canonicalResult.counters();
                trace.add(String.format(Locale.ROOT,
                        "%s/%s (declares %d ticks, 600 sampled, backpressure=%s):"
                                + " marked=%d scheduled=%d outstanding=%d returned=%d deferred=%d"
                                + " rejectedPlans=%d rejectedEdits=%d",
                        sweepTier, workloadId, canonical.ticks(), canonical.backpressure(),
                        c.dirtyRegionsMarked, c.topologyJobsScheduled, c.dirtyRegionsOutstanding,
                        c.topologyObligationsReturned, c.plansDeferred, c.plansRejected,
                        c.structureEventsRejected));
                String label = sweepTier + "/" + workloadId;
                check.equal(c.dirtyRegionsMarked, c.topologyJobsScheduled + c.dirtyRegionsOutstanding,
                        label + " lost no topology obligation");
                check.equal(c.topologyCompletionRefusals, 0L,
                        label + " never refused a topology completion");
                check.equal(c.liveEnqueueWhileResyncing, 0L,
                        label + " never delivered a live delta to a resyncing observer");
                if (canonical.absorbed()) {
                    check.equal(c.topologyObligationsReturned, 0L,
                            label + " is declared absorbed and returned no topology obligation");
                    check.equal(c.structureEventsRejected, 0L,
                            label + " is declared absorbed and refused no structure event");
                    check.equal(c.plansRejected, 0L,
                            label + " is declared absorbed and refused no interaction");
                } else {
                    check.that(c.topologyObligationsReturned > 0 || c.plansDeferred > 0
                                    || c.plansRejected > 0 || c.structureEventsRejected > 0,
                            label + " is declared a stress fixture and really does drive backpressure");
                }
                for (Map.Entry<String, Long> entry : canonicalResult.queueHighWater().entrySet()) {
                    Integer capacity = spec.capacity(entry.getKey(), sweepTier);
                    if (capacity != null) {
                        check.that(entry.getValue() <= capacity,
                                label + " kept queue " + entry.getKey() + " inside its declared capacity");
                    }
                }
            }
        }

        // Part two: a burst on top of the combat workload, against the same
        // workload without it.
        Fixture fixture = FixtureGenerator.generate(spec, specDigest, tierId, "combat", FIXTURE_SEED);
        Spec.Workload workload = spec.workloads().get("combat");
        WorkloadProbe.Options options = WorkloadProbe.Options.of(200, 1200)
                .withBurst(300, 150, 400.0);
        WorkloadProbe.Result result = new WorkloadProbe(spec, fixture, workload, options).run();
        WorkloadProbe.Counters counters = result.counters();
        WorkloadProbe.Result calm = new WorkloadProbe(spec, fixture, workload,
                WorkloadProbe.Options.of(200, 1200)).run();
        for (Map.Entry<String, Long> entry : counters.snapshot().entrySet()) {
            trace.add("burst counter " + entry.getKey() + "=" + entry.getValue()
                    + " (calm " + calm.counters().snapshot().get(entry.getKey()) + ")");
        }

        check.equal(calm.counters().topologyObligationsReturned, 0L,
                "the combat workload alone fits inside the declared topology budget");
        check.equal(calm.counters().structureEventsRejected, 0L,
                "the combat workload alone fits inside the declared structure-event queue");
        check.that(counters.topologyObligationsReturned > 0,
                "the burst drove the topology queue to refuse work");
        check.equal(counters.dirtyRegionsMarked,
                counters.topologyJobsScheduled + counters.dirtyRegionsOutstanding,
                "a refused rebuild returned its exact region to the dirty set; nothing was dropped");
        check.that(counters.plansDeferred > 0,
                "the burst exceeded the commit budget and deferred whole interactions");
        check.that(counters.plansOverBudgetAdmitted > 0,
                "a plan larger than one tick's budget was still admitted, so backpressure is not starvation");
        check.equal(counters.topologyCompletionRefusals, 0L,
                "the completion queue never refused, as its capacity arithmetic requires");
        check.that(counters.structureEventsRejected > 0,
                "the burst overflowed the structure-event queue and the refusal is counted, not hidden");
        check.that(counters.plansRejected > 0,
                "the action-shaped interaction queue refused new work rather than growing");

        // ADR-0002's rotated admission exists so that a ship taking a large
        // interaction every tick cannot permanently starve the ships behind it.
        // Under a sustained over-budget burst, every ship must still commit.
        long minimumCommits = Long.MAX_VALUE;
        long maximumCommits = 0;
        for (long commits : result.commitsByShip()) {
            minimumCommits = Math.min(minimumCommits, commits);
            maximumCommits = Math.max(maximumCommits, commits);
        }
        trace.add("commits by ship under burst: " + result.commitsByShip()
                + " min=" + minimumCommits + " max=" + maximumCommits);
        check.that(minimumCommits > 0,
                "under sustained over-budget load, rotated admission still committed a plan for every ship");
        check.that(maximumCommits <= minimumCommits * 4,
                "no ship received more than four times another ship's committed plans");

        for (Map.Entry<String, Long> entry : result.queueHighWater().entrySet()) {
            Integer capacity = spec.capacity(entry.getKey(), tierId);
            if (capacity != null) {
                check.that(entry.getValue() <= capacity,
                        "under burst, queue " + entry.getKey() + " stayed within its declared capacity");
            }
        }
        check.equal(result.queueHighWater().get("voidcraft.queue.topology.pending"),
                (long) spec.capacity("voidcraft.queue.topology.pending", tierId),
                "the burst reached the topology queue's declared capacity exactly and went no further");

        // Every counter the burst moved is a field the approved report carries,
        // which is what "the budget format captures backpressure" has to mean.
        RunResult report = instrumentReport(fixture, workload, options, result);
        check.equal(ReportSchema.validate(spec, report), List.of(),
                "the burst run still produces a schema-valid report");
        for (String field : List.of("queue-rejected", "queue-coalesced", "queue-dropped",
                "deferred-work", "returned-obligations", "queue-high-water")) {
            check.that(report.get(field) != null && !RunResult.UNMEASURED.equals(report.get(field)),
                    "the report carries a measured value for " + field);
        }
        check.that(report.number("returned-obligations") > 0,
                "the report's returned-obligations field shows the refused rebuilds");
        check.that(report.number("deferred-work") > 0,
                "the report's deferred-work field shows the deferred interactions");
        check.that(report.number("queue-rejected") > 0,
                "the report's queue-rejected field shows the refused submissions");
        return new Result("topology-burst",
                "Required test: a topology burst proves the budget format captures backpressure.",
                check.passed(), trace, List.of(report));
    }

    // ------------------------------------------------------------------
    // 12. A slow client is isolated, and each stream class behaves as declared.
    // ------------------------------------------------------------------
    private Result slowClient() {
        Check check = new Check();
        List<String> trace = new ArrayList<>();
        String tierId = "tier-l-capital";
        Fixture fixture = FixtureGenerator.generate(spec, specDigest, tierId, "combat", FIXTURE_SEED);
        Spec.Workload workload = spec.workloads().get("combat");

        // A fiftyfold-degraded client. The three overflow policies reach their
        // capacities at different times precisely because the six classes are
        // produced at different rates, so the run has to be long enough for the
        // slowest of them — the causal-event class — to actually fill.
        // Eight degraded observers against four concurrent baseline-transfer slots,
        // so more observers need a resync than can be transferring at once. That
        // contention is the discriminating witness: an earlier version of the model
        // refused to flag an observer when every slot was busy, which would have
        // left a refused causal event silently unreported.
        WorkloadProbe.Options healthy = WorkloadProbe.Options.of(200, 2000);
        WorkloadProbe.Options degraded = healthy.withSlowObservers(8, 0.02);
        WorkloadProbe.Result healthyRun = new WorkloadProbe(spec, fixture, workload, healthy).run();
        WorkloadProbe.Result slowRun = new WorkloadProbe(spec, fixture, workload, degraded).run();
        trace.add("healthy " + WorkloadProbe.summarise(healthyRun));
        trace.add("slow    " + WorkloadProbe.summarise(slowRun));
        for (Map.Entry<String, Long> entry : slowRun.counters().snapshot().entrySet()) {
            trace.add("slow counter " + entry.getKey() + "=" + entry.getValue());
        }

        check.that(slowRun.counters().streamCoalesced > 0,
                "a coalescing stream class superseded queued state for the slow client");
        check.that(slowRun.counters().streamDropped > 0,
                "the high-rate presentation class dropped its oldest queued update");
        check.that(slowRun.counters().streamRejected > 0,
                "a lossless class refused rather than silently discarding");
        check.that(slowRun.counters().resyncFlags > 0,
                "a refused lossless payload flagged the observer for resync instead of leaving it wrong");
        check.equal(slowRun.counters().resyncFlags, slowRun.counters().streamRejected,
                "every refused lossless payload flagged its observer, with no refusal left unflagged");
        check.that(slowRun.counters().resyncWaitingForSlot > 0,
                "more observers needed a baseline than the concurrency limit allows, so the"
                        + " unconditional flag was actually exercised against a busy transfer pool");
        check.that(slowRun.counters().resyncCompleted > 0,
                "an observer that waited for a transfer slot still completed its baseline and replay");
        check.equal(slowRun.counters().liveEnqueueWhileResyncing, 0L,
                "a resyncing observer never received a live delta ahead of its buffered ones");
        check.equal(healthyRun.counters().streamRejected, 0L,
                "a healthy client never reaches the lossless refusal path");

        int maxStreamCapacity = 0;
        for (Spec.StreamClass streamClass : spec.streamClasses().values()) {
            maxStreamCapacity = Math.max(maxStreamCapacity,
                    spec.capacity("voidcraft.queue.replication." + streamClass.id(), tierId));
        }
        trace.add("per-observer stream high water " + slowRun.perObserverStreamHighWater()
                + " against a maximum declared capacity of " + maxStreamCapacity);
        check.that(slowRun.perObserverStreamHighWater() <= maxStreamCapacity,
                "the slow client's outbound queues stayed bounded by their declared capacities");

        // The authoritative simulation is not changed by the degraded client. The
        // digest below covers every counter that describes an authoritative
        // outcome and none that describe delivery, so this is an exact statement
        // rather than a spot check on three fields.
        check.equal(slowRun.authoritativeChecksum(), healthyRun.authoritativeChecksum(),
                "a degraded client changed no authoritative outcome anywhere in the run");
        check.that(!slowRun.correctnessChecksum().equals(healthyRun.correctnessChecksum()),
                "the degradation is nevertheless visible in the full run checksum");
        check.that(slowRun.counters().bytesDelivered < healthyRun.counters().bytesDelivered,
                "the slow client received less, which is where the degradation landed");
        return new Result("slow-client",
                "Required test: a slow-client queue proves per-class policy and slow-client isolation.",
                check.passed(), trace, List.of());
    }

    // ------------------------------------------------------------------
    // 13. Late join and resync stay inside their declared budget.
    // ------------------------------------------------------------------
    private Result lateJoinAndResync() {
        Check check = new Check();
        List<String> trace = new ArrayList<>();
        double chunkKib = spec.policyDouble("snapshot-chunk-kib", 8);
        double chunksPerTick = spec.policyDouble("snapshot-chunks-per-tick", 1);
        double ticksPerSecond = spec.policyDouble("ticks-per-second", 20);
        double baselineRate = chunkKib * chunksPerTick * ticksPerSecond;
        double constrained = spec.hardware().get("constrained-client") == null ? -1
                : Double.parseDouble(spec.hardware().get("constrained-client").get("downlink-mbit"))
                * 1_000_000.0 / 8.0 / 1024.0;
        double linkPct = spec.policyDouble("link-utilisation-max-pct", 50);

        for (Spec.SnapshotBudget snapshot : spec.snapshot().values()) {
            double seconds = snapshot.bytesKib() / baselineRate;
            Spec.NetworkBudget network = spec.network().get(snapshot.tierId());
            trace.add(String.format(Locale.ROOT,
                    "%s baseline %.0fKiB at %.0fKiB/s needs %.2fs against a declared %.0fs",
                    snapshot.tierId(), snapshot.bytesKib(), baselineRate, seconds, snapshot.seconds()));
            check.that(seconds <= snapshot.seconds(),
                    snapshot.tierId() + " can transfer its late-join baseline inside the declared time");
            check.that(baselineRate + network.p95KibSecond() <= constrained * linkPct / 100.0,
                    snapshot.tierId() + " late-join traffic fits the constrained client's link budget");
        }

        String tierId = "tier-l-capital";
        Fixture fixture = FixtureGenerator.generate(spec, specDigest, tierId, "late-join", FIXTURE_SEED);
        Spec.Workload workload = spec.workloads().get("late-join");
        WorkloadProbe.Options options = WorkloadProbe.Options.of(100, 1200).withLateJoin(150);
        WorkloadProbe.Result result = new WorkloadProbe(spec, fixture, workload, options).run();
        trace.add(WorkloadProbe.summarise(result));
        for (Map.Entry<String, Long> entry : result.counters().snapshot().entrySet()) {
            trace.add("counter " + entry.getKey() + "=" + entry.getValue());
        }
        check.that(result.counters().resyncFlags > 0, "the late join started a baseline transfer");
        check.that(result.counters().replayingTicks > 0,
                "the observer spent ticks replaying its buffer after the baseline completed");
        check.that(result.counters().resyncCompleted > 0,
                "the baseline transfer and its buffered replay both completed");
        check.equal(result.counters().liveEnqueueWhileResyncing, 0L,
                "no live delta overtook a buffered one during the transfer");

        // The mega tier is where the buffer arithmetic is tightest: its baseline
        // is the longest, so if any tier's approved capacity were going to
        // overflow at the completion boundary it would be this one.
        Fixture megaFixture = FixtureGenerator.generate(spec, specDigest, "tier-m-mega", "late-join",
                FIXTURE_SEED);
        WorkloadProbe.Result mega = new WorkloadProbe(spec, megaFixture, workload,
                WorkloadProbe.Options.of(100, 2000).withLateJoin(120)).run();
        double chunkPerTick = spec.policyDouble("snapshot-chunk-kib", 8)
                * spec.policyDouble("snapshot-chunks-per-tick", 1);
        double megaBaselineTicks = spec.snapshot().get("tier-m-mega").bytesKib() / chunkPerTick;
        int bufferCap = spec.capacity("voidcraft.queue.replication.resync-buffer", "tier-m-mega");
        trace.add(String.format(Locale.ROOT,
                "mega late join: baselineTicks=%.0f bufferCapacity=%d margin=%.2f restarts=%d completed=%d",
                megaBaselineTicks, bufferCap, bufferCap / megaBaselineTicks,
                mega.counters().resyncBaselineRestarts, mega.counters().resyncCompleted));
        check.that(mega.counters().resyncFlags > 0,
                "the mega-tier late join started a baseline transfer");
        check.equal(bufferCap, (int) spec.policyDouble("resync-buffer-capacity", -1),
                "the resync buffer capacity matches the approved policy");
        check.that(bufferCap >= megaBaselineTicks * spec.policyDouble("resync-buffer-margin", 1.5),
                "the approved buffer outlasts the longest baseline by the approved margin");
        check.equal(mega.counters().resyncBaselineRestarts, 0L,
                "at the approved capacities the longest baseline never has to restart");
        check.that(mega.counters().resyncCompleted > 0,
                "the mega-tier baseline transfer and its buffered replay both completed");

        // Fault injection: shrink the buffer far below its approved capacity so
        // the abandon-and-restart path becomes reachable. Without this the path
        // is code nothing exercises, which is the pattern ADR-0002 rejects
        // outright. The approved numbers are sized so it never fires; this proves
        // it works when it has to, and that it is rate limited when it does.
        WorkloadProbe.Result starved = new WorkloadProbe(spec, megaFixture, workload,
                WorkloadProbe.Options.of(100, 2000).withLateJoin(120).withResyncBufferOverride(8)).run();
        long minIntervalTicks = Math.round(spec.policyDouble("resync-min-interval-s", 10)
                * spec.policyDouble("ticks-per-second", 20));
        trace.add("starved buffer (8 entries): restarts=" + starved.counters().resyncBaselineRestarts
                + " restartWaitTicks=" + starved.counters().resyncRestartWait
                + " minIntervalTicks=" + minIntervalTicks);
        check.that(starved.counters().resyncBaselineRestarts > 0,
                "an overflowing resync buffer abandons and restarts its baseline, and that path runs");
        check.that(starved.counters().resyncRestartWait > 0,
                "a restart is rate limited by the approved minimum interval rather than thrashing");
        check.that(starved.counters().resyncBaselineRestarts
                        <= starved.counters().ticks / minIntervalTicks + 1,
                "restarts are bounded by the approved minimum interval, not by luck");
        check.equal(starved.counters().liveEnqueueWhileResyncing, 0L,
                "even while thrashing, no live delta overtook a buffered one");
        return new Result("late-join-and-resync",
                "Acceptance: late-join snapshot size and time, and resync behaviour, are budgeted.",
                check.passed(), trace, List.of());
    }

    // ------------------------------------------------------------------
    // 14. An incomplete profiling report is refused.
    // ------------------------------------------------------------------
    private Result reportSchema() {
        Check check = new Check();
        List<String> trace = new ArrayList<>();
        Fixture fixture = FixtureGenerator.generate(spec, specDigest, "tier-s-patrol",
                "normal-operation", FIXTURE_SEED);
        Spec.Workload workload = spec.workloads().get("normal-operation");
        WorkloadProbe.Options options = WorkloadProbe.Options.of(100, 400);
        WorkloadProbe.Result result = new WorkloadProbe(spec, fixture, workload, options).run();
        RunResult complete = instrumentReport(fixture, workload, options, result);
        check.equal(ReportSchema.validate(spec, complete), List.of(),
                "a complete instrument report is accepted");

        int refused = 0;
        for (Map.Entry<String, String> field : spec.reportFields().entrySet()) {
            if (!"required".equals(field.getValue())) {
                continue;
            }
            List<String> problems = ReportSchema.validate(spec, complete.without(field.getKey()));
            if (problems.isEmpty()) {
                throw new SpecViolation("FAILED: a report missing the required field "
                        + field.getKey() + " was accepted");
            }
            refused++;
        }
        trace.add("every one of the " + refused + " required fields is individually load-bearing");
        check.that(refused >= 50,
                "removing any one of the approved required fields is refused (" + refused + " checked)");
        check.that(ReportSchema.validate(spec, complete.with("jvm-flags", "  ")).stream()
                        .anyMatch(problem -> problem.contains("blank required field: jvm-flags")),
                "a blank required field is refused as well as a missing one");

        RunResult absoluteOnCi = complete
                .with("assertion-mode", "absolute")
                .with("host-profile", "ci-shared");
        trace.add("absolute-on-ci problems: " + ReportSchema.validate(spec, absoluteOnCi));
        check.that(ReportSchema.validate(spec, absoluteOnCi).stream()
                        .anyMatch(problem -> problem.contains("not the reference server")),
                "a report claiming an absolute tier result on a shared CI runner is refused");

        RunResult absoluteOnReference = complete
                .with("assertion-mode", "absolute")
                .with("host-profile", "ref-server");
        trace.add("absolute-on-reference problems: " + ReportSchema.validate(spec, absoluteOnReference));
        check.that(ReportSchema.validate(spec, absoluteOnReference).stream()
                        .anyMatch(problem -> problem.contains("unmeasured token")),
                "a report claiming an absolute result while carrying unmeasured fields is refused");

        RunResult relativeNoBaseline = measuredReport(complete).with("assertion-mode", "relative");
        check.that(ReportSchema.validate(spec, relativeNoBaseline).stream()
                        .anyMatch(problem -> problem.contains("no baseline artifact")),
                "a report claiming a relative result with no baseline is refused");
        RunResult relativeWithBaseline = relativeNoBaseline
                .with("baseline-artifact", "evidence/baseline/tier-s-patrol.result.txt");
        check.equal(ReportSchema.validate(spec, relativeWithBaseline), List.of(),
                "the same report with a named baseline is accepted");
        check.that(ReportSchema.validate(spec, complete.with("assertion-mode", "guess")).stream()
                        .anyMatch(problem -> problem.contains("unknown assertion-mode")),
                "an invented assertion mode is refused");
        return new Result("report-schema",
                "Acceptance: profiling reports without versions, flags, fixture data, or artifacts are refused.",
                check.passed(), trace, List.of(complete));
    }

    // ------------------------------------------------------------------
    // 15. The regression gate.
    // ------------------------------------------------------------------
    private Result regressionGateScenario() {
        Check check = new Check();
        List<String> trace = new ArrayList<>();
        Fixture fixture = FixtureGenerator.generate(spec, specDigest, "tier-l-capital",
                "normal-operation", FIXTURE_SEED);
        Spec.Workload workload = spec.workloads().get("normal-operation");
        WorkloadProbe.Options options = WorkloadProbe.Options.of(100, 400);
        WorkloadProbe.Result probe = new WorkloadProbe(spec, fixture, workload, options).run();
        RunResult baseline = measuredReport(instrumentReport(fixture, workload, options, probe))
                .with("assertion-mode", "relative")
                .with("baseline-artifact", "evidence/baseline/tier-l-capital.result.txt");

        RegressionGate.Verdict identical = RegressionGate.compare(spec, baseline, baseline, 1.0);
        trace.add("identical -> " + identical.outcome() + " " + identical.reasons());
        check.equal(identical.outcome(), "PASS", "an identical run passes the gate");

        RunResult small = scaleTiming(baseline, 1.03);
        RegressionGate.Verdict smallVerdict = RegressionGate.compare(spec, baseline, small, 1.0);
        trace.add("+3% p95 -> " + smallVerdict.outcome() + " " + smallVerdict.reasons());
        check.equal(smallVerdict.outcome(), "PASS",
                "a 3% drift stays inside the approved 8% timing threshold");

        RunResult large = scaleTiming(baseline, 1.20);
        RegressionGate.Verdict largeVerdict = RegressionGate.compare(spec, baseline, large, 1.0);
        trace.add("+20% p95 -> " + largeVerdict.outcome() + " " + largeVerdict.reasons());
        check.equal(largeVerdict.outcome(), "FAIL_GATE", "a 20% timing regression fails the gate");

        RegressionGate.Verdict noisy = RegressionGate.compare(spec, baseline, large, 12.0);
        trace.add("+20% p95 on a host with 12% measured variance -> " + noisy.outcome());
        check.equal(noisy.outcome(), "PASS",
                "a host whose own measured variance exceeds the drift cannot manufacture a regression");

        RunResult fasterButDifferent = scaleTiming(baseline, 0.70)
                .with("correctness-checksum", "0000000000000000000000000000000000000000000000000000000000000000");
        RegressionGate.Verdict correctness =
                RegressionGate.compare(spec, baseline, fasterButDifferent, 1.0);
        trace.add("-30% p95 with a changed checksum -> " + correctness.outcome());
        check.equal(correctness.outcome(), "FAIL_CORRECTNESS",
                "a run that is 30% faster but changes authoritative outcomes fails as a correctness change");

        RunResult otherFixture = baseline.with("fixture-checksum", "deadbeef");
        RegressionGate.Verdict incomparable =
                RegressionGate.compare(spec, baseline, otherFixture, 1.0);
        trace.add("different fixture checksum -> " + incomparable.outcome());
        check.equal(incomparable.outcome(), "INCOMPARABLE",
                "runs against different fixtures refuse to be compared rather than producing a percentage");
        check.equal(RegressionGate.compare(spec, baseline,
                        baseline.with("fixture-revision", "9.9.9"), 1.0).outcome(), "INCOMPARABLE",
                "runs against different fixture revisions refuse to be compared");
        check.equal(RegressionGate.compare(spec, baseline,
                        baseline.with("host-profile", "ref-server"), 1.0).outcome(), "INCOMPARABLE",
                "runs on different hosts refuse to be compared");

        RunResult allocRegression = baseline.with("alloc-kib-tick",
                String.format(Locale.ROOT, "%.3f", baseline.number("alloc-kib-tick") * 1.25));
        check.equal(RegressionGate.compare(spec, baseline, allocRegression, 1.0).outcome(), "FAIL_GATE",
                "a 25% allocation regression fails the gate");

        // Every per-tier budget the specification declares, one field at a time.
        // A review found the previous version of this scenario pushed only the two
        // tick percentiles over budget, so the eleven other checks were correct
        // code that no assertion exercised — a mutation deleting them survived the
        // whole suite. Each field below now has its own witness, and the
        // at-budget report proves the checks are not trivially always-failing.
        String tierId = "tier-l-capital";
        Spec.TierTotal total = spec.tierTotals().get(tierId);
        Spec.MemoryBudget memoryBudget = spec.memory().get(tierId);
        Spec.NetworkBudget networkBudget = spec.network().get(tierId);
        Spec.SnapshotBudget snapshotBudget = spec.snapshot().get(tierId);
        Spec.SaveTier saveBudget = spec.saveTiers().get(tierId);

        Map<String, Double> absoluteBudgets = new LinkedHashMap<>();
        absoluteBudgets.put("tick-p50-us", total.voidcraftP50() * 1000);
        absoluteBudgets.put("tick-p95-us", total.voidcraftP95() * 1000);
        absoluteBudgets.put("tick-p99-us", total.voidcraftP99() * 1000);
        absoluteBudgets.put("alloc-kib-tick", memoryBudget.allocKibTick());
        absoluteBudgets.put("alloc-kib-s", memoryBudget.allocKibSecond());
        absoluteBudgets.put("retained-mib", memoryBudget.retainedMib());
        absoluteBudgets.put("gc-p99-ms", memoryBudget.gcP99Ms());
        absoluteBudgets.put("gc-max-ms", memoryBudget.gcMaxMs());
        absoluteBudgets.put("gc-overhead-pct", memoryBudget.gcOverheadPct());
        absoluteBudgets.put("bytes-observer-mean-kib-s", networkBudget.meanKibSecond());
        absoluteBudgets.put("bytes-observer-p95-kib-s", networkBudget.p95KibSecond());
        absoluteBudgets.put("snapshot-bytes-kib", snapshotBudget.bytesKib());
        absoluteBudgets.put("snapshot-seconds", snapshotBudget.seconds());
        absoluteBudgets.put("save-enqueue-p95-ms", saveBudget.enqueueP95Ms());

        RunResult atBudget = baseline
                .with("assertion-mode", "absolute")
                .with("host-profile", "ref-server");
        for (Map.Entry<String, Double> budget : absoluteBudgets.entrySet()) {
            atBudget = atBudget.with(budget.getKey(), format(budget.getValue()));
        }
        check.equal(ReportSchema.validate(spec, atBudget), List.of(),
                "the at-budget absolute report satisfies the schema on the reference host");
        RegressionGate.Verdict boundary = RegressionGate.compare(spec, atBudget, atBudget, 100.0);
        trace.add("absolute run exactly at every budget -> " + boundary.outcome());
        check.equal(boundary.outcome(), "PASS",
                "a run sitting exactly on every approved budget passes, so the check is a"
                        + " ceiling rather than a trivially failing assertion");

        for (Map.Entry<String, Double> budget : absoluteBudgets.entrySet()) {
            String field = budget.getKey();
            RunResult over = atBudget.with(field, format(budget.getValue() * 1.01));
            RegressionGate.Verdict verdict = RegressionGate.compare(spec, atBudget, over, 100.0);
            trace.add("absolute over budget on " + field + " -> " + verdict.outcome()
                    + " " + verdict.reasons());
            check.equal(verdict.outcome(), "FAIL_GATE",
                    "an absolute run one percent over the approved " + field
                            + " budget fails the gate");
            check.that(verdict.reasons().stream().anyMatch(reason -> reason.contains(field)),
                    "the gate names " + field + " as the budget it exceeded");
            check.equal(RegressionGate.compare(spec, atBudget,
                            over.with("assertion-mode", "relative")
                                    .with("baseline-artifact", "evidence/baseline.result.txt"),
                            100.0).outcome(), "PASS",
                    "the same one percent over " + field
                            + " passes when the run does not claim an absolute result");
        }
        return new Result("regression-gate",
                "Acceptance: regression thresholds, correctness checks, and comparability are enforced.",
                check.passed(), trace, List.of(baseline));
    }

    // ------------------------------------------------------------------
    // helpers
    // ------------------------------------------------------------------
    private SampleStore newStore(long seed) {
        return new SampleStore(
                (int) spec.samplingLong("raw-sample-max", 200000),
                (int) spec.samplingLong("reservoir-size", 65536),
                spec.samplingDouble("histogram-min-us", 10),
                spec.samplingDouble("histogram-max-us", 2000000),
                (int) spec.samplingLong("histogram-buckets", 4096),
                seed);
    }

    private RunResult instrumentReport(Fixture fixture, Spec.Workload workload,
                                       WorkloadProbe.Options options, WorkloadProbe.Result result) {
        Map<String, String> fields = new LinkedHashMap<>();
        WorkloadProbe.Counters counters = result.counters();
        double ticks = Math.max(1, counters.ticks);
        double seconds = ticks / spec.policyDouble("ticks-per-second", 20);
        double observers = Math.max(1, fixture.observers().size());
        String flags = String.join(" ", ManagementFactory.getRuntimeMXBean().getInputArguments());

        fields.put("host-profile", HARNESS_HOST);
        fields.put("os", System.getProperty("os.name", "unknown"));
        fields.put("kernel", System.getProperty("os.version", "unknown"));
        fields.put("jdk-version", System.getProperty("java.version", "unknown"));
        fields.put("jvm-flags", flags.isBlank() ? "(none)" : flags);
        fields.put("minecraft-version", RunResult.UNMEASURED);
        fields.put("fabric-version", RunResult.UNMEASURED);
        fields.put("vs-version", RunResult.UNMEASURED);
        fields.put("voidcraft-version", RunResult.UNMEASURED);
        fields.put("commit-sha", RunResult.UNMEASURED);
        fields.put("tier-id", fixture.tierId());
        fields.put("workload-id", workload.id());
        fields.put("fixture-id", fixture.fixtureId());
        fields.put("fixture-revision", fixture.revision());
        fields.put("fixture-checksum", fixture.digest());
        fields.put("fixture-seed", Long.toString(fixture.declaredSeed()));
        fields.put("warmup-ticks", Long.toString(options.warmupTicks()));
        fields.put("measure-ticks", Long.toString(options.measureTicks()));
        fields.put("profiler", "dev.voidcraft.verification.issue3.harness.WorkloadProbe");
        fields.put("raw-artifact", fixture.tierId() + "-" + workload.id() + ".samples.txt");
        fields.put("baseline-artifact", "none");
        fields.put("tick-mean-us", format(result.samples().meanNanos() / 1000.0));
        fields.put("tick-p50-us", format(result.samples().histogramPercentileNanos(50) / 1000.0));
        fields.put("tick-p95-us", format(result.samples().histogramPercentileNanos(95) / 1000.0));
        fields.put("tick-p99-us", format(result.samples().histogramPercentileNanos(99) / 1000.0));
        fields.put("tick-max-us", format(result.samples().maximumNanos() / 1000.0));
        fields.put("alloc-kib-tick", format(result.allocatedBytes() / 1024.0 / ticks));
        fields.put("alloc-kib-s", format(result.allocatedBytes() / 1024.0 / seconds));
        fields.put("alloc-source", result.allocationSource());
        fields.put("retained-mib", RunResult.UNMEASURED);
        fields.put("gc-p99-ms", RunResult.UNMEASURED);
        fields.put("gc-max-ms", RunResult.UNMEASURED);
        fields.put("gc-overhead-pct", RunResult.UNMEASURED);
        fields.put("queue-high-water", renderHighWater(result.queueHighWater()));
        fields.put("queue-coalesced", Long.toString(counters.streamCoalesced + counters.commandsCoalesced));
        fields.put("queue-dropped", Long.toString(counters.streamDropped));
        fields.put("queue-rejected", Long.toString(counters.streamRejected
                + counters.commandsRejected + counters.structureEventsRejected + counters.plansRejected));
        fields.put("deferred-work", Long.toString(counters.plansDeferred));
        fields.put("returned-obligations", Long.toString(counters.topologyObligationsReturned));
        // P5, P6 and P9 declare DEGRADE, but degradation is triggered by a phase
        // exceeding its wall budget and this model does not simulate solver time
        // against a phase budget. There is no honest number to put here, so there
        // is no number: an invented counter would be exactly the decorative code
        // ADR-0002 rejects.
        fields.put("degradation-events", RunResult.UNMEASURED);
        fields.put("physics-rejections", RunResult.UNMEASURED);
        fields.put("journal-dropped-facts", RunResult.UNMEASURED);
        fields.put("bytes-observer-mean-kib-s",
                format(counters.bytesDelivered / 1024.0 / seconds / observers));
        fields.put("bytes-observer-p95-kib-s", RunResult.UNMEASURED);
        fields.put("packets-observer-s", RunResult.UNMEASURED);
        fields.put("snapshot-bytes-kib", RunResult.UNMEASURED);
        fields.put("snapshot-seconds", RunResult.UNMEASURED);
        fields.put("resync-count", Long.toString(counters.resyncFlags));
        fields.put("save-bytes-kib", RunResult.UNMEASURED);
        fields.put("save-enqueue-p95-ms", RunResult.UNMEASURED);
        fields.put("load-ms", RunResult.UNMEASURED);
        fields.put("correctness-checksum", result.correctnessChecksum());
        fields.put("assertion-mode", "instrument");
        fields.put("notes", "harness feasibility run; no Minecraft, Fabric, or Valkyrien Skies runtime"
                + " was involved and no number here is a claim about Voidcraft's tick cost");
        return new RunResult(fields);
    }

    /** Fills the unmeasured fields with placeholder measurements so the gate scenarios can exercise them. */
    private static RunResult measuredReport(RunResult report) {
        RunResult filled = report;
        Map<String, String> replacements = new LinkedHashMap<>();
        replacements.put("minecraft-version", "1.20.1");
        replacements.put("fabric-version", "0.92.6+1.20.1");
        replacements.put("vs-version", "2.4.11");
        replacements.put("voidcraft-version", "0.0.0-planning");
        replacements.put("commit-sha", "0000000000000000000000000000000000000000");
        replacements.put("retained-mib", "128.000");
        replacements.put("gc-p99-ms", "8.000");
        replacements.put("gc-max-ms", "42.000");
        replacements.put("gc-overhead-pct", "1.500");
        replacements.put("degradation-events", "0");
        replacements.put("physics-rejections", "0");
        replacements.put("journal-dropped-facts", "0");
        replacements.put("bytes-observer-p95-kib-s", "48.000");
        replacements.put("packets-observer-s", "20.000");
        replacements.put("snapshot-bytes-kib", "640.000");
        replacements.put("snapshot-seconds", "4.000");
        replacements.put("save-bytes-kib", "1920.000");
        replacements.put("save-enqueue-p95-ms", "0.400");
        replacements.put("load-ms", "180.000");
        for (Map.Entry<String, String> entry : replacements.entrySet()) {
            filled = filled.with(entry.getKey(), entry.getValue());
        }
        return filled;
    }

    private static RunResult scaleTiming(RunResult report, double factor) {
        return report
                .with("tick-p50-us", format(report.number("tick-p50-us") * factor))
                .with("tick-p95-us", format(report.number("tick-p95-us") * factor))
                .with("tick-p99-us", format(report.number("tick-p99-us") * factor))
                .with("tick-mean-us", format(report.number("tick-mean-us") * factor));
    }

    private static String renderHighWater(Map<String, Long> highWater) {
        StringBuilder rendered = new StringBuilder();
        for (Map.Entry<String, Long> entry : highWater.entrySet()) {
            if (rendered.length() > 0) {
                rendered.append(',');
            }
            rendered.append(entry.getKey()).append(':').append(entry.getValue());
        }
        return rendered.length() == 0 ? "0" : rendered.toString();
    }

    private static String format(double value) {
        return String.format(Locale.ROOT, "%.3f", value);
    }
}
