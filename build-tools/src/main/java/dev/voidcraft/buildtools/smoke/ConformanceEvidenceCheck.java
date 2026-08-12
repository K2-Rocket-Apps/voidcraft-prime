package dev.voidcraft.buildtools.smoke;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;

/**
 * Judges the Issue #7 live adapter conformance evidence.
 *
 * <p>The scenario driver boots a dedicated server, joins a real client, has that client assemble a
 * real ship, and runs the shared contract suite against the live Valkyrien Skies adapter. It writes
 * evidence; it does not decide whether the evidence shows what Issue #7 requires. That decision is
 * here, so the committed artefacts are re-judged by {@code ./gradlew build} on every CI run by a
 * tool with its own tests, instead of being trusted because a shell script printed PASS once.
 *
 * <p><b>Most of these checks exist to reject a run that passed by doing nothing.</b> A suite whose
 * every row skipped would report zero failures; a server that never discovered a ship would report
 * zero failures; a physics bridge that never turned would report zero failures. Each of those is a
 * separate finding below, because "no failures" and "the contract was exercised" are different
 * claims and only the second one is worth committing.
 */
public final class ConformanceEvidenceCheck {

    public record Finding(String run, String code, String detail) {

        String render() {
            return run + ": " + code + (detail.isEmpty() ? "" : " — " + detail);
        }
    }

    /**
     * Every check {@code ShipApiConformance} declares, pinned by id.
     *
     * <p>A count alone was not enough, and the reason is worth stating. The committed evidence is a
     * recording of a run that happened once. If the suite later gains a check and loses another, the
     * count still matches and the old recording keeps passing this gate — so the live adapter would
     * be credited with a check it has never been run against. Pinning the ids means changing the
     * suite forces both this list and a fresh live run, which is the discipline the evidence is for.
     *
     * <p>This module compiles against the JDK alone and cannot import the suite, so the list is a
     * literal. {@code FakeAdapterConformanceTest} pins the same one on the other side; a drift
     * between them shows up here as {@code CHECK_RECORDS_INCOMPLETE} on the next run.
     */
    static final Set<String> EXPECTED_CHECK_IDS = Set.of(
            "discovery.active-set-contains-fixture",
            "discovery.active-set-is-unmodifiable",
            "discovery.resolve-returns-the-current-handle",
            "discovery.state-of-the-fixture-is-active",
            "discovery.unknown-key-is-ship-unknown",
            "discovery.unknown-key-state-is-ship-unknown",
            "staleness.superseded-handle-refused-by-state",
            "staleness.superseded-handle-refused-by-blocks",
            "staleness.future-handle-is-refused",
            "staleness.drain-with-a-stale-handle-delivers-nothing",
            "transform.frame-is-available",
            "transform.scale-is-exactly-one",
            "transform.model-world-round-trip-is-within-tolerance",
            "transform.a-point-and-a-vector-transform-differently",
            "transform.body-offset-round-trips-through-the-frame",
            "transform.frame-dimension-is-the-fixture-dimension",
            "kinematics.snapshot-is-available-or-explicitly-unavailable",
            "kinematics.mass-is-positive-and-finite",
            "kinematics.frame-matches-frame-of",
            "kinematics.carries-both-clocks",
            "kinematics.velocities-are-finite",
            "blocks.max-sample-region-is-declared-and-positive",
            "blocks.extent-contains-the-occupied-cell",
            "blocks.the-occupied-cell-samples-as-solid",
            "blocks.a-vacant-cell-samples-as-not-solid",
            "blocks.sample-region-returns-one-sample-per-cell",
            "blocks.sample-region-is-unmodifiable",
            "blocks.an-oversized-region-is-request-too-large",
            "locator.finds-the-ship-from-an-occupied-cell",
            "locator.a-claim-is-not-occupancy",
            "locator.another-dimension-finds-nothing",
            "locator.max-intersection-edge-is-declared-and-positive",
            "locator.an-oversized-box-is-request-too-large",
            "locator.a-box-around-the-ship-finds-it",
            "physics.publish-accepts-an-advancing-frame",
            "physics.publish-refuses-a-non-advancing-frame",
            "physics.publish-refuses-a-frame-for-another-ship",
            "physics.draining-reports-a-bounded-summary",
            "proximity.a-stationed-actor-is-within-range",
            "proximity.a-distant-station-is-out-of-range",
            "proximity.an-absent-actor-is-not-present",
            "lifecycle.a-listener-can-be-registered",
            "lifecycle.refusals-agree-across-ports",
            "scale.a-scaled-ship-is-refused-by-frame-of",
            "scale.a-scaled-ship-is-refused-by-kinematics-of");

