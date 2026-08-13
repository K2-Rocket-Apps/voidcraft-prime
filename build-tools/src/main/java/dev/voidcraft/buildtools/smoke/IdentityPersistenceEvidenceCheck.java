package dev.voidcraft.buildtools.smoke;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

/**
 * Judges the Issue #8 ship identity restart evidence.
 *
 * <p>The scenario driver boots a dedicated server, has a real client assemble a real ship, records
 * the {@code ShipKey} the adapter minted for it, stops the server, restarts it against the same world
 * save, and records the {@code ShipKey} the adapter resolves the second time. It writes evidence; it
 * does not decide whether the evidence shows what Issue #8 requires. That decision is here, so the
 * committed artefacts are re-judged by {@code ./gradlew build} on every CI run by a tool with its own
 * tests, instead of being trusted because a shell script printed a message once.
 *
 * <p><b>The one fact this whole file exists to check</b> is {@code IDENTITY_NOT_STABLE_ACROSS_RESTART}:
 * that the {@code ShipKey} reported before the restart equals the one reported after it. Every other
 * check exists to reject a run that could report that fact vacuously — a run where the adapter never
 * attached, never found a ship, never actually restarted, or never stopped cleanly (so Issue #8's
 * synchronous shutdown flush never ran) would otherwise satisfy the one that matters by having nothing
 * to disagree about.
 */
public final class IdentityPersistenceEvidenceCheck {

    public record Finding(String run, String code, String detail) {

        String render() {
            return run + ": " + code + (detail.isEmpty() ? "" : " — " + detail);
        }
    }

    private IdentityPersistenceEvidenceCheck() {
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

        List<Integer> attaches = indicesOf(records, "adapter-attached");
        if (attaches.isEmpty()) {
            findings.add(new Finding(run, "ADAPTER_NEVER_ATTACHED",
                    "no adapter-attached record; the probe never built a VsShipAdapter"));
            return;
        }
        if (attaches.size() < 2) {
            findings.add(new Finding(run, "NO_RESTART",
                    "the adapter attached " + attaches.size()
                            + " time(s); the scenario requires a stop and a restart"));
            return;
        }
        int firstAttach = attaches.get(0);
        int lastAttach = attaches.get(attaches.size() - 1);

        int stopping = lastIndexBetween(records, "server-stopping", firstAttach, lastAttach);
        if (stopping < 0) {
            findings.add(new Finding(run, "NO_CLEAN_SHUTDOWN",
                    "no server-stopping record falls between the first and the last adapter-attached"
                            + " record, so Issue #8's synchronous shutdown flush cannot have run"));
            return;
        }

        checkNoTickThrew(run, records, findings);
        checkNoWriteFailures(run, records, findings);

        Long beforeKey = lastStableSingleShipKey(run, records, 0, stopping, "SHIP_NEVER_ACTIVE_BEFORE_RESTART",
                findings);
        Long afterKey = lastStableSingleShipKey(run, records, lastAttach, records.size(),
                "SHIP_NEVER_ACTIVE_AFTER_RESTART", findings);

        if (beforeKey != null && afterKey != null && !beforeKey.equals(afterKey)) {
            findings.add(new Finding(run, "IDENTITY_NOT_STABLE_ACROSS_RESTART",
                    "the ShipKey before the restart was " + beforeKey + "; after the restart it was "
                            + afterKey));
        }
    }

