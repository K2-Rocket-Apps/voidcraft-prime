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
 * Judges the Issue #25 weapon combat evidence.
 *
 * <p>The scenario driver boots a dedicated server with the real weapon fire and station lease
 * pipeline loaded, has a real client assemble a real ship, attach a beam mount, bind a Tactical
 * station, and fire on it with a real lease; has a second, never-authenticated client attempt an
 * unauthorized fire; fires a short sustained sequence; and disconnects/reconnects the first client
 * mid-combat. It writes evidence; it does not decide whether the evidence shows what Issue #25's
 * acceptance criteria require. That decision is here, so the committed artefacts are re-judged by
 * {@code ./gradlew build} on every CI run rather than trusted because a shell script printed a
 * message once, matching {@code IdentityPersistenceEvidenceCheck}'s own discipline.
 */
public final class WeaponCombatEvidenceCheck {

    public record Finding(String run, String code, String detail) {

        String render() {
            return run + ": " + code + (detail.isEmpty() ? "" : " — " + detail);
        }
    }

    /** The floor for "a sustained sequence happened": the legitimate shot plus three more. */
    private static final int MIN_APPLIED_FIRE_COUNT = 4;

    private WeaponCombatEvidenceCheck() {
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

        if (indicesOf(records, "adapter-attached").isEmpty()) {
            findings.add(new Finding(run, "ADAPTER_NEVER_ATTACHED",
                    "no adapter-attached record; the probe never built a VsShipAdapter"));
            return;
        }

        checkNoTickThrew(run, records, findings);
        checkNoWriteFailures(run, records, findings);
        checkLegitimateFireAndDisconnectWindows(run, records, findings);
        checkUnauthorizedFireRefused(run, records, findings);
        checkCombatRateFloor(run, records, findings);
    }

    /**
     * The two facts a disconnect/reconnect scenario exists to separate: at least one fire reached
     * {@code APPLIED} before the first observed disconnect, and at least one more reached
     * {@code APPLIED} after it. Checking only "some fire was applied somewhere" would pass a run
     * where combat never actually resumed post-reconnect — the one property this whole phase exists
     * to prove.
     */
    private static void checkLegitimateFireAndDisconnectWindows(
            String run, List<Map<String, Object>> records, List<Finding> findings) {
        List<Integer> applied = indicesOfAppliedFire(records);
        if (applied.isEmpty()) {
            findings.add(new Finding(run, "NO_LEGITIMATE_FIRE_APPLIED",
                    "no fire-dispatched record reports APPLIED; the legitimate fire never committed"));
            return;
        }
        List<Integer> disconnects = indicesOf(records, "player-disconnected");
        if (disconnects.isEmpty()) {
            findings.add(new Finding(run, "NO_DISCONNECT_OBSERVED",
                    "no player-disconnected record; the reconnect phase never ran"));
            return;
        }
        int firstDisconnect = disconnects.get(0);
        boolean beforeDisconnect = applied.stream().anyMatch(index -> index < firstDisconnect);
        boolean afterDisconnect = applied.stream().anyMatch(index -> index > firstDisconnect);
        if (!beforeDisconnect) {
            findings.add(new Finding(run, "NO_FIRE_BEFORE_DISCONNECT",
                    "no APPLIED fire is recorded before the first observed disconnect"));
        }
        if (!afterDisconnect) {
            findings.add(new Finding(run, "NO_FIRE_AFTER_RECONNECT",
                    "no APPLIED fire is recorded after the first observed disconnect; combat did not"
                            + " resume"));
        }
    }

    /**
     * At least one {@code fire-submitted} record must report {@code REJECTED} with a submission-
     * stage reason such as {@code NOT_AUTHENTICATED} — the unauthorized fire attempt, refused by
     * the real {@code StationCommandBus} rather than by the probe declining to submit at all.
     */
    private static void checkUnauthorizedFireRefused(
            String run, List<Map<String, Object>> records, List<Finding> findings) {
        boolean anyRejected = false;
        for (Map<String, Object> record : records) {
            if ("fire-submitted".equals(string(record, "event"))
                    && "REJECTED".equals(string(record, "status"))) {
                anyRejected = true;
                if (string(record, "fault") == null) {
                    findings.add(new Finding(run, "REJECTED_FIRE_WITHOUT_REASON",
                            "a REJECTED fire-submitted record names no fault code"));
                }
            }
        }
        if (!anyRejected) {
            findings.add(new Finding(run, "UNAUTHORIZED_FIRE_NOT_REFUSED",
                    "no fire-submitted record reports REJECTED; the unauthorized fire attempt was"
                            + " never proved refused"));
        }
    }

    private static void checkCombatRateFloor(
            String run, List<Map<String, Object>> records, List<Finding> findings) {
        int applied = indicesOfAppliedFire(records).size();
        if (applied < MIN_APPLIED_FIRE_COUNT) {
            findings.add(new Finding(run, "COMBAT_RATE_TOO_FEW_SHOTS",
                    "only " + applied + " APPLIED fire(s) recorded, below the floor of "
                            + MIN_APPLIED_FIRE_COUNT + " a sustained-fire observation requires"));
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

    // -----------------------------------------------------------------------

    private static List<Integer> indicesOfAppliedFire(List<Map<String, Object>> records) {
        List<Integer> indices = new ArrayList<>();
        for (int index = 0; index < records.size(); index++) {
            Map<String, Object> record = records.get(index);
            if ("fire-dispatched".equals(string(record, "event"))
                    && "APPLIED".equals(string(record, "status"))) {
                indices.add(index);
            }
        }
        return indices;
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
            System.err.println("weapon-combat-evidence-check: " + usage.getMessage());
            System.exit(2);
        } catch (Json.MalformedJsonException unreadable) {
            System.err.println("weapon-combat-evidence-check: unreadable evidence: "
                    + unreadable.getMessage());
            System.exit(2);
        } catch (IOException | UncheckedIOException failure) {
            System.err.println("weapon-combat-evidence-check: I/O failure: " + failure);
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
        report.add("# Issue #25 weapon combat evidence check");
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
            System.out.println("CLEAN: the committed Issue #25 weapon combat evidence satisfies every check.");
            return 0;
        }
        return 1;
    }
}