    private static final int EXPECTED_CHECKS = EXPECTED_CHECK_IDS.size();

    /**
     * The rows a live run may legitimately skip, and nothing else.
     *
     * <p>Valkyrien Skies has no API to produce a ship at a scale other than one on demand, so
     * ADR-0006 D3's refusal cannot be exercised against the live adapter at all. It is executed
     * against the fake on every build, which is what stops it being enforced by nobody — but this
     * list is exactly two rows long and neither is a row a broken adapter could cause to skip.
     *
     * <p><b>The absent-actor row used to be here, and its stated reason was false.</b> It claimed a
     * run cannot name an actor who is not aboard; the run has two clients and the driver parks the
     * second eight blocks off the ship, which is precisely that actor. The harness was passing null
     * by choice. A reviewer found it, the harness now passes the second player, and the row runs.
     * That is the difference between a skip that records a real limitation and one that records an
     * absent fixture.
     *
     * <p>Anything else skipping is a finding. A skip is how a check disappears without failing.
     */
    private static final Set<String> ALLOWED_SKIPS = Set.of(
            "scale.a-scaled-ship-is-refused-by-frame-of",
            "scale.a-scaled-ship-is-refused-by-kinematics-of");

    private ConformanceEvidenceCheck() {
    }

    public static List<Finding> check(Path root) throws IOException {
        List<Finding> findings = new ArrayList<>();
        if (!Files.isDirectory(root)) {
            findings.add(new Finding(root.toString(), "NO_RUNS", "evidence root does not exist"));
            return findings;
        }
        List<Path> runs;
        try (Stream<Path> children = Files.list(root)) {
            runs = children.filter(Files::isDirectory)
                    .filter(candidate -> Files.isRegularFile(candidate.resolve("run-environment.txt")))
                    .sorted()
                    .toList();
        }
        if (runs.isEmpty()) {
            findings.add(new Finding(root.toString(), "NO_RUNS",
                    "no subdirectory contains run-environment.txt"));
            return findings;
        }
        for (Path run : runs) {
            checkRun(run, findings);
        }
        findings.sort(Comparator.comparing(Finding::run).thenComparing(Finding::code));
        return findings;
    }

    private static void checkRun(Path runDir, List<Finding> findings) throws IOException {
        String run = runDir.getFileName().toString();
        Path serverEvidence = runDir.resolve("evidence-server.jsonl");
        if (!Files.isRegularFile(serverEvidence)) {
            findings.add(new Finding(run, "NO_SERVER_EVIDENCE", "evidence-server.jsonl is missing"));
            return;
        }
        List<Map<String, Object>> records = readRecords(serverEvidence, run, findings);
        if (records.isEmpty()) {
            findings.add(new Finding(run, "EMPTY_EVIDENCE", "the server evidence file has no records"));
            return;
        }

        checkAdapterAttached(run, records, findings);
        checkShipBecameActive(run, records, findings);
        checkReport(run, records, findings);
        checkIndividualChecks(run, records, findings);
        checkNoTickThrew(run, records, findings);
        checkCleanShutdown(run, records, findings);
        checkBaseline(run, records, findings);
        checkTwoClientObservation(runDir, run, findings);
        checkAgainstGroundTruth(runDir, run, records, findings);
    }

