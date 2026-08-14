package dev.voidcraft.buildtools.smoke;

import static dev.voidcraft.buildtools.smoke.ForceEvidenceFixture.experiment;
import static dev.voidcraft.buildtools.smoke.ForceEvidenceFixture.passingMatrix;
import static dev.voidcraft.buildtools.smoke.ForceEvidenceFixture.passingRun;
import static org.junit.jupiter.api.Assertions.assertEquals;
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
 * Every check in {@link ForceEvidenceCheck} has a test here that makes it fail.
 *
 * <p>Most of these seed a run that <i>passed by doing nothing</i> — the failure mode a live-run
 * gate is actually for, because a server that never found a ship and a probe that never applied a
 * force both report zero failures.
 */
class ForceEvidenceCheckTest {

    private static List<String> codes(Path root) throws IOException {
        return ForceEvidenceCheck.check(root).stream()
                .map(ForceEvidenceCheck.Finding::code)
                .toList();
    }

    @Test
    @DisplayName("a complete three-backend matrix produces no findings")
    void cleanMatrixPasses(@TempDir Path root) throws IOException {
        passingMatrix(root);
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
        Path runDir = root.resolve("conservative-krunch-classic");
        Files.createDirectories(runDir);
        Files.writeString(runDir.resolve("run-environment.txt"),
                "issue=CrazyMan28/voidcraft-prime#11\nphysicsBackend=KRUNCH_CLASSIC\n",
                StandardCharsets.UTF_8);
        assertTrue(codes(root).contains("NO_SERVER_EVIDENCE"));
    }

    @Test
    @DisplayName("an evidence file with no records at all is reported")
    void emptyEvidenceIsReported(@TempDir Path root) throws IOException {
        Path runDir = root.resolve("conservative-krunch-classic");
        Files.createDirectories(runDir);
        Files.writeString(runDir.resolve("run-environment.txt"),
                "issue=CrazyMan28/voidcraft-prime#11\nphysicsBackend=KRUNCH_CLASSIC\n",
                StandardCharsets.UTF_8);
        Files.writeString(runDir.resolve("evidence-server.jsonl"), "", StandardCharsets.UTF_8);
        assertTrue(codes(root).contains("EMPTY_EVIDENCE"));
    }

    @Test
    @DisplayName("an adapter that never attached is reported")
    void adapterNeverAttached(@TempDir Path root) throws IOException {
        passingMatrix(root);
        passingRun().without("adapter-attached").writeTo(root, "conservative-krunch-classic");
        assertTrue(codes(root).contains("ADAPTER_NEVER_ATTACHED"));
    }

    @Test
    @DisplayName("a run in which no ship ever became ACTIVE is reported")
    void shipNeverActive(@TempDir Path root) throws IOException {
        passingMatrix(root);
        passingRun()
                .replacing("\"event\":\"status\"",
                        "{\"seq\":3,\"event\":\"status\",\"activeShips\":0.0,\"ticks\":400.0,"
                                + "\"physicsFramesDrained\":1200.0}")
                .writeTo(root, "conservative-krunch-classic");
        assertTrue(codes(root).contains("SHIP_NEVER_ACTIVE"));
    }

    @Test
    @DisplayName("a physics bridge that never turned is reported")
    void physicsNeverTurned(@TempDir Path root) throws IOException {
        passingMatrix(root);
        passingRun()
                .replacing("\"event\":\"status\"",
                        "{\"seq\":3,\"event\":\"status\",\"activeShips\":1.0,\"ticks\":400.0,"
                                + "\"physicsFramesDrained\":0.0}")
                .writeTo(root, "conservative-krunch-classic");
        assertTrue(codes(root).contains("PHYSICS_NEVER_TURNED"));
    }

    @Test
    @DisplayName("a tick that threw fails the gate")
    void tickThrewIsReported(@TempDir Path root) throws IOException {
        passingMatrix(root);
        passingRun()
                .plus("{\"seq\":500,\"event\":\"tick-failed\",\"tick\":42.0,"
                        + "\"exception\":\"java.lang.IllegalStateException\",\"message\":\"boom\"}")
                .writeTo(root, "conservative-krunch-classic");
        assertTrue(codes(root).contains("TICK_THREW"));
    }

