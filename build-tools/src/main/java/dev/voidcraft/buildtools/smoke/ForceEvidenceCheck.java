package dev.voidcraft.buildtools.smoke;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;

/**
 * Judges the Issue #11 live force, torque, cadence, and backend-comparison evidence.
 *
 * <p>The scenario driver boots a dedicated server with the real adapter, joins two clients, has a
 * player assemble a real ship, and drives wrenches through {@code ShipPhysicsPort}. It writes
 * evidence; it does not decide whether the evidence shows what Issue #11 requires. That decision is
 * here, so the committed artefacts are re-judged by {@code ./gradlew build} on every CI run by a
 * tool with its own tests, instead of being trusted because a shell script printed PASS once.
 *
 * <p><b>Most of these checks exist to reject a run that passed by doing nothing.</b> A probe that
 * never applied a force, never changed the centre of mass, and never overflowed the result ring
 * would report zero failures. Each of those is a separate finding below.
 */
public final class ForceEvidenceCheck {

    public record Finding(String run, String code, String detail) {

        String render() {
            return run + ": " + code + (detail.isEmpty() ? "" : " — " + detail);
        }
    }

    static final Set<String> EXPECTED_BACKENDS = Set.of(
            "KRUNCH_CLASSIC", "KRUNCH_PHYSX", "KRUNCH_JOLT");

    static final Set<String> REQUIRED_EXPERIMENTS = Set.of(
            "cadence",
            "units",
            "translate-no-yaw",
            "off-center",
            "com-change",
            "sleep-wake",
            "invalid",
            "excessive",
            "overflow",
            "inertia",
            "timing",
            "diagnostic-force-at",
            "unload-absent",
            "split-absent");

    /** Physics ticks per server tick at 60 Hz physics / 20 Hz game. Tight enough that 40 Hz fails. */
    private static final double MIN_PHYS_PER_SERVER = 2.5;
    private static final double MAX_PHYS_PER_SERVER = 3.5;

    /** {@code physTick} delta in seconds. ADR-0005 and ADR-0011 measured exactly 1/60. */
    private static final double MIN_DELTA_SECONDS = 0.014;
    private static final double MAX_DELTA_SECONDS = 0.018;

    /**
     * Commanded force / implied force (from m a). A factor of two catches a units error
     * (newtons versus something 1000× off) without failing a run that still has gravity and
     * damping in the measurement.
     */
    private static final double MIN_UNITS_RATIO = 0.5;
    private static final double MAX_UNITS_RATIO = 2.0;

    /** rad/s. A translating ship that stays under this has not yawed in any playable sense. */
    private static final double MAX_TRANSLATE_YAW = 0.15;

    /** rad/s. An off-centre force that stays under this did not produce the torque we asked for. */
    private static final double MIN_OFF_CENTER_YAW = 0.05;

    /** metres. A centre-of-mass "change" smaller than this is noise, not a lever-arm test. */
    private static final double MIN_COM_SHIFT_METRES = 0.05;

    /** Relative |τ_after − τ_before| / max(|τ|, 1). Arithmetic identity is not a lever-arm test. */
    private static final double MIN_TORQUE_CHANGE_RATIO = 0.10;

    /** Newtons / kilograms. A units record with no commanded force or mass did not measure F=ma. */
    private static final double MIN_COMMANDED_FORCE_NEWTONS = 1.0;
    private static final double MIN_MASS_KG = 1.0;

    /** m/s. A through-CoM window that never moved cannot claim it did not yaw. */
    private static final double MIN_TRANSLATE_LINEAR = 1.0;

    /** Actuators composed in the timing experiment. */
    private static final double MIN_ACTUATORS = 64.0;

    private ForceEvidenceCheck() {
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

        Map<String, Integer> backendCounts = new LinkedHashMap<>();
        for (Path run : runs) {
            String backend = checkRun(run, findings);
            if (backend != null) {
                backendCounts.merge(backend, 1, Integer::sum);
            }
        }
        checkBackendMatrix(root.getFileName().toString(), backendCounts, findings);
        findings.sort(Comparator.comparing(Finding::run).thenComparing(Finding::code));
        return findings;
    }

