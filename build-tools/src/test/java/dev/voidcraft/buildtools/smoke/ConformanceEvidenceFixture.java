package dev.voidcraft.buildtools.smoke;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * Builds a run directory that {@link ConformanceEvidenceCheck} accepts, so a test can break exactly
 * one thing about it.
 *
 * <p>That is the shape every test here takes: start from a passing run, seed one defect, assert the
 * matching finding. A fixture that started from a failing run would let a check pass because some
 * <i>other</i> check also fired.
 */
final class ConformanceEvidenceFixture {

    /** Mirrors ShipApiConformance's declared count; the checker pins the same number. */
    static final int CHECK_COUNT = 45;

    private final List<String> records = new ArrayList<>();

    private ConformanceEvidenceFixture() {
    }

    static ConformanceEvidenceFixture passingRun() {
        ConformanceEvidenceFixture fixture = new ConformanceEvidenceFixture();
        fixture.records.add("{\"seq\":1,\"event\":\"probe-initialised\",\"source\":\"server\"}");
        fixture.records.add("{\"seq\":2,\"event\":\"adapter-attached\",\"levels\":3.0}");
        fixture.records.add("{\"seq\":3,\"event\":\"status\",\"activeShips\":1.0,\"ticks\":400.0}");
        fixture.records.add(report(CHECK_COUNT, CHECK_COUNT - 3, 0, 3, 120.0, 4.0, 49.0, 12288.0));
        for (int index = 0; index < CHECK_COUNT - 3; index++) {
            fixture.records.add(check("check.number-" + index, "PASSED", ""));
        }
        fixture.records.add(check("scale.a-scaled-ship-is-refused-by-frame-of", "SKIPPED", "no scaled ship"));
        fixture.records.add(check("scale.a-scaled-ship-is-refused-by-kinematics-of", "SKIPPED", "no scaled ship"));
        fixture.records.add(check("proximity.an-absent-actor-is-not-present", "SKIPPED", "one player"));
        for (String operation : List.of("frameOf", "kinematicsOf", "sample", "extentOf", "sampleRegion")) {
            fixture.records.add("{\"seq\":800,\"event\":\"baseline\",\"operation\":\"" + operation
                    + "\",\"iterations\":2000.0,\"nanosPerCall\":900.0,\"bytesPerCall\":320.0}");
        }
        fixture.records.add("{\"seq\":900,\"event\":\"server-stopping\",\"ticks\":400.0,\"writeFailures\":0.0}");
        return fixture;
    }

    static String report(int checks,
                         int passed,
                         int failed,
                         int skipped,
                         double drained,
                         double batches,
                         double solid,
                         double extentCells) {
        return "{\"seq\":10,\"event\":\"conformance-report\",\"backend\":\"valkyrien-skies\""
                + ",\"checks\":" + (double) checks
                + ",\"passed\":" + (double) passed
                + ",\"failed\":" + (double) failed
                + ",\"skipped\":" + (double) skipped
                + ",\"physicsFramesDrained\":" + drained
                + ",\"indexBatches\":" + batches
                + ",\"solidCellsSeen\":" + solid
                + ",\"extentCells\":" + extentCells
                + "}";
    }

    static String check(String id, String outcome, String detail) {
        return "{\"seq\":20,\"event\":\"conformance-check\",\"id\":\"" + id
                + "\",\"outcome\":\"" + outcome + "\",\"detail\":\"" + detail + "\"}";
    }

    /** Replaces the first record whose text contains {@code marker}. */
    ConformanceEvidenceFixture replacing(String marker, String replacement) {
        for (int index = 0; index < records.size(); index++) {
            if (records.get(index).contains(marker)) {
                records.set(index, replacement);
                return this;
            }
        }
        throw new IllegalStateException("no record contains " + marker);
    }

    /** Removes every record whose text contains {@code marker}. */
    ConformanceEvidenceFixture without(String marker) {
        records.removeIf(record -> record.contains(marker));
        return this;
    }

    ConformanceEvidenceFixture plus(String record) {
        records.add(record);
        return this;
    }

    /** Writes the run under {@code root} and returns the evidence root. */
    Path writeTo(Path root, String runName) throws IOException {
        Path runDir = root.resolve(runName);
        Files.createDirectories(runDir);
        Files.writeString(runDir.resolve("run-environment.txt"),
                "issue=CrazyMan28/voidcraft-prime#7\nlabel=" + runName + "\n", StandardCharsets.UTF_8);
        Files.writeString(runDir.resolve("evidence-server.jsonl"),
                String.join("\n", records) + "\n", StandardCharsets.UTF_8);
        for (String client : List.of("clientA", "clientB")) {
            Files.writeString(runDir.resolve("evidence-" + client + ".jsonl"),
                    "{\"seq\":1,\"event\":\"client-ship-world\",\"phase\":\"two-clients\""
                            + ",\"shipCount\":1.0}\n",
                    StandardCharsets.UTF_8);
        }
        return root;
    }
}
