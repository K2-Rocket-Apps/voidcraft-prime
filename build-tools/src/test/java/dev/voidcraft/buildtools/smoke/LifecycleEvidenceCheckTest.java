package dev.voidcraft.buildtools.smoke;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class LifecycleEvidenceCheckTest {

    @TempDir
    Path root;

    private Set<String> codes(LifecycleEvidenceFixture fixture) throws IOException {
        fixture.writeTo(root, "run");
        return LifecycleEvidenceCheck.check(root).stream()
                .map(LifecycleEvidenceCheck.Finding::code)
                .collect(Collectors.toSet());
    }

    @Test
    void acceptsACompleteApprovedMatrix() throws IOException {
        LifecycleEvidenceFixture.writeCompleteMatrixTo(root);

        assertEquals(Set.of(), codesFor());
    }

    @Test
    void rejectsAMatrixMissingAnApprovedCell() throws IOException {
        LifecycleEvidenceFixture.writeCompleteMatrixTo(root);
        try (var entries = java.nio.file.Files.list(root)) {
            java.nio.file.Path victim = entries.filter(java.nio.file.Files::isDirectory)
                    .sorted().findFirst().orElseThrow();
            try (var files = java.nio.file.Files.walk(victim)) {
                files.sorted(java.util.Comparator.reverseOrder()).forEach(path -> {
                    try {
                        java.nio.file.Files.delete(path);
                    } catch (IOException failure) {
                        throw new java.io.UncheckedIOException(failure);
                    }
                });
            }
        }

        assertTrue(codesFor().contains("MATRIX_CELL_MISSING"));
    }

    @Test
    void rejectsARootWithNoRuns() throws IOException {
        List<LifecycleEvidenceCheck.Finding> findings = LifecycleEvidenceCheck.check(root);

        assertEquals(List.of("NO_RUNS"), findings.stream()
                .map(LifecycleEvidenceCheck.Finding::code).toList());
    }

    @Test
    void rejectsAMissingServerEvidenceFile() throws IOException {
        LifecycleEvidenceFixture.passingFullRun().writeTo(root, "run");
        Files.delete(root.resolve("run").resolve("evidence-server.jsonl"));

        assertTrue(codesFor().contains("MISSING_SERVER_EVIDENCE"));
    }

    @Test
    void rejectsAnUnparseableRecord() throws IOException {
        LifecycleEvidenceFixture.passingFullRun().writeTo(root, "run");
        Files.writeString(root.resolve("run").resolve("evidence-server.jsonl"),
                "{\"event\":\"mark\"\n", StandardCharsets.UTF_8);

        assertTrue(codesFor().contains("UNREADABLE_RECORD"));
    }

    @Test
    void rejectsARunThatNeverStartedAServer() throws IOException {
        assertTrue(codes(LifecycleEvidenceFixture.passingFullRun()
                .removeServerRecordsWith("\"event\":\"server-started\""))
                .contains("NO_SERVER_START"));
    }

    @Test
    void rejectsARunThatNeverShutDownCleanly() throws IOException {
        assertTrue(codes(LifecycleEvidenceFixture.passingFullRun()
                .removeServerRecordsWith("\"event\":\"server-stopped\""))
                .contains("NO_CLEAN_SHUTDOWN"));
    }

    @Test
    void rejectsARunThatLostEvidenceWrites() throws IOException {
        assertTrue(codes(LifecycleEvidenceFixture.passingFullRun()
                .replaceInServer("\"evidenceWriteFailures\":0", "\"evidenceWriteFailures\":4"))
                .contains("EVIDENCE_WRITE_FAILURE"));
    }

    @Test
    void rejectsARunWhereNoShipWasEverCreated() throws IOException {
        assertTrue(codes(LifecycleEvidenceFixture.passingFullRun()
                .removeServerRecordsWith("\"shipId\":3"))
                .contains("NO_SHIP_CREATED"));
    }

    @Test
    void rejectsARunWhereTheShipIdChanged() throws IOException {
        assertTrue(codes(LifecycleEvidenceFixture.passingFullRun()
                .appendServer("{\"event\":\"ship-world\",\"label\":\"watch\",\"allShipCount\":1,"
                        + "\"loadedShipCount\":1,\"ships\":["
                        + LifecycleEvidenceFixture.ship(-59.5, 0.0, "fixture-marker", true)
                        .replace("\"shipId\":3", "\"shipId\":9") + "]}"))
                .contains("UNSTABLE_SHIP_ID"));
    }

    @Test
    void rejectsAShipThatNeverMoved() throws IOException {
        assertTrue(codes(LifecycleEvidenceFixture.passingFullRun()
                .replaceInServer("-50.0", "-44.5")
                .replaceInServer("-59.5", "-44.5")
                .replaceInServer("-58.0", "-44.5")
                .replaceInServer("-52.0", "-44.5"))
                .contains("NO_SHIP_MOTION"));
    }

    @Test
    void rejectsARunWithNoPerformanceBaseline() throws IOException {
        assertTrue(codes(LifecycleEvidenceFixture.passingFullRun()
                .replaceInServer("\"averageTickTimeMillis\":2.4", "\"averageTickTimeMillis\":0.0"))
                .contains("NO_PERFORMANCE_BASELINE"));
    }

    @Test
    void rejectsARunMissingTheIdleBaselineButKeepingTheMotionOne() throws IOException {
        assertTrue(codes(LifecycleEvidenceFixture.passingFullRun()
                .removeServerRecordsWith("\"label\":\"idle-baseline\""))
                .contains("NO_PERFORMANCE_BASELINE"));
    }

    @Test
    void rejectsARunWithNoPhysicsThreadSamples() throws IOException {
        assertTrue(codes(LifecycleEvidenceFixture.passingFullRun()
                .removeServerRecordsWith("\"event\":\"physics-sample\""))
                .contains("NO_PHYSICS_SAMPLE"));
    }

    @Test
    void rejectsPhysicsWorkObservedOnTheServerThread() throws IOException {
        assertTrue(codes(LifecycleEvidenceFixture.passingFullRun()
                .replaceInServer("\"physicsThread\":\"Physics thread\"",
                        "\"physicsThread\":\"Server thread\""))
                .contains("PHYSICS_ON_SERVER_THREAD"));
    }

    @Test
    void rejectsARunWhoseRequestedBackendWasCorrectedAway() throws IOException {
        LifecycleEvidenceFixture.passingFullRun().writeTo(root, "run");
        Path signatures = root.resolve("run").resolve("log-signatures.txt");
        Files.writeString(signatures, Files.readString(signatures, StandardCharsets.UTF_8)
                + "  [00:00:01] [Server thread/WARN] (Forge Config API Port) Incorrect key"
                + " Krunch Konfig.physicsBackend was corrected from KRUNCH_NONSENSE to its default,"
                + " KRUNCH_CLASSIC.\n", StandardCharsets.UTF_8);

        assertTrue(codesFor().contains("BACKEND_REJECTED"));
    }

    @Test
    void rejectsARunWithNoLogSignatures() throws IOException {
        LifecycleEvidenceFixture.passingFullRun().writeTo(root, "run");
        Files.delete(root.resolve("run").resolve("log-signatures.txt"));

        assertTrue(codesFor().contains("NO_LOG_SIGNATURES"));
    }

    @Test
    void rejectsARunWhoseServerStartNamesNoThread() throws IOException {
        assertTrue(codes(LifecycleEvidenceFixture.passingFullRun()
                .replaceInServer("\"serverThread\":\"Server thread\",", ""))
                .contains("NO_SERVER_THREAD_RECORDED"));
    }

    @Test
    void rejectsAPhysicsSampleThatNamesNoThreads() throws IOException {
        assertTrue(codes(LifecycleEvidenceFixture.passingFullRun()
                .appendServer("{\"event\":\"physics-sample\",\"kind\":\"burst-tick\",\"label\":\"lift-burst\","
                        + "\"shipId\":3,\"mass\":4900.0,\"velocityInWorld\":[0.0,0.0,0.0]}"))
                .contains("UNATTRIBUTED_PHYSICS_SAMPLE"));
    }

    @Test
    void rejectsANonNumericVelocityAfterTheForceBurst() throws IOException {
        // The probe writes a non-finite velocity as the string "NaN" so the
        // observation survives; the gate must not swallow it.
        assertTrue(codes(LifecycleEvidenceFixture.passingFullRun()
                .replaceInServer("\"velocityInWorld\":[0.0,4.1,0.0]",
                        "\"velocityInWorld\":[0.0,\"NaN\",0.0]"))
                .contains("UNREADABLE_VELOCITY"));
    }

    @Test
    void rejectsASplitPhaseThatWasMarkedButNeverSampled() throws IOException {
        assertTrue(codes(LifecycleEvidenceFixture.passingFullRun()
                .removeServerRecordsWith("\"label\":\"connectivity-split\",\"allShipCount\""))
                .contains("SHIP_COUNT_NOT_SAMPLED"));
    }

    @Test
    void rejectsPhysicsTicksArrivingOnMoreThanOneThread() throws IOException {
        assertTrue(codes(LifecycleEvidenceFixture.passingFullRun()
                .appendServer("{\"event\":\"physics-sample\",\"kind\":\"burst-tick\",\"label\":\"lift-burst\","
                        + "\"shipId\":3,\"physicsThread\":\"Physics thread 2\","
                        + "\"drainedOnThread\":\"Server thread\",\"mass\":4900.0,"
                        + "\"velocityInWorld\":[0.0,0.0,0.0]}"))
                .contains("MULTIPLE_PHYSICS_THREADS"));
    }

    @Test
    void rejectsPhysicsSamplesDrainedOffTheServerThread() throws IOException {
        assertTrue(codes(LifecycleEvidenceFixture.passingFullRun()
                .replaceInServer("\"drainedOnThread\":\"Server thread\"",
                        "\"drainedOnThread\":\"Physics thread\""))
                .contains("PHYSICS_DRAINED_OFF_SERVER_THREAD"));
    }

    @Test
    void rejectsAForceBurstThatDidNothing() throws IOException {
        assertTrue(codes(LifecycleEvidenceFixture.passingFullRun()
                .replaceInServer("\"velocityInWorld\":[0.0,3.4,0.0]", "\"velocityInWorld\":[0.0,0.0,0.0]")
                .replaceInServer("\"velocityInWorld\":[0.0,4.1,0.0]", "\"velocityInWorld\":[0.0,0.0,0.0]"))
                .contains("FORCE_HAD_NO_EFFECT"));
    }

    @Test
    void rejectsARunThatNeverRestarted() throws IOException {
        LifecycleEvidenceFixture.passingFullRun().writeTo(root, "run");
        Path evidence = root.resolve("run").resolve("evidence-server.jsonl");
        List<String> lines = Files.readAllLines(evidence, StandardCharsets.UTF_8);
        // Drop everything from the second server-started onwards.
        int second = -1;
        int seen = 0;
        for (int index = 0; index < lines.size(); index++) {
            if (lines.get(index).contains("\"event\":\"server-started\"") && ++seen == 2) {
                second = index;
                break;
            }
        }
        Files.writeString(evidence, String.join("\n", lines.subList(0, second)) + "\n", StandardCharsets.UTF_8);

        assertTrue(codesFor().contains("NO_RESTART"));
    }

    @Test
    void rejectsAShipThatDidNotSurviveTheRestart() throws IOException {
        LifecycleEvidenceFixture.passingFullRun().writeTo(root, "run");
        Path evidence = root.resolve("run").resolve("evidence-server.jsonl");
        List<String> lines = Files.readAllLines(evidence, StandardCharsets.UTF_8);
        int seen = 0;
        for (int index = 0; index < lines.size(); index++) {
            if (lines.get(index).contains("\"event\":\"server-started\"")) {
                seen++;
            }
            if (seen == 2 && lines.get(index).contains("\"shipId\":3")) {
                lines.set(index, lines.get(index).replace("\"shipId\":3", "\"shipId\":11"));
            }
        }
        Files.writeString(evidence, String.join("\n", lines) + "\n", StandardCharsets.UTF_8);

        assertTrue(codesFor().contains("UNSTABLE_SHIP_ID"));
    }

    @Test
    void rejectsAnAttachmentThatDidNotSurviveTheRestart() throws IOException {
        LifecycleEvidenceFixture.passingFullRun().writeTo(root, "run");
        Path evidence = root.resolve("run").resolve("evidence-server.jsonl");
        List<String> lines = Files.readAllLines(evidence, StandardCharsets.UTF_8);
        int seen = 0;
        for (int index = 0; index < lines.size(); index++) {
            if (lines.get(index).contains("\"event\":\"server-started\"")) {
                seen++;
            }
            if (seen == 2) {
                lines.set(index, lines.get(index).replace("{\"marker\":\"fixture-marker\"}", "null"));
            }
        }
        Files.writeString(evidence, String.join("\n", lines) + "\n", StandardCharsets.UTF_8);

        assertTrue(codesFor().contains("MARKER_LOST_ON_RESTART"));
    }

    @Test
    void rejectsARunWithNoShipAtAllAfterTheRestart() throws IOException {
        LifecycleEvidenceFixture.passingFullRun().writeTo(root, "run");
        Path evidence = root.resolve("run").resolve("evidence-server.jsonl");
        List<String> lines = Files.readAllLines(evidence, StandardCharsets.UTF_8);
        int seen = 0;
        List<String> kept = new java.util.ArrayList<>();
        for (String line : lines) {
            if (line.contains("\"event\":\"server-started\"")) {
                seen++;
            }
            // Drop every ship-bearing sample after the restart, leaving the
            // phases marked but the ship never observed again.
            if (seen == 2 && line.contains("\"shipId\":3")) {
                continue;
            }
            kept.add(line);
        }
        Files.writeString(evidence, String.join("\n", kept) + "\n", StandardCharsets.UTF_8);

        assertTrue(codesFor().contains("MARKER_LOST_ON_RESTART"));
    }

    @Test
    void rejectsAMissingPhase() throws IOException {
        assertTrue(codes(LifecycleEvidenceFixture.passingFullRun()
                .removeServerRecordsWith("\"label\":\"force-peak\""))
                .contains("MISSING_PHASE"));
    }

    @Test
    void rejectsAFullRunWithOnlyOneClient() throws IOException {
        assertTrue(codes(LifecycleEvidenceFixture.passingFullRun().withoutClientB())
                .contains("CLIENT_EVIDENCE_MISSING"));
    }

    @Test
    void rejectsAClientThatNeverObservedTheShip() throws IOException {
        assertTrue(codes(LifecycleEvidenceFixture.passingFullRun()
                .replaceInClientB("\"shipId\":3", "\"shipId\":42"))
                .contains("CLIENT_DID_NOT_OBSERVE_SHIP"));
    }

    @Test
    void rejectsAClientWhoseShipPositionDisagreesWithTheServer() throws IOException {
        assertTrue(codes(LifecycleEvidenceFixture.passingFullRun()
                .replaceInClientB("\"positionInWorld\":[0.5,-59.5,0.5]",
                        "\"positionInWorld\":[0.5,-20.0,0.5]"))
                .contains("CLIENT_SERVER_POSITION_MISMATCH"));
    }

    @Test
    void rejectsARunWhereTheServerLostTheShipWhileThePlayersWereAway() throws IOException {
        assertTrue(codes(LifecycleEvidenceFixture.passingFullRun()
                .replaceInServer("\"label\":\"ship-unloaded\",\"allShipCount\":1",
                        "\"label\":\"ship-unloaded\",\"allShipCount\":0"))
                .contains("SHIP_LOST_WHILE_PLAYERS_AWAY"));
    }

    @Test
    void rejectsARunWithNoSampleWhileThePlayersWereAway() throws IOException {
        assertTrue(codes(LifecycleEvidenceFixture.passingFullRun()
                .removeServerRecordsWith("\"label\":\"ship-unloaded\""))
                .contains("SHIP_LOST_WHILE_PLAYERS_AWAY"));
    }

    @Test
    void rejectsAClientThatNeverLostSightOfTheShip() throws IOException {
        assertTrue(codes(LifecycleEvidenceFixture.passingFullRun()
                .replaceInClientA("\"label\":\"ship-unloaded\",\"allShipCount\":0,\"loadedShipCount\":0,"
                                + "\"ships\":[]",
                        "\"label\":\"ship-unloaded\",\"allShipCount\":1,\"loadedShipCount\":1,\"ships\":["
                                + LifecycleEvidenceFixture.ship(-59.5, 0.0, null, true) + "]"))
                .contains("NO_CLIENT_UNLOAD_OBSERVED"));
    }

    @Test
    void rejectsARunWhereClientBNeverReconnected() throws IOException {
        assertTrue(codes(LifecycleEvidenceFixture.passingFullRun()
                .replaceInClientB("\"event\":\"client-probe-initialised\"", "\"event\":\"noise\""))
                .contains("NO_RECONNECT_OBSERVED"));
    }

    @Test
    void rejectsARunWithNoConnectivityObservations() throws IOException {
        assertTrue(codes(LifecycleEvidenceFixture.passingFullRun()
                .removeServerRecordsWith("\"event\":\"connectivity\""))
                .contains("NO_CONNECTIVITY_OBSERVED"));
    }

    @Test
    void rejectsACutTheServerNeverNoticed() throws IOException {
        assertTrue(codes(LifecycleEvidenceFixture.passingFullRun()
                .replaceInServer("\"label\":\"after-split\",\"shipId\":3,\"physicsThread\":\"Physics thread\","
                                + "\"drainedOnThread\":\"Server thread\",\"mass\":4200.0",
                        "\"label\":\"after-split\",\"shipId\":3,\"physicsThread\":\"Physics thread\","
                                + "\"drainedOnThread\":\"Server thread\",\"mass\":4900.0"))
                .contains("SHIPYARD_EDIT_NOT_OBSERVED"));
    }

    @Test
    void rejectsARestoreThatDidNotBringTheMassBack() throws IOException {
        assertTrue(codes(LifecycleEvidenceFixture.passingFullRun()
                .replaceInServer("\"label\":\"after-merge\",\"shipId\":3,\"physicsThread\":\"Physics thread\","
                                + "\"drainedOnThread\":\"Server thread\",\"mass\":4900.0",
                        "\"label\":\"after-merge\",\"shipId\":3,\"physicsThread\":\"Physics thread\","
                                + "\"drainedOnThread\":\"Server thread\",\"mass\":4200.0"))
                .contains("SHIPYARD_RESTORE_NOT_OBSERVED"));
    }

    @Test
    void rejectsARunThatRecordedNoConnectivityEvents() throws IOException {
        assertTrue(codes(LifecycleEvidenceFixture.passingFullRun()
                .replaceInServer("\"splitEventsTotal\":120,\"mergeEventsTotal\":300",
                        "\"splitEventsTotal\":0,\"mergeEventsTotal\":0"))
                .contains("NO_CONNECTIVITY_EVENTS"));
    }

    @Test
    void rejectsARunWithNoComponentCensus() throws IOException {
        assertTrue(codes(LifecycleEvidenceFixture.passingFullRun()
                .removeServerRecordsWith("\"event\":\"solid-components\""))
                .contains("NO_CONNECTIVITY_OBSERVED"));
    }

    @Test
    void rejectsARunWithNoMassSampleForASplitPhase() throws IOException {
        assertTrue(codes(LifecycleEvidenceFixture.passingFullRun()
                .removeServerRecordsWith("\"label\":\"after-merge\",\"shipId\":3,"
                        + "\"physicsThread\":\"Physics thread\""))
                .contains("NO_CONNECTIVITY_OBSERVED"));
    }

    @Test
    void rejectsAConnectivitySplitThatChangedTheShipCount() throws IOException {
        assertTrue(codes(LifecycleEvidenceFixture.passingFullRun()
                .replaceInServer("\"label\":\"connectivity-split\",\"allShipCount\":1",
                        "\"label\":\"connectivity-split\",\"allShipCount\":2"))
                .contains("SHIP_COUNT_CHANGED_ON_SPLIT"));
    }

    @Test
    void rejectsAFailedProbeCommand() throws IOException {
        assertTrue(codes(LifecycleEvidenceFixture.passingFullRun()
                .appendServer("{\"event\":\"command-failed\",\"reason\":\"no loaded ship\",\"shipId\":3}"))
                .contains("COMMAND_FAILED"));
    }

    @Test
    void rejectsAClientControlChannelFailure() throws IOException {
        LifecycleEvidenceFixture.passingFullRun().writeTo(root, "run");
        Path clientEvidence = root.resolve("run").resolve("evidence-clientA.jsonl");
        Files.writeString(clientEvidence,
                Files.readString(clientEvidence, StandardCharsets.UTF_8)
                        + "{\"event\":\"client-command-malformed\",\"line\":\"oops\"}\n",
                StandardCharsets.UTF_8);

        assertTrue(codesFor().contains("CLIENT_CONTROL_FAILURE"));
    }

    private Set<String> codesFor() throws IOException {
        return LifecycleEvidenceCheck.check(root).stream()
                .map(LifecycleEvidenceCheck.Finding::code)
                .collect(Collectors.toSet());
    }
}