    /**
     * @return the declared backend, or {@code null} if this run cannot contribute to the matrix
     */
    private static String checkRun(Path runDir, List<Finding> findings) throws IOException {
        String run = runDir.getFileName().toString();
        Map<String, String> environment = readEnvironment(runDir.resolve("run-environment.txt"));
        String backend = environment.get("physicsBackend");
        if (backend == null || backend.isBlank()) {
            findings.add(new Finding(run, "BACKEND_NOT_DECLARED",
                    "run-environment.txt has no physicsBackend="));
            backend = "";
        } else if (!EXPECTED_BACKENDS.contains(backend)) {
            findings.add(new Finding(run, "UNKNOWN_BACKEND",
                    "physicsBackend=" + backend + " is not one of " + EXPECTED_BACKENDS));
        }

        Path serverEvidence = runDir.resolve("evidence-server.jsonl");
        if (!Files.isRegularFile(serverEvidence)) {
            findings.add(new Finding(run, "NO_SERVER_EVIDENCE", "evidence-server.jsonl is missing"));
            return backend.isEmpty() ? null : backend;
        }
        List<Map<String, Object>> records = readRecords(serverEvidence, run, findings);
        if (records.isEmpty()) {
            boolean alreadyMalformed = findings.stream()
                    .anyMatch(finding -> finding.run().equals(run)
                            && "MALFORMED_EVIDENCE".equals(finding.code()));
            if (!alreadyMalformed) {
                findings.add(new Finding(run, "EMPTY_EVIDENCE",
                        "the server evidence file has no records"));
            }
            return backend.isEmpty() ? null : backend;
        }

        checkAdapterAttached(run, records, findings);
        checkShipBecameActive(run, records, findings);
        checkPhysicsTurned(run, records, findings);
        checkNoTickThrew(run, records, findings);
        checkCleanShutdown(run, records, findings);
        checkNoWriteFailures(run, records, findings);
        checkExperiments(run, records, findings);
        checkTwoClientObservation(runDir, run, findings);
        checkClientsDidNotCommandForce(runDir, run, findings);
        return backend.isEmpty() ? null : backend;
    }

    private static void checkBackendMatrix(
            String rootName, Map<String, Integer> backendCounts, List<Finding> findings) {
        for (String expected : EXPECTED_BACKENDS.stream().sorted().toList()) {
            int count = backendCounts.getOrDefault(expected, 0);
            if (count == 0) {
                findings.add(new Finding(rootName, "MISSING_BACKEND",
                        "no run declared physicsBackend=" + expected));
            } else if (count > 1) {
                findings.add(new Finding(rootName, "DUPLICATE_BACKEND",
                        count + " runs declared physicsBackend=" + expected));
            }
        }
    }

    private static void checkAdapterAttached(
            String run, List<Map<String, Object>> records, List<Finding> findings) {
        if (indicesOf(records, "adapter-attached").isEmpty()) {
            findings.add(new Finding(run, "ADAPTER_NEVER_ATTACHED",
                    "no adapter-attached record; the probe never built a VsShipAdapter"));
        }
    }

    private static void checkShipBecameActive(
            String run, List<Map<String, Object>> records, List<Finding> findings) {
        double maxActive = 0.0;
        for (Map<String, Object> record : records) {
            if ("status".equals(string(record, "event"))) {
                maxActive = Math.max(maxActive, number(record, "activeShips"));
            }
        }
        if (maxActive < 1.0) {
            findings.add(new Finding(run, "SHIP_NEVER_ACTIVE",
                    "no status record reports an ACTIVE ship"));
        }
    }

    private static void checkPhysicsTurned(
            String run, List<Map<String, Object>> records, List<Finding> findings) {
        double drained = 0.0;
        for (Map<String, Object> record : records) {
            if ("status".equals(string(record, "event"))) {
                drained = Math.max(drained, number(record, "physicsFramesDrained"));
            }
        }
        if (drained <= 0.0) {
            findings.add(new Finding(run, "PHYSICS_NEVER_TURNED",
                    "no status record reports a drained physics frame"));
        }
    }

