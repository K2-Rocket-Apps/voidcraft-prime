package dev.voidcraft.buildtools.smoke;

import static dev.voidcraft.buildtools.smoke.ConformanceEvidenceFixture.CHECK_COUNT;
import static dev.voidcraft.buildtools.smoke.ConformanceEvidenceFixture.A_PASSING_CHECK;
import static dev.voidcraft.buildtools.smoke.ConformanceEvidenceFixture.SORTED_CHECK_IDS;
import static dev.voidcraft.buildtools.smoke.ConformanceEvidenceFixture.check;
import static dev.voidcraft.buildtools.smoke.ConformanceEvidenceFixture.passingRun;
import static dev.voidcraft.buildtools.smoke.ConformanceEvidenceFixture.report;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Every check in {@link ConformanceEvidenceCheck} has a test here that makes it fail.
 *
 * <p>That is the standard this repository holds its gates to: a check nobody has observed failing is
 * an assumption, not a gate. Most of these seed a run that <i>passed by doing nothing</i> — the
 * failure mode a live-run gate is actually for, because a suite that skipped every row and a server
 * that never found a ship both report zero failures.
 */
class ConformanceEvidenceCheckTest {

    private static List<String> codes(Path root) throws IOException {
        return ConformanceEvidenceCheck.check(root).stream()
                .map(ConformanceEvidenceCheck.Finding::code)
                .toList();
    }

    @Test
    @DisplayName("a complete run produces no findings")
    void cleanRunPasses(@TempDir Path root) throws IOException {
        passingRun().writeTo(root, "live-vs-conformance");
        assertEquals(List.of(), codes(root));
    }

    @Test
    @DisplayName("a missing evidence root is NO_RUNS rather than a crash")
    void missingRootIsReported(@TempDir Path root) throws IOException {
        assertEquals(List.of("NO_RUNS"), codes(root.resolve("absent")));
    }

    @Test
    @DisplayName("an evidence root with no run directory is NO_RUNS")
    void emptyRootIsReported(@TempDir Path root) throws IOException {
        assertEquals(List.of("NO_RUNS"), codes(root));
    }

    @Test
    @DisplayName("a run directory with no server evidence is reported")
    void missingServerEvidenceIsReported(@TempDir Path root) throws IOException {
        Path runDir = root.resolve("live-vs-conformance");
        Files.createDirectories(runDir);
        Files.writeString(runDir.resolve("run-environment.txt"), "label=x\n", StandardCharsets.UTF_8);
        assertEquals(List.of("NO_SERVER_EVIDENCE"), codes(root));
    }

    @Test
    @DisplayName("an adapter that never attached is reported")
    void adapterNeverAttached(@TempDir Path root) throws IOException {
        passingRun().without("adapter-attached").writeTo(root, "run");
        assertTrue(codes(root).contains("ADAPTER_NEVER_ATTACHED"));
    }

    @Test
    @DisplayName("a run in which no ship ever became ACTIVE is reported")
    void shipNeverActive(@TempDir Path root) throws IOException {
        passingRun()
                .replacing("\"event\":\"status\"",
                        "{\"seq\":3,\"event\":\"status\",\"activeShips\":0.0,\"ticks\":400.0}")
                .writeTo(root, "run");
        // The whole suite can pass against an empty world: every port refuses, every refusal is the
        // one the contract names, and nothing has been tested.
        assertTrue(codes(root).contains("SHIP_NEVER_ACTIVE"));
    }

    @Test
    @DisplayName("a run with no conformance report is reported")
    void noReport(@TempDir Path root) throws IOException {
        passingRun().without("conformance-report").writeTo(root, "run");
        assertTrue(codes(root).contains("NO_CONFORMANCE_REPORT"));
    }