    @Test
    @DisplayName("a server that never recorded stopping is reported")
    void noCleanShutdown(@TempDir Path root) throws IOException {
        passingMatrix(root);
        passingRun().without("server-stopping").writeTo(root, "conservative-krunch-classic");
        assertTrue(codes(root).contains("NO_CLEAN_SHUTDOWN"));
    }

    @Test
    @DisplayName("evidence the probe could not write is reported")
    void evidenceWriteFailureIsReported(@TempDir Path root) throws IOException {
        passingMatrix(root);
        passingRun()
                .replacing("server-stopping",
                        "{\"seq\":900,\"event\":\"server-stopping\",\"ticks\":400.0,"
                                + "\"writeFailures\":2.0}")
                .writeTo(root, "conservative-krunch-classic");
        assertTrue(codes(root).contains("EVIDENCE_WRITE_FAILED"));
    }

    @Test
    @DisplayName("a run that does not name its physics backend is reported")
    void backendNotDeclared(@TempDir Path root) throws IOException {
        passingMatrix(root);
        passingRun().withEnvironmentExtra("omitBackend=true\n")
                .writeTo(root, "conservative-krunch-classic");
        // The fixture still writes physicsBackend= unless we overwrite the env file after.
        Path env = root.resolve("conservative-krunch-classic").resolve("run-environment.txt");
        Files.writeString(env, "issue=CrazyMan28/voidcraft-prime#11\nlabel=x\n", StandardCharsets.UTF_8);
        assertTrue(codes(root).contains("BACKEND_NOT_DECLARED"));
    }

    @Test
    @DisplayName("an unrecognised backend name is reported")
    void unknownBackend(@TempDir Path root) throws IOException {
        passingRun("KRUNCH_MADE_UP").writeTo(root, "made-up");
        passingRun("KRUNCH_PHYSX").writeTo(root, "conservative-krunch-physx");
        passingRun("KRUNCH_JOLT").writeTo(root, "conservative-krunch-jolt");
        assertTrue(codes(root).contains("UNKNOWN_BACKEND"));
    }

    @Test
    @DisplayName("a matrix missing a backend is reported")
    void missingBackend(@TempDir Path root) throws IOException {
        passingRun("KRUNCH_CLASSIC").writeTo(root, "conservative-krunch-classic");
        passingRun("KRUNCH_PHYSX").writeTo(root, "conservative-krunch-physx");
        assertTrue(codes(root).contains("MISSING_BACKEND"));
    }

    @Test
    @DisplayName("two runs that claim the same backend are reported")
    void duplicateBackend(@TempDir Path root) throws IOException {
        passingMatrix(root);
        passingRun("KRUNCH_CLASSIC").writeTo(root, "conservative-krunch-classic-again");
        assertTrue(codes(root).contains("DUPLICATE_BACKEND"));
    }

    @Test
    @DisplayName("a missing required experiment is reported")
    void missingExperiment(@TempDir Path root) throws IOException {
        passingMatrix(root);
        passingRun().without("\"name\":\"units\"").writeTo(root, "conservative-krunch-classic");
        assertTrue(codes(root).contains("MISSING_EXPERIMENT"));
    }

    @Test
    @DisplayName("a cadence outside the 60 Hz / 20 Hz envelope is reported")
    void cadenceOutOfRange(@TempDir Path root) throws IOException {
        passingMatrix(root);
        passingRun()
                .replacing("\"name\":\"cadence\"",
                        experiment("cadence", "\"physPerServerTick\":1.0,\"meanDeltaSeconds\":0.05"))
                .writeTo(root, "conservative-krunch-classic");
        assertTrue(codes(root).contains("CADENCE_OUT_OF_RANGE"));
    }

    @Test
    @DisplayName("a units record with no commanded force is reported")
    void unitsWithoutAForceIsReported(@TempDir Path root) throws IOException {
        passingMatrix(root);
        passingRun()
                .replacing("\"name\":\"units\"",
                        experiment("units", "\"ratio\":1.0"))
                .writeTo(root, "conservative-krunch-classic");
        assertTrue(codes(root).contains("UNITS_INCONSISTENT"));
    }