    private static void checkNoTickThrew(
            String run, List<Map<String, Object>> records, List<Finding> findings) {
        for (Map<String, Object> record : records) {
            if ("tick-failed".equals(string(record, "event"))) {
                findings.add(new Finding(run, "TICK_THREW",
                        string(record, "exception") + ": " + string(record, "message")));
                return;
            }
        }
    }

    private static void checkCleanShutdown(
            String run, List<Map<String, Object>> records, List<Finding> findings) {
        if (indicesOf(records, "server-stopping").isEmpty()) {
            findings.add(new Finding(run, "NO_CLEAN_SHUTDOWN",
                    "no server-stopping record; the dedicated server never shut down cleanly"));
        }
    }

    private static void checkNoWriteFailures(
            String run, List<Map<String, Object>> records, List<Finding> findings) {
        for (Map<String, Object> record : records) {
            if (!"server-stopping".equals(string(record, "event"))) {
                continue;
            }
            double failures = number(record, "writeFailures");
            if (Double.isNaN(failures) || failures != 0.0) {
                findings.add(new Finding(run, "EVIDENCE_WRITE_FAILED",
                        Double.isNaN(failures)
                                ? "a server-stopping record does not report its evidence write failures"
                                : (int) failures + " evidence record(s) could not be written"));
            }
        }
    }

    private static void checkExperiments(
            String run, List<Map<String, Object>> records, List<Finding> findings) {
        Map<String, Map<String, Object>> byName = new LinkedHashMap<>();
        for (Map<String, Object> record : records) {
            if (!"experiment-result".equals(string(record, "event"))) {
                continue;
            }
            String name = string(record, "name");
            if (name != null) {
                byName.put(name, record);
            }
        }
        for (String required : REQUIRED_EXPERIMENTS.stream().sorted().toList()) {
            if (!byName.containsKey(required)) {
                findings.add(new Finding(run, "MISSING_EXPERIMENT",
                        "no experiment-result named " + required));
            }
        }
        checkCadence(run, byName.get("cadence"), findings);
        checkUnits(run, byName.get("units"), findings);
        checkTranslate(run, byName.get("translate-no-yaw"), findings);
        checkOffCenter(run, byName.get("off-center"), findings);
        checkComChange(run, byName.get("com-change"), findings);
        checkSleepWake(run, byName.get("sleep-wake"), findings);
        checkInvalid(run, byName.get("invalid"), findings);
        checkExcessive(run, byName.get("excessive"), findings);
        checkOverflow(run, byName.get("overflow"), findings);
        checkInertia(run, byName.get("inertia"), findings);
        checkTiming(run, byName.get("timing"), findings);
        checkDiagnostic(run, byName.get("diagnostic-force-at"), findings);
        checkAbsence(run, byName.get("unload-absent"), "unload-absent", findings);
        checkAbsence(run, byName.get("split-absent"), "split-absent", findings);
    }

    private static void checkCadence(String run, Map<String, Object> record, List<Finding> findings) {
        if (record == null) {
            return;
        }
        double phys = number(record, "physPerServerTick");
        double delta = number(record, "meanDeltaSeconds");
        if (phys < MIN_PHYS_PER_SERVER || phys > MAX_PHYS_PER_SERVER
                || delta < MIN_DELTA_SECONDS || delta > MAX_DELTA_SECONDS) {
            findings.add(new Finding(run, "CADENCE_OUT_OF_RANGE",
                    "physPerServerTick=" + phys + ", meanDeltaSeconds=" + delta));
        }
    }

    private static void checkUnits(String run, Map<String, Object> record, List<Finding> findings) {
        if (record == null) {
            return;
        }
        double commanded = number(record, "commandedForceNewtons");
        double mass = number(record, "massKg");
        double ratio = number(record, "ratio");
        if (Double.isNaN(commanded) || commanded < MIN_COMMANDED_FORCE_NEWTONS
                || Double.isNaN(mass) || mass < MIN_MASS_KG
                || Double.isNaN(ratio) || ratio < MIN_UNITS_RATIO || ratio > MAX_UNITS_RATIO) {
            findings.add(new Finding(run, "UNITS_INCONSISTENT",
                    "commandedForceNewtons=" + commanded + ", massKg=" + mass
                            + ", implied/commanded ratio=" + ratio));
        }
    }