    @Test
    @DisplayName("a report from the wrong backend is reported")
    void wrongBackend(@TempDir Path root) throws IOException {
        passingRun()
                .replacing("\"event\":\"conformance-report\"",
                        report(CHECK_COUNT, CHECK_COUNT - 2, 0, 2, 120.0, 4.0, 48.0, 49.0)
                                .replace("valkyrien-skies", "fake"))
                .writeTo(root, "run");
        // A run that quietly measured the fake would otherwise look exactly like a live one.
        assertTrue(codes(root).contains("WRONG_BACKEND"));
    }

    @Test
    @DisplayName("a failed contract check fails the gate")
    void contractFailureIsReported(@TempDir Path root) throws IOException {
        passingRun()
                .replacing("\"event\":\"conformance-report\"",
                        report(CHECK_COUNT, CHECK_COUNT - 3, 1, 2, 120.0, 4.0, 48.0, 49.0))
                .writeTo(root, "run");
        assertTrue(codes(root).contains("CONTRACT_FAILED"));
    }

    @Test
    @DisplayName("a run that executed a different number of checks is reported")
    void checkCountDriftIsReported(@TempDir Path root) throws IOException {
        passingRun()
                .replacing("\"event\":\"conformance-report\"",
                        report(CHECK_COUNT - 1, CHECK_COUNT - 3, 0, 2, 120.0, 4.0, 48.0, 49.0))
                .writeTo(root, "run");
        assertTrue(codes(root).contains("CHECK_COUNT_CHANGED"));
    }

    @Test
    @DisplayName("a physics bridge that never turned is reported")
    void physicsNeverTurned(@TempDir Path root) throws IOException {
        passingRun()
                .replacing("\"event\":\"conformance-report\"",
                        report(CHECK_COUNT, CHECK_COUNT - 2, 0, 2, 0.0, 4.0, 48.0, 49.0))
                .writeTo(root, "run");
        assertTrue(codes(root).contains("PHYSICS_NEVER_TURNED"));
    }

    @Test
    @DisplayName("an index build that issued no batches is reported")
    void indexBuildDidNothing(@TempDir Path root) throws IOException {
        passingRun()
                .replacing("\"event\":\"conformance-report\"",
                        report(CHECK_COUNT, CHECK_COUNT - 2, 0, 2, 120.0, 0.0, 48.0, 49.0))
                .writeTo(root, "run");
        assertTrue(codes(root).contains("INDEX_BUILD_DID_NOTHING"));
    }

    @Test
    @DisplayName("an index build that found no block is reported")
    void noSolidCells(@TempDir Path root) throws IOException {
        passingRun()
                .replacing("\"event\":\"conformance-report\"",
                        report(CHECK_COUNT, CHECK_COUNT - 2, 0, 2, 120.0, 4.0, 0.0, 49.0))
                .writeTo(root, "run");
        assertTrue(codes(root).contains("NO_SOLID_CELLS"));
    }

    @Test
    @DisplayName("an extent the size of a chunk claim is reported")
    void extentNotProportional(@TempDir Path root) throws IOException {
        passingRun()
                .replacing("\"event\":\"conformance-report\"",
                        report(CHECK_COUNT, CHECK_COUNT - 2, 0, 2, 120.0, 4.0, 48.0, 6.4e9))
                .writeTo(root, "run");
        // ADR-0007 D4: a claim-sized extent makes a "bounded" index build unbounded in everything
        // but name, and it is invisible in a report that otherwise passes.
        assertTrue(codes(root).contains("EXTENT_NOT_PROPORTIONAL"));
    }

    @Test
    @DisplayName("an individual failed check names itself")
    void individualCheckFailureNamesItself(@TempDir Path root) throws IOException {
        passingRun()
                .replacing(A_PASSING_CHECK,
                        check(A_PASSING_CHECK, "FAILED", "frameOf was refused with SHIP_UNKNOWN"))
                .writeTo(root, "run");
        List<ConformanceEvidenceCheck.Finding> findings =
                ConformanceEvidenceCheck.check(root);
        assertTrue(findings.stream().anyMatch(finding -> finding.code().equals("CHECK_FAILED")
                && finding.detail().contains(A_PASSING_CHECK)));
    }