    /**
     * The {@code ShipKey} every {@code identity-status} record in {@code [from, to)} that reports
     * exactly one active ship agrees on, or {@code null} (with a finding recorded) if none does.
     *
     * <p>Every qualifying record in the window is checked, not just the last — a stale check that
     * only looked at the final observation would report zero findings for a run where the resolved
     * key flickered mid-phase (a fresh mint immediately corrected to the stored key, say) and then
     * happened to end on the right value, which is exactly the kind of transient failure a "did
     * identity stay stable" gate exists to catch. Also records {@code MULTIPLE_ACTIVE_SHIPS} for any
     * status record in range reporting more than one, and {@code MALFORMED_STATUS} for one that
     * claims one active ship but carries no key — both would otherwise let a broken fixture pass
     * silently or make this method return a value that does not mean what it claims to.
     */
    private static Long lastStableSingleShipKey(String run, List<Map<String, Object>> records,
            int from, int to, String neverActiveCode, List<Finding> findings) {
        java.util.LinkedHashSet<Long> observed = new java.util.LinkedHashSet<>();
        boolean anyStatus = false;
        for (int index = from; index < to; index++) {
            Map<String, Object> record = records.get(index);
            if (!"identity-status".equals(string(record, "event"))) {
                continue;
            }
            anyStatus = true;
            double count = number(record, "activeShipCount");
            if (count > 1.0) {
                findings.add(new Finding(run, "MULTIPLE_ACTIVE_SHIPS",
                        "a status record reports " + (int) count + " active ships; this scenario"
                                + " assembles exactly one"));
                continue;
            }
            if (count != 1.0) {
                continue;
            }
            List<Object> keys = listOf(record.get("shipKeys"));
            if (keys.isEmpty() || !(keys.get(0) instanceof Double keyValue)) {
                findings.add(new Finding(run, "MALFORMED_STATUS",
                        "a status record claims one active ship but carries no readable ShipKey"));
                continue;
            }
            observed.add(keyValue.longValue());
        }
        if (!anyStatus || observed.isEmpty()) {
            findings.add(new Finding(run, neverActiveCode,
                    "no identity-status record in this phase reports exactly one active ship with a"
                            + " readable ShipKey"));
            return null;
        }
        if (observed.size() > 1) {
            findings.add(new Finding(run, "SHIP_KEY_CHANGED_WITHIN_PHASE",
                    "this phase's own status records do not agree with each other: observed " + observed));
        }
        return observed.iterator().next();
    }

    /**
     * Every {@code server-stopping} record must report zero evidence write failures, and must report
     * the field at all. A run that silently lost part of its own evidence — disk pressure, a
     * permission hiccup — would otherwise look identical to a clean one; a missing field is treated
     * the same as a non-zero count rather than assumed to mean zero, since {@code Evidence.record}
     * always writes it when it writes the event at all.
     */
    private static void checkNoWriteFailures(String run, List<Map<String, Object>> records, List<Finding> findings) {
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

    private static void checkNoTickThrew(String run, List<Map<String, Object>> records, List<Finding> findings) {
        for (Map<String, Object> record : records) {
            if ("tick-failed".equals(string(record, "event"))) {
                findings.add(new Finding(run, "TICK_THREW",
                        string(record, "exception") + ": " + string(record, "message")));
                return;
            }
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

    private static List<Integer> indicesOf(List<Map<String, Object>> records, String event) {
        List<Integer> indices = new ArrayList<>();
        for (int index = 0; index < records.size(); index++) {
            if (event.equals(string(records.get(index), "event"))) {
                indices.add(index);
            }
        }
        return indices;
    }

    private static int lastIndexBetween(List<Map<String, Object>> records, String event, int from, int to) {
        int found = -1;
        for (int index = from; index < to && index < records.size(); index++) {
            if (event.equals(string(records.get(index), "event"))) {
                found = index;
            }
        }
        return found;
    }

    private static List<Object> listOf(Object value) {
        if (value instanceof List<?> list) {
            @SuppressWarnings("unchecked")
            List<Object> typed = (List<Object>) list;
            return typed;
        }
        return List.of();
    }

    private static String string(Map<String, Object> record, String key) {
        Object value = record.get(key);
        return value instanceof String text ? text : null;
    }

    private static double number(Map<String, Object> record, String key) {
        Object value = record.get(key);
        return value instanceof Double number ? number.doubleValue() : Double.NaN;
    }

    // -----------------------------------------------------------------------

    public static void main(String[] args) {
        try {
            System.exit(run(args));
        } catch (IllegalArgumentException usage) {
            System.err.println("identity-persistence-evidence-check: " + usage.getMessage());
            System.exit(2);
        } catch (Json.MalformedJsonException unreadable) {
            System.err.println("identity-persistence-evidence-check: unreadable evidence: "
                    + unreadable.getMessage());
            System.exit(2);
        } catch (IOException | UncheckedIOException failure) {
            System.err.println("identity-persistence-evidence-check: I/O failure: " + failure);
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
        report.add("# Issue #8 ship identity restart evidence check");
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
            System.out.println("CLEAN: the committed Issue #8 identity restart evidence satisfies every check.");
            return 0;
        }
        return 1;
    }
}