    @Test
    @DisplayName("a units ratio that is not within a factor of two is reported")
    void unitsInconsistent(@TempDir Path root) throws IOException {
        passingMatrix(root);
        passingRun()
                .replacing("\"name\":\"units\"",
                        experiment("units",
                                "\"commandedForceNewtons\":10000.0,\"massKg\":5000.0,\"ratio\":50.0"))
                .writeTo(root, "conservative-krunch-classic");
        assertTrue(codes(root).contains("UNITS_INCONSISTENT"));
    }

    @Test
    @DisplayName("a through-CoM window that never moved is not a yaw test")
    void translateWithoutMotion(@TempDir Path root) throws IOException {
        passingMatrix(root);
        passingRun()
                .replacing("\"name\":\"translate-no-yaw\"",
                        experiment("translate-no-yaw",
                                "\"peakLinearSpeed\":0.0,\"peakAngularSpeed\":0.0,"
                                        + "\"angularGrowth\":0.0,\"signedYawDelta\":0.0"))
                .writeTo(root, "conservative-krunch-classic");
        assertTrue(codes(root).contains("TRANSLATE_NO_MOTION"));
    }

    @Test
    @DisplayName("yaw that turns leftover spin around is a mapping error")
    void translateSignedYawWithoutGrowth(@TempDir Path root) throws IOException {
        passingMatrix(root);
        passingRun()
                .replacing("\"name\":\"translate-no-yaw\"",
                        experiment("translate-no-yaw",
                                "\"peakLinearSpeed\":16.9,\"peakAngularSpeed\":0.40,"
                                        + "\"angularGrowth\":0.0,\"signedYawDelta\":-0.80"))
                .writeTo(root, "conservative-krunch-classic");
        assertTrue(codes(root).contains("TRANSLATE_YAWED"));
    }

    @Test
    @DisplayName("a 40 Hz physics rate is outside the measured 60 Hz band")
    void fortyHertzCadenceIsReported(@TempDir Path root) throws IOException {
        passingMatrix(root);
        passingRun()
                .replacing("\"name\":\"cadence\"",
                        experiment("cadence",
                                "\"physPerServerTick\":2.0,\"meanDeltaSeconds\":0.025"))
                .writeTo(root, "conservative-krunch-classic");
        assertTrue(codes(root).contains("CADENCE_OUT_OF_RANGE"));
    }

    @Test
    @DisplayName("a CoM shift whose torque did not change is reported")
    void comLeverUnchanged(@TempDir Path root) throws IOException {
        passingMatrix(root);
        passingRun()
                .replacing("\"name\":\"com-change\"",
                        experiment("com-change",
                                "\"comShiftMetres\":1.5,\"torqueBefore\":80000.0,"
                                        + "\"torqueAfter\":80000.0,\"peakAngularAfter\":0.8,"
                                        + "\"angularSignAfter\":1.0"))
                .writeTo(root, "conservative-krunch-classic");
        assertTrue(codes(root).contains("COM_LEVER_UNCHANGED"));
    }

    @Test
    @DisplayName("a wake claim on a body that never slept is reported")
    void sleepWakeInvented(@TempDir Path root) throws IOException {
        passingMatrix(root);
        passingRun()
                .replacing("\"name\":\"sleep-wake\"",
                        experiment("sleep-wake", "\"wasSleeping\":false,\"woke\":true"))
                .writeTo(root, "conservative-krunch-classic");
        assertTrue(codes(root).contains("SLEEP_WAKE_INVENTED"));
    }

    @Test
    @DisplayName("an unload-absent record that is not documented is reported")
    void absenceNotDocumented(@TempDir Path root) throws IOException {
        passingMatrix(root);
        passingRun()
                .replacing("\"name\":\"unload-absent\"",
                        experiment("unload-absent", "\"documented\":false"))
                .writeTo(root, "conservative-krunch-classic");
        assertTrue(codes(root).contains("ABSENCE_NOT_DOCUMENTED"));
    }

    @Test
    @DisplayName("an unload-absent record that claims a successful unload is reported")
    void absenceClaimedSuccess(@TempDir Path root) throws IOException {
        passingMatrix(root);
        passingRun()
                .replacing("\"name\":\"unload-absent\"",
                        experiment("unload-absent",
                                "\"documented\":true,\"unloaded\":true"))
                .writeTo(root, "conservative-krunch-classic");
        assertTrue(codes(root).contains("ABSENCE_CLAIMED_SUCCESS"));
    }