    private static void checkTranslate(String run, Map<String, Object> record, List<Finding> findings) {
        if (record == null) {
            return;
        }
        double linear = number(record, "peakLinearSpeed");
        double growth = number(record, "angularGrowth");
        double signedDelta = number(record, "signedYawDelta");
        if (Double.isNaN(growth)) {
            growth = number(record, "peakAngularSpeed");
        }
        if (Double.isNaN(linear) || linear <= MIN_TRANSLATE_LINEAR) {
            findings.add(new Finding(run, "TRANSLATE_NO_MOTION",
                    "peakLinearSpeed=" + linear
                            + "; a through-CoM force that never moved the ship is not a yaw test"));
            return;
        }
        boolean yawed = growth > MAX_TRANSLATE_YAW
                || Double.isNaN(signedDelta)
                || Math.abs(signedDelta) > MAX_TRANSLATE_YAW;
        if (yawed) {
            findings.add(new Finding(run, "TRANSLATE_YAWED",
                    "angularGrowth=" + growth + " signedYawDelta=" + signedDelta
                            + " rad/s while translating at " + linear
                            + " m/s; a force through the centre of mass must not add yaw"));
        }
    }

    private static void checkOffCenter(String run, Map<String, Object> record, List<Finding> findings) {
        if (record == null) {
            return;
        }
        double expected = number(record, "expectedTorqueY");
        double angular = number(record, "peakAngularSpeed");
        double growth = number(record, "angularGrowth");
        double sign = number(record, "angularSign");
        boolean signAgrees = expected != 0.0
                && sign != 0.0
                && !Double.isNaN(expected)
                && !Double.isNaN(sign)
                && Math.signum(expected) == Math.signum(sign);
                boolean yawed = angular >= MIN_OFF_CENTER_YAW
                && !Double.isNaN(growth) && growth >= MIN_OFF_CENTER_YAW;
        if (!yawed || !signAgrees) {
            findings.add(new Finding(run, "OFF_CENTER_NO_TORQUE",
                    "peakAngularSpeed=" + angular + ", angularGrowth=" + growth
                            + ", angularSign=" + sign + ", expectedTorqueY=" + expected));
        }
    }

    private static void checkComChange(String run, Map<String, Object> record, List<Finding> findings) {
        if (record == null) {
            return;
        }
        double shift = number(record, "comShiftMetres");
        double before = number(record, "torqueBefore");
        double after = number(record, "torqueAfter");
        double peakAfter = number(record, "peakAngularAfter");
        double signAfter = number(record, "angularSignAfter");
        if (Double.isNaN(shift) || shift < MIN_COM_SHIFT_METRES) {
            findings.add(new Finding(run, "COM_DID_NOT_CHANGE",
                    "comShiftMetres=" + shift));
        }
        double scale = Math.max(1.0, Math.max(Math.abs(before), Math.abs(after)));
        boolean leverMoved = !Double.isNaN(before) && !Double.isNaN(after)
                && Math.abs(after - before) / scale >= MIN_TORQUE_CHANGE_RATIO;
        boolean liveYaw = !Double.isNaN(peakAfter) && peakAfter >= MIN_OFF_CENTER_YAW
                && !Double.isNaN(signAfter) && signAfter != 0.0
                && !Double.isNaN(after) && after != 0.0
                && Math.signum(signAfter) == Math.signum(after);
        if (!leverMoved || !liveYaw) {
            findings.add(new Finding(run, "COM_LEVER_UNCHANGED",
                    "torqueBefore=" + before + ", torqueAfter=" + after
                            + ", peakAngularAfter=" + peakAfter
                            + ", angularSignAfter=" + signAfter));
        }
    }