    /**
     * Compares what the adapter reported against what the driver actually built.
     *
     * <p>Everything else here asks whether the adapter's answers agree with each other. This is the
     * only check that asks whether they are <b>right</b>. The scenario builds a 7x7 plate and cuts
     * one corner out of it, so it knows there are 49 cells in the extent and 48 blocks in them; it
     * writes both into {@code run-environment.txt} and this compares them. Without it, an adapter
     * whose block ports were consistently wrong — off by a row, or reporting the claim instead of
     * the ship — would satisfy every other check in this file.
     *
     * <p>A run whose environment file states no expectation is not failed for it: older runs predate
     * the convention. A run that states one and disagrees with it is.
     */
    private static void checkAgainstGroundTruth(Path runDir,
                                                String run,
                                                List<Map<String, Object>> records,
                                                List<Finding> findings) throws IOException {
        Path environment = runDir.resolve("run-environment.txt");
        if (!Files.isRegularFile(environment)) {
            return;
        }
        String text = Files.readString(environment, StandardCharsets.UTF_8);
        if (text.isBlank()) {
            findings.add(new Finding(run, "EMPTY_RUN_ENVIRONMENT",
                    "run-environment.txt is empty, so it records nothing about the run it marks"));
            return;
        }
        for (String line : text.split("\n")) {
            String trimmed = line.trim();
            if (trimmed.startsWith("tickFailures=") && !trimmed.equals("tickFailures=0")) {
                findings.add(new Finding(run, "TICK_THREW",
                        "the driver recorded " + trimmed.substring("tickFailures=".length())
                                + " ticks that threw"));
            }
        }

        Map<String, Object> report = lastReport(records);
        if (report == null) {
            return;
        }
        expect(text, "expectedExtentCells", number(report, "extentCells"),
                "extentOf", run, findings);
        expect(text, "expectedSolidCells", number(report, "solidCellsSeen"),
                "the index build", run, findings);
    }

    private static void expect(String environment,
                               String key,
                               double reported,
                               String what,
                               String run,
                               List<Finding> findings) {
        for (String line : environment.split("\n")) {
            String trimmed = line.trim();
            if (!trimmed.startsWith(key + "=")) {
                continue;
            }
            try {
                double expected = Double.parseDouble(trimmed.substring(key.length() + 1));
                if (Double.isNaN(reported) || reported != expected) {
                    findings.add(new Finding(run, "GROUND_TRUTH_MISMATCH",
                            what + " reported " + render(reported) + " where the scenario built "
                                    + render(expected)));
                }
            } catch (NumberFormatException malformed) {
                findings.add(new Finding(run, "MALFORMED_RUN_ENVIRONMENT",
                        key + " is not a number: " + trimmed));
            }
            return;
        }
    }

    private static void compare(String run,
                                String field,
                                double reported,
                                int rows,
                                List<Finding> findings) {
        if (Double.isNaN(reported) || reported != rows) {
            findings.add(new Finding(run, "REPORT_DISAGREES_WITH_ROWS",
                    "the report says " + render(reported) + " " + field + " but the evidence carries "
                            + rows + " " + field.toUpperCase(java.util.Locale.ROOT) + " rows"));
        }
    }

    private static Map<String, Object> lastReport(List<Map<String, Object>> records) {
        Map<String, Object> last = null;
        for (Map<String, Object> record : records) {
            if ("conformance-report".equals(string(record, "event"))) {
                last = record;
            }
        }
        return last;
    }

    /** Operations Issue #7 requires an allocation and latency baseline for. */
    private static final Set<String> BASELINE_OPERATIONS =
            Set.of("frameOf", "kinematicsOf", "sample", "extentOf", "sampleRegion");