    @Test
    @DisplayName("a skip the live backend has no excuse for is reported")
    void unexpectedSkipIsReported(@TempDir Path root) throws IOException {
        passingRun()
                .replacing(A_PASSING_CHECK,
                        check(A_PASSING_CHECK, "SKIPPED", "could not be bothered"))
                .writeTo(root, "run");
        // A skip is how a check disappears without failing, which is why the allowed set is a
        // literal list rather than a policy.
        assertTrue(codes(root).contains("UNEXPECTED_SKIP"));
    }

    @Test
    @DisplayName("the three skips a live server genuinely cannot avoid are accepted")
    void allowedSkipsArePermitted(@TempDir Path root) throws IOException {
        passingRun().writeTo(root, "run");
        assertEquals(List.of(), codes(root));
    }

    @Test
    @DisplayName("a run missing check records is reported even when the summary looks right")
    void incompleteCheckRecords(@TempDir Path root) throws IOException {
        passingRun().without(SORTED_CHECK_IDS.get(1)).writeTo(root, "run");
        assertTrue(codes(root).contains("CHECK_RECORDS_INCOMPLETE"));
    }

    @Test
    @DisplayName("a tick that threw fails the gate")
    void tickThrewIsReported(@TempDir Path root) throws IOException {
        passingRun()
                .plus("{\"seq\":500,\"event\":\"tick-failed\",\"tick\":42.0,"
                        + "\"exception\":\"java.lang.IllegalStateException\",\"message\":\"boom\"}")
                .writeTo(root, "run");
        assertTrue(codes(root).contains("TICK_THREW"));
    }

    @Test
    @DisplayName("a server that never recorded stopping is reported")
    void noCleanShutdown(@TempDir Path root) throws IOException {
        passingRun().without("server-stopping").writeTo(root, "run");
        assertTrue(codes(root).contains("NO_CLEAN_SHUTDOWN"));
    }

    @Test
    @DisplayName("evidence the probe could not write is reported")
    void evidenceWriteFailureIsReported(@TempDir Path root) throws IOException {
        passingRun()
                .replacing("server-stopping",
                        "{\"seq\":900,\"event\":\"server-stopping\",\"ticks\":400.0,\"writeFailures\":2.0}")
                .writeTo(root, "run");
        // Losing evidence silently would turn a failed experiment into a passing one.
        assertTrue(codes(root).contains("EVIDENCE_WRITE_FAILED"));
    }

    @Test
    @DisplayName("a server that barely ran is reported")
    void serverBarelyRan(@TempDir Path root) throws IOException {
        passingRun()
                .replacing("server-stopping",
                        "{\"seq\":900,\"event\":\"server-stopping\",\"ticks\":12.0,\"writeFailures\":0.0}")
                .writeTo(root, "run");
        assertTrue(codes(root).contains("SERVER_BARELY_RAN"));
    }

    @Test
    @DisplayName("a malformed evidence line is reported rather than aborting the run")
    void malformedEvidenceIsReported(@TempDir Path root) throws IOException {
        passingRun().plus("{not json").writeTo(root, "run");
        assertTrue(codes(root).contains("MALFORMED_EVIDENCE"));
    }

    @Test
    @DisplayName("an evidence file with no records at all is reported")
    void emptyEvidenceFileIsReported(@TempDir Path root) throws IOException {
        Path runDir = root.resolve("run");
        Files.createDirectories(runDir);
        Files.writeString(runDir.resolve("run-environment.txt"), "label=x\n", StandardCharsets.UTF_8);
        Files.writeString(runDir.resolve("evidence-server.jsonl"), "\n", StandardCharsets.UTF_8);
        assertEquals(List.of("EMPTY_EVIDENCE"), codes(root));
    }