    private static void checkSleepWake(String run, Map<String, Object> record, List<Finding> findings) {
        if (record == null) {
            return;
        }
        boolean wasSleeping = bool(record, "wasSleeping");
        boolean woke = bool(record, "woke");
        if (woke && !wasSleeping) {
            findings.add(new Finding(run, "SLEEP_WAKE_INVENTED",
                    "woke=true while wasSleeping=false; never-slept is not a successful wake"));
        }
        if (wasSleeping && !woke) {
            findings.add(new Finding(run, "SLEEP_DID_NOT_WAKE",
                    "the ship was sleeping and a force did not wake it"));
        }
    }

    private static void checkInvalid(String run, Map<String, Object> record, List<Finding> findings) {
        if (record == null) {
            return;
        }
        if (!bool(record, "refused")) {
            findings.add(new Finding(run, "INVALID_NOT_REFUSED",
                    "a NaN/infinite wrench was not refused at construction"));
        }
    }

    private static void checkExcessive(String run, Map<String, Object> record, List<Finding> findings) {
        if (record == null) {
            return;
        }
        if (!bool(record, "kinematicsFinite")) {
            findings.add(new Finding(run, "EXCESSIVE_PRODUCED_NON_FINITE",
                    "an excessive finite force produced non-finite kinematics"));
        }
    }

    private static void checkOverflow(String run, Map<String, Object> record, List<Finding> findings) {
        if (record == null) {
            return;
        }
        double dropped = number(record, "dropped");
        if (Double.isNaN(dropped) || dropped <= 0.0) {
            findings.add(new Finding(run, "OVERFLOW_NOT_OBSERVED",
                    "the result ring dropped " + dropped + " frames; overflow was not exercised"));
        }
    }

    private static void checkInertia(String run, Map<String, Object> record, List<Finding> findings) {
        if (record == null) {
            return;
        }
        double trace = number(record, "trace");
        if (Double.isNaN(trace) || trace <= 0.0) {
            findings.add(new Finding(run, "INERTIA_NOT_RECORDED",
                    "inertia tensor trace was " + trace));
        }
    }

    private static void checkTiming(String run, Map<String, Object> record, List<Finding> findings) {
        if (record == null) {
            return;
        }
        double actuators = number(record, "actuatorCount");
        if (Double.isNaN(actuators) || actuators < MIN_ACTUATORS) {
            findings.add(new Finding(run, "TIMING_NOT_MEASURED",
                    "actuatorCount=" + actuators));
        }
    }

    private static void checkDiagnostic(String run, Map<String, Object> record, List<Finding> findings) {
        if (record == null) {
            return;
        }
        double diagnosticPeak = number(record, "diagnosticPeakAngular");
        double wrenchPeak = number(record, "wrenchPeakAngular");
        if (!peaksAgree(diagnosticPeak, wrenchPeak)) {
            findings.add(new Finding(run, "WRENCH_MAPPING_DISAGREES",
                    "diagnosticPeakAngular=" + diagnosticPeak
                            + ", wrenchPeakAngular=" + wrenchPeak
                            + "; the gate recomputes agreement and does not trust agreesWithWrench"));
        }
    }

    private static void checkAbsence(String run, Map<String, Object> record, String name, List<Finding> findings) {
        if (record == null) {
            return;
        }
        if (!bool(record, "documented")) {
            findings.add(new Finding(run, "ABSENCE_NOT_DOCUMENTED",
                    name + " is not a documented absence"));
        }
        if (bool(record, "unloaded") || bool(record, "split") || bool(record, "success")) {
            findings.add(new Finding(run, "ABSENCE_CLAIMED_SUCCESS",
                    name + " claimed an unload or split that ADR-0005 says does not happen"));
        }
    }

    private static void checkTwoClientObservation(Path runDir, String run, List<Finding> findings)
            throws IOException {
        for (String client : List.of("clientA", "clientB")) {
            Path file = runDir.resolve("evidence-" + client + ".jsonl");
            if (!Files.isRegularFile(file)) {
                findings.add(new Finding(run, "TWO_CLIENT_OBSERVATION_MISSING",
                        "evidence-" + client + ".jsonl is missing"));
                continue;
            }
            List<Map<String, Object>> records = readRecords(file, run, findings);
            boolean sawShip = false;
            for (Map<String, Object> record : records) {
                if ("client-ship-world".equals(string(record, "event"))
                        && number(record, "shipCount") >= 1.0) {
                    sawShip = true;
                }
            }
            if (!sawShip) {
                findings.add(new Finding(run, "TWO_CLIENT_OBSERVATION_MISSING",
                        client + " never recorded a client-ship-world with a ship"));
            }
        }
    }