    /**
     * Issue #7 asks for an "allocation/profiling baseline for snapshots and query batches".
     *
     * <p>This requires the baseline to <b>exist</b> and to cover every operation. It deliberately
     * does not gate a number: ADR-0003 owns the budgets and records that no reference server is
     * registered, so a figure from one four-vCPU cloud host is a starting point rather than a
     * threshold. Asserting a threshold nobody has calibrated would be a gate that fails on a busy
     * machine and passes on a fast one, which teaches a reader to ignore it.
     */
    private static void checkBaseline(String run,
                                      List<Map<String, Object>> records,
                                      List<Finding> findings) {
        Set<String> measured = new LinkedHashSet<>();
        for (Map<String, Object> record : records) {
            if ("baseline".equals(string(record, "event"))) {
                String operation = string(record, "operation");
                double bytes = number(record, "bytesPerCall");
                double nanos = number(record, "nanosPerCall");
                if (operation == null || Double.isNaN(bytes) || Double.isNaN(nanos)) {
                    findings.add(new Finding(run, "MALFORMED_BASELINE",
                            "a baseline record is missing its operation or its measurements"));
                    continue;
                }
                measured.add(operation);
            }
        }
        List<String> missing = BASELINE_OPERATIONS.stream()
                .filter(operation -> !measured.contains(operation))
                .sorted()
                .toList();
        if (!missing.isEmpty()) {
            findings.add(new Finding(run, "BASELINE_INCOMPLETE",
                    "no allocation baseline for " + String.join(", ", missing)));
        }
    }

    /**
     * Issue #7 asks for two-client observation.
     *
     * <p>What it establishes is narrow: two independent clients, connected at the same moment to a
     * server whose ship is being driven through the adapter, both see that ship. It says nothing
     * about replication, which is Issue #49's. Requiring <b>both</b> files and a non-zero ship count
     * in each is what stops a one-client run being committed as a two-client one.
     */
    private static void checkTwoClientObservation(Path runDir, String run, List<Finding> findings)
            throws IOException {
        List<String> silent = new ArrayList<>();
        for (String client : List.of("clientA", "clientB")) {
            Path file = runDir.resolve("evidence-" + client + ".jsonl");
            if (!Files.isRegularFile(file)) {
                silent.add(client + " (no evidence file)");
                continue;
            }
            boolean sawShip = false;
            for (Map<String, Object> record : readRecords(file, run, findings)) {
                if ("client-ship-world".equals(string(record, "event"))
                        && number(record, "shipCount") >= 1.0) {
                    sawShip = true;
                }
            }
            if (!sawShip) {
                silent.add(client + " (never reported a ship)");
            }
        }
        if (!silent.isEmpty()) {
            findings.add(new Finding(run, "TWO_CLIENT_OBSERVATION_MISSING",
                    String.join(", ", silent)));
        }
    }

    private static void checkAdapterAttached(String run,
                                             List<Map<String, Object>> records,
                                             List<Finding> findings) {
        if (records.stream().noneMatch(record -> "adapter-attached".equals(string(record, "event")))) {
            findings.add(new Finding(run, "ADAPTER_NEVER_ATTACHED",
                    "no adapter-attached record; the probe never built a VsShipAdapter"));
        }
    }

    /**
     * A ship has to have been discovered, or every port answered about nothing.
     *
     * <p>This is the check that separates "the suite passed" from "the suite ran". Without it a run
     * against an empty world would report a clean report full of refusals and look identical to a
     * successful one.
     */
    private static void checkShipBecameActive(String run,
                                              List<Map<String, Object>> records,
                                              List<Finding> findings) {
        double best = 0.0;
        for (Map<String, Object> record : records) {
            if ("status".equals(string(record, "event"))) {
                double active = number(record, "activeShips");
                if (!Double.isNaN(active)) {
                    best = Math.max(best, active);
                }
            }
        }
        if (best < 1.0) {
            findings.add(new Finding(run, "SHIP_NEVER_ACTIVE",
                    "no status record reports an ACTIVE ship, so the adapter never discovered one"));
        }
    }