    @Test
    @DisplayName("a run with no allocation baseline is reported")
    void missingBaselineIsReported(@TempDir Path root) throws IOException {
        passingRun().without("\"event\":\"baseline\"").writeTo(root, "run");
        assertTrue(codes(root).contains("BASELINE_INCOMPLETE"));
    }

    @Test
    @DisplayName("a baseline that skipped one operation is reported")
    void partialBaselineIsReported(@TempDir Path root) throws IOException {
        passingRun().without("\"operation\":\"sampleRegion\"").writeTo(root, "run");
        // "Snapshots and query batches" is what the issue asks for; measuring the snapshot and
        // leaving the batch out would satisfy a check that only counted records.
        assertTrue(codes(root).contains("BASELINE_INCOMPLETE"));
    }

    @Test
    @DisplayName("a baseline record with no measurement is reported")
    void malformedBaselineIsReported(@TempDir Path root) throws IOException {
        passingRun()
                .replacing("\"operation\":\"frameOf\"",
                        "{\"seq\":800,\"event\":\"baseline\",\"operation\":\"frameOf\"}")
                .writeTo(root, "run");
        assertTrue(codes(root).contains("MALFORMED_BASELINE"));
    }

    @Test
    @DisplayName("a run in which only one client observed the ship is reported")
    void oneClientIsNotTwo(@TempDir Path root) throws IOException {
        passingRun().writeTo(root, "run");
        Files.delete(root.resolve("run").resolve("evidence-clientB.jsonl"));
        // A one-client run committed as a two-client one would satisfy the issue's required-tests
        // list on paper and prove nothing about a second observer.
        assertTrue(codes(root).contains("TWO_CLIENT_OBSERVATION_MISSING"));
    }

    @Test
    @DisplayName("a client that connected but never saw the ship is reported")
    void clientThatSawNothingIsReported(@TempDir Path root) throws IOException {
        passingRun().writeTo(root, "run");
        Files.writeString(root.resolve("run").resolve("evidence-clientB.jsonl"),
                "{\"seq\":1,\"event\":\"client-ship-world\",\"phase\":\"two-clients\",\"shipCount\":0.0}\n",
                StandardCharsets.UTF_8);
        assertTrue(codes(root).contains("TWO_CLIENT_OBSERVATION_MISSING"));
    }

    @Test
    @DisplayName("a report whose own totals do not add up is reported")
    void reportThatDoesNotAddUp(@TempDir Path root) throws IOException {
        passingRun()
                .replacing("\"event\":\"conformance-report\"",
                        report(CHECK_COUNT, 0, 0, 0, 120.0, 4.0, 48.0, 49.0))
                .writeTo(root, "run");
        assertTrue(codes(root).contains("REPORT_DOES_NOT_ADD_UP"));
    }

    @Test
    @DisplayName("a report that disagrees with the rows beneath it is reported")
    void reportDisagreesWithRows(@TempDir Path root) throws IOException {
        // The reviewer's actual attack: totals that add up, describing a run that did not happen.
        // passed=0 and skipped=45 sum correctly to 45 while 43 PASSED rows sit underneath.
        passingRun()
                .replacing("\"event\":\"conformance-report\"",
                        report(CHECK_COUNT, 0, 0, CHECK_COUNT, 120.0, 4.0, 48.0, 49.0))
                .writeTo(root, "run");
        assertTrue(codes(root).contains("REPORT_DISAGREES_WITH_ROWS"));
    }

    @Test
    @DisplayName("a report that omits the extent it walked is reported")
    void reportMissingExtent(@TempDir Path root) throws IOException {
        passingRun()
                .replacing("\"event\":\"conformance-report\"",
                        "{\"seq\":10,\"event\":\"conformance-report\",\"backend\":\"valkyrien-skies\""
                                + ",\"checks\":45.0,\"passed\":43.0,\"failed\":0.0,\"skipped\":2.0"
                                + ",\"physicsFramesDrained\":120.0,\"indexBatches\":4.0"
                                + ",\"solidCellsSeen\":48.0}")
                .writeTo(root, "run");
        // Only an upper bound was tested before, so omitting the field entirely passed.
        assertTrue(codes(root).contains("MALFORMED_REPORT"));
    }

