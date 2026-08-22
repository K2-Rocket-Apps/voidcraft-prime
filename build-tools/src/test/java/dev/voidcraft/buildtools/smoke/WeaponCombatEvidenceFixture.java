package dev.voidcraft.buildtools.smoke;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * Builds a run directory that {@link WeaponCombatEvidenceCheck} accepts, so a test can break
 * exactly one thing about it. Same shape as {@code IdentityPersistenceEvidenceFixture}: start from
 * a passing run, seed one defect, assert the matching finding.
 */
final class WeaponCombatEvidenceFixture {

    private final List<String> records = new ArrayList<>();

    private WeaponCombatEvidenceFixture() {
    }

    /**
     * A run with: the legitimate first shot applied, an unauthorized fire refused
     * {@code NOT_AUTHENTICATED}, two more applied combat-rate shots, an observed disconnect, and
     * one more applied shot after it — four applied shots total, split around the disconnect.
     */
    static WeaponCombatEvidenceFixture passingRun() {
        WeaponCombatEvidenceFixture fixture = new WeaponCombatEvidenceFixture();
        fixture.records.add("{\"seq\":1,\"event\":\"probe-initialised\",\"source\":\"server\"}");
        fixture.records.add("{\"seq\":2,\"event\":\"adapter-attached\"}");
        fixture.records.add(submitted(1, "ACCEPTED", null));
        fixture.records.add(dispatched(1, "APPLIED", null));
        fixture.records.add(submitted(2, "REJECTED", "NOT_AUTHENTICATED"));
        fixture.records.add(submitted(3, "ACCEPTED", null));
        fixture.records.add(dispatched(3, "APPLIED", null));
        fixture.records.add(submitted(4, "ACCEPTED", null));
        fixture.records.add(dispatched(4, "APPLIED", null));
        fixture.records.add("{\"seq\":30,\"event\":\"player-disconnected\",\"player\":\"CombatAlpha\""
                + ",\"sessionsClosed\":1.0}");
        fixture.records.add(submitted(5, "ACCEPTED", null));
        fixture.records.add(dispatched(5, "APPLIED", null));
        fixture.records.add("{\"seq\":40,\"event\":\"server-stopping\",\"ticks\":900.0,\"writeFailures\":0.0}");
        return fixture;
    }

    static String submitted(long sequence, String status, String fault) {
        return "{\"seq\":" + (10 + sequence) + ",\"event\":\"fire-submitted\",\"session\":1.0"
                + ",\"sequence\":" + (double) sequence + ",\"status\":\"" + status + "\""
                + ",\"fault\":" + (fault == null ? "null" : "\"" + fault + "\"") + "}";
    }

    static String dispatched(long sequence, String status, String fault) {
        return "{\"seq\":" + (20 + sequence) + ",\"event\":\"fire-dispatched\",\"session\":1.0"
                + ",\"sequence\":" + (double) sequence + ",\"status\":\"" + status + "\""
                + ",\"fault\":" + (fault == null ? "null" : "\"" + fault + "\"") + "}";
    }

    /** Replaces the first record whose text contains {@code marker}. */
    WeaponCombatEvidenceFixture replacing(String marker, String replacement) {
        for (int index = 0; index < records.size(); index++) {
            if (records.get(index).contains(marker)) {
                records.set(index, replacement);
                return this;
            }
        }
        throw new IllegalStateException("no record contains " + marker);
    }

    /** Removes every record whose text contains {@code marker}. */
    WeaponCombatEvidenceFixture without(String marker) {
        records.removeIf(record -> record.contains(marker));
        return this;
    }

    WeaponCombatEvidenceFixture plus(String record) {
        records.add(record);
        return this;
    }

    /** Writes the run under {@code root} and returns the evidence root. */
    Path writeTo(Path root, String runName) throws IOException {
        Path runDir = root.resolve(runName);
        Files.createDirectories(runDir);
        Files.writeString(runDir.resolve("run-environment.txt"),
                "issue=CrazyMan28/voidcraft-prime#25\nlabel=" + runName + "\n", StandardCharsets.UTF_8);
        Files.writeString(runDir.resolve("evidence-server.jsonl"),
                String.join("\n", records) + "\n", StandardCharsets.UTF_8);
        return root;
    }
}