    @Test
    @DisplayName("a force through the centre of mass that produced yaw is reported")
    void translateYawed(@TempDir Path root) throws IOException {
        passingMatrix(root);
        passingRun()
                .replacing("\"name\":\"translate-no-yaw\"",
                        experiment("translate-no-yaw",
                                "\"peakLinearSpeed\":4.5,\"peakAngularSpeed\":1.5,"
                                        + "\"angularGrowth\":1.4,\"signedYawDelta\":1.4"))
                .writeTo(root, "conservative-krunch-classic");
        assertTrue(codes(root).contains("TRANSLATE_YAWED"));
    }

    @Test
    @DisplayName("leftover spin that does not grow under a through-CoM force is not a mapping error")
    void leftoverSpinIsNotTranslateYaw(@TempDir Path root) throws IOException {
        passingMatrix(root);
        passingRun()
                .replacing("\"name\":\"translate-no-yaw\"",
                        experiment("translate-no-yaw",
                                "\"peakLinearSpeed\":16.9,\"peakAngularSpeed\":0.40,"
                                        + "\"angularGrowth\":0.0,\"signedYawDelta\":-0.01"))
                .writeTo(root, "conservative-krunch-classic");
        assertEquals(List.of(), codes(root).stream().filter("TRANSLATE_YAWED"::equals).toList());
    }

    @Test
    @DisplayName("an off-centre force that produced no rotation is reported")
    void offCenterNoTorque(@TempDir Path root) throws IOException {
        passingMatrix(root);
        passingRun()
                .replacing("\"name\":\"off-center\"",
                        experiment("off-center",
                                "\"expectedTorqueY\":4000.0,\"peakAngularSpeed\":0.0,"
                                        + "\"angularGrowth\":0.0,\"angularSign\":0.0"))
                .writeTo(root, "conservative-krunch-classic");
        assertTrue(codes(root).contains("OFF_CENTER_NO_TORQUE"));
    }

    @Test
    @DisplayName("a claimed centre-of-mass change that did not move is reported")
    void comDidNotChange(@TempDir Path root) throws IOException {
        passingMatrix(root);
        passingRun()
                .replacing("\"name\":\"com-change\"",
                        experiment("com-change",
                                "\"comShiftMetres\":0.0,\"torqueBefore\":4000.0,\"torqueAfter\":4000.0,"
                                        + "\"peakAngularAfter\":0.0,\"angularSignAfter\":0.0"))
                .writeTo(root, "conservative-krunch-classic");
        assertTrue(codes(root).contains("COM_DID_NOT_CHANGE"));
    }

    @Test
    @DisplayName("a sleeping ship that did not wake under force is reported")
    void sleepDidNotWake(@TempDir Path root) throws IOException {
        passingMatrix(root);
        passingRun()
                .replacing("\"name\":\"sleep-wake\"",
                        experiment("sleep-wake", "\"wasSleeping\":true,\"woke\":false"))
                .writeTo(root, "conservative-krunch-classic");
        assertTrue(codes(root).contains("SLEEP_DID_NOT_WAKE"));
    }

    @Test
    @DisplayName("a NaN wrench that was not refused is reported")
    void invalidNotRefused(@TempDir Path root) throws IOException {
        passingMatrix(root);
        passingRun()
                .replacing("\"name\":\"invalid\"",
                        experiment("invalid", "\"refused\":false,\"kind\":\"NaN\""))
                .writeTo(root, "conservative-krunch-classic");
        assertTrue(codes(root).contains("INVALID_NOT_REFUSED"));
    }

    @Test
    @DisplayName("an excessive force that produced non-finite kinematics is reported")
    void excessiveProducedNonFinite(@TempDir Path root) throws IOException {
        passingMatrix(root);
        passingRun()
                .replacing("\"name\":\"excessive\"",
                        experiment("excessive",
                                "\"kinematicsFinite\":false,\"forceNewtons\":1.0e12"))
                .writeTo(root, "conservative-krunch-classic");
        assertTrue(codes(root).contains("EXCESSIVE_PRODUCED_NON_FINITE"));
    }

