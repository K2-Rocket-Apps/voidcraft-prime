package dev.voidcraft.buildtools.smoke;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * Builds a run directory that {@link IdentityPersistenceEvidenceCheck} accepts, so a test can break
 * exactly one thing about it.
 *
 * <p>Same shape as {@link ConformanceEvidenceFixture}: start from a passing run, seed one defect,
 * assert the matching finding.
 */
final class IdentityPersistenceEvidenceFixture {

    /** The ShipKey value the fixture's pre- and post-restart status events agree on. */
    static final long STABLE_SHIP_KEY = 7L;

    private final List<String> records = new ArrayList<>();

    private IdentityPersistenceEvidenceFixture() {
    }

    static IdentityPersistenceEvidenceFixture passingRun() {
        IdentityPersistenceEvidenceFixture fixture = new IdentityPersistenceEvidenceFixture();
        fixture.records.add("{\"seq\":1,\"event\":\"probe-initialised\",\"source\":\"server\"}");
        fixture.records.add("{\"seq\":2,\"event\":\"adapter-attached\",\"levels\":3.0}");
        fixture.records.add(status(1, STABLE_SHIP_KEY));
        fixture.records.add("{\"seq\":9,\"event\":\"server-stopping\",\"ticks\":400.0,\"writeFailures\":0.0}");
        fixture.records.add("{\"seq\":10,\"event\":\"adapter-attached\",\"levels\":3.0}");
        fixture.records.add(status(1, STABLE_SHIP_KEY));
        fixture.records.add(status(1, STABLE_SHIP_KEY));
        return fixture;
    }

    static String status(int activeShipCount, long... shipKeys) {
        StringBuilder keys = new StringBuilder("[");
        for (int index = 0; index < shipKeys.length; index++) {
            if (index > 0) {
                keys.append(',');
            }
            keys.append((double) shipKeys[index]);
        }
        keys.append(']');
        return "{\"seq\":20,\"event\":\"identity-status\",\"activeShipCount\":" + (double) activeShipCount
                + ",\"shipKeys\":" + keys + ",\"adapterAttached\":true}";
    }

    /** Replaces the first record whose text contains {@code marker}. */
    IdentityPersistenceEvidenceFixture replacing(String marker, String replacement) {
        for (int index = 0; index < records.size(); index++) {
            if (records.get(index).contains(marker)) {
                records.set(index, replacement);
                return this;
            }
        }
        throw new IllegalStateException("no record contains " + marker);
    }

    /**
     * Replaces the last {@code count} records whose ORIGINAL text contains {@code marker}, by
     * position rather than by re-searching after each edit.
     *
     * <p>A text-search replace-one-at-a-time helper breaks here specifically because the replacement
     * itself still contains the marker (a replacement {@code identity-status} record still says
     * {@code "event":"identity-status"}), so repeated calls would keep finding and re-editing the same
     * slot instead of walking backward through distinct records.
     */
    IdentityPersistenceEvidenceFixture replacingLast(String marker, int count, String replacement) {
        List<Integer> matches = new ArrayList<>();
        for (int index = records.size() - 1; index >= 0 && matches.size() < count; index--) {
            if (records.get(index).contains(marker)) {
                matches.add(index);
            }
        }
        if (matches.size() < count) {
            throw new IllegalStateException(
                    "only " + matches.size() + " record(s) contain " + marker + ", need " + count);
        }
        for (int index : matches) {
            records.set(index, replacement);
        }
        return this;
    }

    /** Removes every record whose text contains {@code marker}. */
    IdentityPersistenceEvidenceFixture without(String marker) {
        records.removeIf(record -> record.contains(marker));
        return this;
    }

    /** Removes only the FIRST record whose text contains {@code marker}. */
    IdentityPersistenceEvidenceFixture withoutFirst(String marker) {
        for (int index = 0; index < records.size(); index++) {
            if (records.get(index).contains(marker)) {
                records.remove(index);
                return this;
            }
        }
        throw new IllegalStateException("no record contains " + marker);
    }

    IdentityPersistenceEvidenceFixture plus(String record) {
        records.add(record);
        return this;
    }

    /** Writes the run under {@code root} and returns the evidence root. */
    Path writeTo(Path root, String runName) throws IOException {
        Path runDir = root.resolve(runName);
        Files.createDirectories(runDir);
        Files.writeString(runDir.resolve("run-environment.txt"),
                "issue=CrazyMan28/voidcraft-prime#8\nlabel=" + runName + "\n"
                        + "preRestartShipKey=" + STABLE_SHIP_KEY + "\npostRestartShipKey=" + STABLE_SHIP_KEY + "\n",
                StandardCharsets.UTF_8);
        Files.writeString(runDir.resolve("evidence-server.jsonl"),
                String.join("\n", records) + "\n", StandardCharsets.UTF_8);
        return root;
    }
}