    private static void checkReport(String run,
                                    List<Map<String, Object>> records,
                                    List<Finding> findings) {
        List<Map<String, Object>> reports = records.stream()
                .filter(record -> "conformance-report".equals(string(record, "event")))
                .toList();
        if (reports.isEmpty()) {
            findings.add(new Finding(run, "NO_CONFORMANCE_REPORT",
                    "the suite never ran against the live adapter"));
            return;
        }
        Map<String, Object> report = reports.get(reports.size() - 1);

        String backend = string(report, "backend");
        if (!"valkyrien-skies".equals(backend)) {
            findings.add(new Finding(run, "WRONG_BACKEND",
                    "the report names backend '" + backend + "' rather than valkyrien-skies"));
        }
        double failed = number(report, "failed");
        if (Double.isNaN(failed) || failed != 0.0) {
            findings.add(new Finding(run, "CONTRACT_FAILED",
                    "the live adapter failed " + render(failed) + " contract checks"));
        }
        double checks = number(report, "checks");
        if (Double.isNaN(checks) || checks != EXPECTED_CHECKS) {
            findings.add(new Finding(run, "CHECK_COUNT_CHANGED",
                    "the run executed " + render(checks) + " checks; the suite declares "
                            + EXPECTED_CHECKS));
        }

        // Anti-vacuity. Each of these would be zero in a run that produced a clean report having
        // exercised nothing at all.
        double drained = number(report, "physicsFramesDrained");
        if (Double.isNaN(drained) || drained <= 0.0) {
            findings.add(new Finding(run, "PHYSICS_NEVER_TURNED",
                    "no physics result frame ever crossed the bridge, so the physics half of the"
                            + " adapter was not exercised"));
        }
        double batches = number(report, "indexBatches");
        if (Double.isNaN(batches) || batches < 1.0) {
            findings.add(new Finding(run, "INDEX_BUILD_DID_NOTHING",
                    "the bounded index build issued no sampleRegion batches"));
        }
        double solid = number(report, "solidCellsSeen");
        if (Double.isNaN(solid) || solid <= 0.0) {
            findings.add(new Finding(run, "NO_SOLID_CELLS",
                    "the index build walked the ship's extent and found no block in it"));
        }
        // Cross-field coherence. A reviewer hand-wrote 54 JSON lines that this gate accepted — no
        // server, no ship, no Minecraft — carrying a report that claimed passed=0 skipped=45 beside
        // 42 PASSED rows. Every field was individually plausible and no two of them agreed.
        double passed = number(report, "passed");
        double skipped = number(report, "skipped");
        if (Double.isNaN(passed) || Double.isNaN(skipped)) {
            findings.add(new Finding(run, "MALFORMED_REPORT",
                    "the report does not state how many checks passed and skipped"));
        } else if (passed + failed + skipped != checks) {
            findings.add(new Finding(run, "REPORT_DOES_NOT_ADD_UP",
                    render(passed) + " passed + " + render(failed) + " failed + " + render(skipped)
                            + " skipped is not " + render(checks) + " checks"));
        }

        double extentCells = number(report, "extentCells");
        if (Double.isNaN(extentCells)) {
            // Only an upper bound used to be tested, so omitting the field entirely passed.
            findings.add(new Finding(run, "MALFORMED_REPORT",
                    "the report does not state the extent it walked"));
        } else if (extentCells > 100_000_000.0) {
            // ADR-0007 D4: extentOf returns the ship's own voxel bound, not its chunk claim. A
            // claim-sized extent is about 6.4e9 cells and would make an index build unbounded in
            // everything but name.
            findings.add(new Finding(run, "EXTENT_NOT_PROPORTIONAL",
                    "extentOf reported " + render(extentCells) + " cells, which is a chunk claim"
                            + " rather than a ship"));
        }
    }