    @Test
    @DisplayName("an adapter that disagrees with what the scenario built is reported")
    void groundTruthMismatchIsReported(@TempDir Path root) throws IOException {
        passingRun()
                .replacing("\"event\":\"conformance-report\"",
                        report(CHECK_COUNT, CHECK_COUNT - 2, 0, 2, 120.0, 4.0, 40.0, 49.0))
                .writeTo(root, "run");
        // The scenario built 49 cells holding 48 blocks. Every other check in the gate asks whether
        // the adapter's answers agree with each other; this is the only one that asks whether they
        // are right.
        assertTrue(codes(root).contains("GROUND_TRUTH_MISMATCH"));
    }

    @Test
    @DisplayName("an empty run-environment.txt is reported rather than treated as a marker")
    void emptyRunEnvironmentIsReported(@TempDir Path root) throws IOException {
        passingRun().writeTo(root, "run");
        Files.writeString(root.resolve("run").resolve("run-environment.txt"), "",
                StandardCharsets.UTF_8);
        assertTrue(codes(root).contains("EMPTY_RUN_ENVIRONMENT"));
    }

    @Test
    @DisplayName("a tick that threw is reported from the driver's own record too")
    void tickFailureInEnvironmentIsReported(@TempDir Path root) throws IOException {
        passingRun().writeTo(root, "run");
        Files.writeString(root.resolve("run").resolve("run-environment.txt"),
                "label=run\ntickFailures=3\n", StandardCharsets.UTF_8);
        assertTrue(codes(root).contains("TICK_THREW"));
    }

    @Test
    @DisplayName("the absent-actor row may no longer skip")
    void absentActorSkipIsNoLongerAllowed(@TempDir Path root) throws IOException {
        passingRun()
                .replacing("proximity.an-absent-actor-is-not-present",
                        check("proximity.an-absent-actor-is-not-present", "SKIPPED", "one player"))
                .writeTo(root, "run");
        // Its stated reason was false of a two-client run: the driver parks the second player eight
        // blocks off the ship, which is exactly the actor the row needs.
        assertTrue(codes(root).contains("UNEXPECTED_SKIP"));
    }

    // -----------------------------------------------------------------------
    // The command line the build depends on
    // -----------------------------------------------------------------------

    @Test
    @DisplayName("the CLI exits zero on a clean run and writes its report")
    void cliPasses(@TempDir Path root) throws IOException {
        Path evidence = root.resolve("evidence");
        passingRun().writeTo(evidence, "run");
        Path report = root.resolve("reports/conformance.txt");

        int status = ConformanceEvidenceCheck.run(new String[] {
            "--root", evidence.toString(), "--report", report.toString()});

        assertEquals(0, status);
        assertTrue(Files.readString(report, StandardCharsets.UTF_8).contains("findings: 0"));
    }

    @Test
    @DisplayName("the CLI exits one when the evidence is rejected")
    void cliFails(@TempDir Path root) throws IOException {
        Path evidence = root.resolve("evidence");
        passingRun().without("adapter-attached").writeTo(evidence, "run");

        assertEquals(1, ConformanceEvidenceCheck.run(new String[] {"--root", evidence.toString()}));
    }

    @Test
    @DisplayName("the CLI refuses an unknown option and a missing root")
    void cliRefusesBadUsage() {
        assertThrows(IllegalArgumentException.class,
                () -> ConformanceEvidenceCheck.run(new String[] {"--nonsense", "x"}));
        assertThrows(IllegalArgumentException.class,
                () -> ConformanceEvidenceCheck.run(new String[] {"--report"}));
        assertThrows(IllegalArgumentException.class,
                () -> ConformanceEvidenceCheck.run(new String[] {}));
    }
}