    @Test
    @DisplayName("a result-ring overflow that dropped nothing is reported")
    void overflowNotObserved(@TempDir Path root) throws IOException {
        passingMatrix(root);
        passingRun()
                .replacing("\"name\":\"overflow\"",
                        experiment("overflow",
                                "\"dropped\":0.0,\"delivered\":8.0,\"ringCapacity\":8.0"))
                .writeTo(root, "conservative-krunch-classic");
        assertTrue(codes(root).contains("OVERFLOW_NOT_OBSERVED"));
    }

    @Test
    @DisplayName("an inertia record with a non-positive trace is reported")
    void inertiaNotRecorded(@TempDir Path root) throws IOException {
        passingMatrix(root);
        passingRun()
                .replacing("\"name\":\"inertia\"",
                        experiment("inertia",
                                "\"trace\":0.0,\"comDisagreesWithBodyOrigin\":true"))
                .writeTo(root, "conservative-krunch-classic");
        assertTrue(codes(root).contains("INERTIA_NOT_RECORDED"));
    }

    @Test
    @DisplayName("a timing record that composed no actuators is reported")
    void timingNotMeasured(@TempDir Path root) throws IOException {
        passingMatrix(root);
        passingRun()
                .replacing("\"name\":\"timing\"",
                        experiment("timing",
                                "\"composeNanos\":900.0,\"publishNanos\":1200.0,\"drainNanos\":800.0,"
                                        + "\"actuatorCount\":0.0"))
                .writeTo(root, "conservative-krunch-classic");
        assertTrue(codes(root).contains("TIMING_NOT_MEASURED"));
    }

    @Test
    @DisplayName("a diagnostic boolean of true with missing peaks is reported")
    void diagnosticBooleanIsNotTrusted(@TempDir Path root) throws IOException {
        passingMatrix(root);
        passingRun()
                .replacing("\"name\":\"diagnostic-force-at\"",
                        experiment("diagnostic-force-at", "\"agreesWithWrench\":true"))
                .writeTo(root, "conservative-krunch-classic");
        assertTrue(codes(root).contains("WRENCH_MAPPING_DISAGREES"));
    }

    @Test
    @DisplayName("a diagnostic force-at-position that disagrees in sign is reported")
    void wrenchMappingDisagrees(@TempDir Path root) throws IOException {
        passingMatrix(root);
        passingRun()
                .replacing("\"name\":\"diagnostic-force-at\"",
                        experiment("diagnostic-force-at",
                                "\"agreesWithWrench\":true,\"diagnosticPeakAngular\":0.80,"
                                        + "\"wrenchPeakAngular\":-0.80"))
                .writeTo(root, "conservative-krunch-classic");
        assertTrue(codes(root).contains("WRENCH_MAPPING_DISAGREES"));
    }

    @Test
    @DisplayName("a run with only one client is reported")
    void twoClientsMissing(@TempDir Path root) throws IOException {
        passingMatrix(root);
        Files.deleteIfExists(root.resolve("conservative-krunch-classic")
                .resolve("evidence-clientB.jsonl"));
        assertTrue(codes(root).contains("TWO_CLIENT_OBSERVATION_MISSING"));
    }

    @Test
    @DisplayName("a client that issued a force command is reported")
    void clientSuppliedForce(@TempDir Path root) throws IOException {
        passingMatrix(root);
        Files.writeString(
                root.resolve("conservative-krunch-classic").resolve("evidence-clientA.jsonl"),
                "{\"seq\":1,\"event\":\"experiment-result\",\"name\":\"units\",\"ratio\":1.0}\n",
                StandardCharsets.UTF_8);
        assertTrue(codes(root).contains("CLIENT_SUPPLIED_FORCE"));
    }

    @Test
    @DisplayName("malformed JSONL is reported rather than skipped")
    void malformedEvidence(@TempDir Path root) throws IOException {
        passingMatrix(root);
        Files.writeString(
                root.resolve("conservative-krunch-classic").resolve("evidence-server.jsonl"),
                "{not json\n",
                StandardCharsets.UTF_8);
        assertTrue(codes(root).contains("MALFORMED_EVIDENCE"));
    }
}