    private static void checkIndividualChecks(String run,
                                              List<Map<String, Object>> records,
                                              List<Finding> findings) {
        Set<String> seen = new LinkedHashSet<>();
        int passedRows = 0;
        int failedRows = 0;
        int skippedRows = 0;
        for (Map<String, Object> record : records) {
            if (!"conformance-check".equals(string(record, "event"))) {
                continue;
            }
            String id = string(record, "id");
            String outcome = string(record, "outcome");
            if (id == null || outcome == null) {
                findings.add(new Finding(run, "MALFORMED_CHECK_RECORD",
                        "a conformance-check record has no id or no outcome"));
                continue;
            }
            seen.add(id);
            if ("FAILED".equals(outcome)) {
                failedRows++;
                findings.add(new Finding(run, "CHECK_FAILED",
                        id + " — " + string(record, "detail")));
            } else if ("SKIPPED".equals(outcome)) {
                skippedRows++;
                if (!ALLOWED_SKIPS.contains(id)) {
                    findings.add(new Finding(run, "UNEXPECTED_SKIP",
                            id + " — " + string(record, "detail")));
                }
            } else if ("PASSED".equals(outcome)) {
                passedRows++;
            }
        }

        // The summary must agree with the rows it summarises. A reviewer hand-wrote evidence this
        // gate accepted in which the report claimed passed=0 and skipped=45 while 42 PASSED rows sat
        // beneath it — the totals added up, and nothing compared them to what actually happened.
        Map<String, Object> report = lastReport(records);
        if (report != null) {
            compare(run, "passed", number(report, "passed"), passedRows, findings);
            compare(run, "failed", number(report, "failed"), failedRows, findings);
            compare(run, "skipped", number(report, "skipped"), skippedRows, findings);
        }
        List<String> missing = EXPECTED_CHECK_IDS.stream()
                .filter(id -> !seen.contains(id))
                .sorted()
                .toList();
        List<String> unknown = seen.stream()
                .filter(id -> !EXPECTED_CHECK_IDS.contains(id))
                .sorted()
                .toList();
        if (!missing.isEmpty() || !unknown.isEmpty()) {
            // Named rather than counted: "the evidence has 45 rows" is satisfied by any 45 rows,
            // including a recording made before the suite changed.
            StringBuilder detail = new StringBuilder();
            if (!missing.isEmpty()) {
                detail.append("never run: ").append(String.join(", ", missing));
            }
            if (!unknown.isEmpty()) {
                if (detail.length() > 0) {
                    detail.append("; ");
                }
                detail.append("not declared by the suite: ").append(String.join(", ", unknown));
            }
            findings.add(new Finding(run, "CHECK_RECORDS_INCOMPLETE", detail.toString()));
        }
    }

    private static void checkNoTickThrew(String run,
                                         List<Map<String, Object>> records,
                                         List<Finding> findings) {
        for (Map<String, Object> record : records) {
            if ("tick-failed".equals(string(record, "event"))) {
                findings.add(new Finding(run, "TICK_THREW",
                        string(record, "exception") + ": " + string(record, "message")));
                return;
            }
        }
    }

    private static void checkCleanShutdown(String run,
                                           List<Map<String, Object>> records,
                                           List<Finding> findings) {
        Map<String, Object> stopping = null;
        for (Map<String, Object> record : records) {
            if ("server-stopping".equals(string(record, "event"))) {
                stopping = record;
            }
        }
        if (stopping == null) {
            findings.add(new Finding(run, "NO_CLEAN_SHUTDOWN",
                    "the server never recorded that it was stopping"));
            return;
        }
        double writeFailures = number(stopping, "writeFailures");
        if (Double.isNaN(writeFailures) || writeFailures != 0.0) {
            // Losing evidence silently would turn a failed experiment into a passing one.
            findings.add(new Finding(run, "EVIDENCE_WRITE_FAILED",
                    render(writeFailures) + " evidence records could not be written"));
        }
        double ticks = number(stopping, "ticks");
        if (Double.isNaN(ticks) || ticks < 100.0) {
            findings.add(new Finding(run, "SERVER_BARELY_RAN",
                    "the server ran " + render(ticks) + " ticks, which is too few for the fixture"
                            + " to have been built, assembled, and measured"));
        }
    }