    private static void checkClientsDidNotCommandForce(Path runDir, String run, List<Finding> findings)
            throws IOException {
        for (String client : List.of("clientA", "clientB")) {
            Path file = runDir.resolve("evidence-" + client + ".jsonl");
            if (!Files.isRegularFile(file)) {
                continue;
            }
            List<Map<String, Object>> records = readRecords(file, run, findings);
            for (Map<String, Object> record : records) {
                String event = string(record, "event");
                if ("experiment-result".equals(event) || "wrench".equals(event)
                        || "force-at".equals(event)) {
                    findings.add(new Finding(run, "CLIENT_SUPPLIED_FORCE",
                            client + " recorded " + event
                                    + "; clients may observe, they may not command force"));
                    return;
                }
            }
        }
    }

    private static Map<String, String> readEnvironment(Path file) throws IOException {
        Map<String, String> values = new LinkedHashMap<>();
        if (!Files.isRegularFile(file)) {
            return values;
        }
        for (String line : Files.readAllLines(file, StandardCharsets.UTF_8)) {
            int split = line.indexOf('=');
            if (split <= 0) {
                continue;
            }
            values.put(line.substring(0, split).trim(), line.substring(split + 1).trim());
        }
        return values;
    }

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

    private static List<Integer> indicesOf(List<Map<String, Object>> records, String event) {
        List<Integer> indices = new ArrayList<>();
        for (int index = 0; index < records.size(); index++) {
            if (event.equals(string(records.get(index), "event"))) {
                indices.add(index);
            }
        }
        return indices;
    }

    /**
     * Same rule as {@code ForceExperimentAnalysis.diagnosticAgrees}. Duplicated here because
     * build-tools must not depend on {@code voidcraft-model}.
     */
    private static boolean peaksAgree(double diagnosticPeak, double wrenchPeak) {
        if (!Double.isFinite(diagnosticPeak) || !Double.isFinite(wrenchPeak)) {
            return false;
        }
        if (Math.abs(diagnosticPeak) < MIN_OFF_CENTER_YAW
                || Math.abs(wrenchPeak) < MIN_OFF_CENTER_YAW) {
            return false;
        }
        if (Math.signum(diagnosticPeak) != Math.signum(wrenchPeak)) {
            return false;
        }
        double ratio = Math.abs(diagnosticPeak / wrenchPeak);
        return ratio >= MIN_UNITS_RATIO && ratio <= MAX_UNITS_RATIO;
    }

    private static String string(Map<String, Object> record, String key) {
        Object value = record.get(key);
        return value instanceof String text ? text : null;
    }

    private static double number(Map<String, Object> record, String key) {
        Object value = record.get(key);
        return value instanceof Double number ? number.doubleValue() : Double.NaN;
    }

    private static boolean bool(Map<String, Object> record, String key) {
        Object value = record.get(key);
        return value instanceof Boolean flag && flag.booleanValue();
    }

    public static void main(String[] args) {
        try {
            System.exit(run(args));
        } catch (IllegalArgumentException usage) {
            System.err.println("force-evidence-check: " + usage.getMessage());
            System.exit(2);
        } catch (Json.MalformedJsonException unreadable) {
            System.err.println("force-evidence-check: unreadable evidence: " + unreadable.getMessage());
            System.exit(2);
        } catch (IOException | UncheckedIOException failure) {
            System.err.println("force-evidence-check: I/O failure: " + failure);
            System.exit(2);
        }
    }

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
        report.add("# Issue #11 force/torque/backend evidence check");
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
            System.out.println(
                    "CLEAN: the committed Issue #11 force evidence satisfies every check.");
            return 0;
        }
        return 1;
    }
}