    // -----------------------------------------------------------------------

    private static List<Map<String, Object>> readRecords(Path file, String run, List<Finding> findings)
            throws IOException {
        List<Map<String, Object>> records = new ArrayList<>();
        int lineNumber = 0;
        for (String line : Files.readAllLines(file, StandardCharsets.UTF_8)) {
            lineNumber++;
            String trimmed = line.trim();
            if (trimmed.isEmpty()) {
                continue;
            }
            try {
                records.add(Json.parseObject(trimmed));
            } catch (Json.MalformedJsonException malformed) {
                findings.add(new Finding(run, "MALFORMED_EVIDENCE",
                        file.getFileName() + ":" + lineNumber + " — " + malformed.getMessage()));
            }
        }
        return records;
    }

    private static String string(Map<String, Object> record, String key) {
        Object value = record.get(key);
        return value instanceof String text ? text : null;
    }

    private static double number(Map<String, Object> record, String key) {
        Object value = record.get(key);
        return value instanceof Double number ? number.doubleValue() : Double.NaN;
    }

    private static String render(double value) {
        if (Double.isNaN(value)) {
            return "an unreadable number of";
        }
        return value == Math.rint(value) ? String.valueOf((long) value) : String.valueOf(value);
    }

    // -----------------------------------------------------------------------

    public static void main(String[] args) {
        try {
            System.exit(run(args));
        } catch (IllegalArgumentException usage) {
            System.err.println("conformance-evidence-check: " + usage.getMessage());
            System.exit(2);
        } catch (Json.MalformedJsonException unreadable) {
            System.err.println("conformance-evidence-check: unreadable evidence: "
                    + unreadable.getMessage());
            System.exit(2);
        } catch (IOException | UncheckedIOException failure) {
            System.err.println("conformance-evidence-check: I/O failure: " + failure);
            System.exit(2);
        }
    }

    /** Package-private so the exit codes and report the build depends on are tested. */
    static int run(String[] args) throws IOException {
        Path root = null;
        Path reportFile = null;
        for (int index = 0; index < args.length; index += 2) {
            if (index + 1 >= args.length) {
                throw new IllegalArgumentException("option " + args[index] + " requires a value");
            }
            String value = args[index + 1];
            switch (args[index]) {
                case "--root" -> root = Path.of(value);
                case "--report" -> reportFile = Path.of(value);
                default -> throw new IllegalArgumentException("unknown option " + args[index]);
            }
        }
        if (root == null) {
            throw new IllegalArgumentException("missing required option --root");
        }

        List<Finding> findings = check(root);

        List<String> report = new ArrayList<>();
        report.add("# Issue #7 adapter conformance evidence check");
        report.add("root: " + root);
        report.add("findings: " + findings.size());
        report.add("");
        findings.forEach(finding -> report.add(finding.render()));
        while (!report.isEmpty() && report.get(report.size() - 1).isEmpty()) {
            report.remove(report.size() - 1);
        }
        String rendered = String.join(System.lineSeparator(), report) + System.lineSeparator();
        System.out.print(rendered);
        if (reportFile != null) {
            if (reportFile.getParent() != null) {
                Files.createDirectories(reportFile.getParent());
            }
            Files.writeString(reportFile, rendered, StandardCharsets.UTF_8);
        }

        if (findings.isEmpty()) {
            System.out.println("CLEAN: the committed Issue #7 live adapter evidence satisfies every check.");
            return 0;
        }
        return 1;
    }
}
