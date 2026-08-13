package dev.voidcraft.buildtools.smoke;

import static dev.voidcraft.buildtools.smoke.IdentityPersistenceEvidenceFixture.STABLE_SHIP_KEY;
import static dev.voidcraft.buildtools.smoke.IdentityPersistenceEvidenceFixture.passingRun;
import static dev.voidcraft.buildtools.smoke.IdentityPersistenceEvidenceFixture.status;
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
 * Every check in {@link IdentityPersistenceEvidenceCheck} has a test here that makes it fail.
 *
 * <p>Same standard {@code ConformanceEvidenceCheckTest} holds itself to: a check nobody has observed
 * failing is an assumption, not a gate.
 */
class IdentityPersistenceEvidenceCheckTest {

    private static List<String> codes(Path root) throws IOException {
        return IdentityPersistenceEvidenceCheck.check(root).stream()
                .map(IdentityPersistenceEvidenceCheck.Finding::code)
                .toList();
    }

    @Test
    @DisplayName("a complete run produces no findings")
    void cleanRunPasses(@TempDir Path root) throws IOException {
        passingRun().writeTo(root, "identity-restart");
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
        Path runDir = root.resolve("identity-restart");
        Files.createDirectories(runDir);
        Files.writeString(runDir.resolve("run-environment.txt"), "label=x\n", StandardCharsets.UTF_8);
        assertEquals(List.of("NO_SERVER_EVIDENCE"), codes(root));
    }

    @Test
    @DisplayName("an evidence file with no records at all is reported")
    void emptyEvidenceIsReported(@TempDir Path root) throws IOException {
        Path runDir = root.resolve("identity-restart");
        Files.createDirectories(runDir);
        Files.writeString(runDir.resolve("run-environment.txt"), "label=x\n", StandardCharsets.UTF_8);
        Files.writeString(runDir.resolve("evidence-server.jsonl"), "", StandardCharsets.UTF_8);
        assertEquals(List.of("EMPTY_EVIDENCE"), codes(root));
    }

    @Test
    @DisplayName("a run where the adapter never attached at all is reported")
    void adapterNeverAttached(@TempDir Path root) throws IOException {
        passingRun().without("adapter-attached").writeTo(root, "run");
        assertTrue(codes(root).contains("ADAPTER_NEVER_ATTACHED"));
    }

    @Test
    @DisplayName("a run with only one adapter-attached record never proves a restart happened")
    void noRestartIsReported(@TempDir Path root) throws IOException {
        passingRun().withoutFirst("adapter-attached").writeTo(root, "run");
        assertTrue(codes(root).contains("NO_RESTART"));
    }

    @Test
    @DisplayName("a run whose server never recorded stopping between the two attaches is reported")
    void noCleanShutdownIsReported(@TempDir Path root) throws IOException {
        passingRun().without("server-stopping").writeTo(root, "run");
        assertTrue(codes(root).contains("NO_CLEAN_SHUTDOWN"));
    }

    @Test
    @DisplayName("a run where no ship was ever ACTIVE before the restart is reported")
    void shipNeverActiveBeforeRestart(@TempDir Path root) throws IOException {
        passingRun()
                .replacing("\"event\":\"identity-status\"", status(0))
                .writeTo(root, "run");
        assertTrue(codes(root).contains("SHIP_NEVER_ACTIVE_BEFORE_RESTART"));
    }

    @Test
    @DisplayName("a run where no ship was ever ACTIVE after the restart is reported")
    void shipNeverActiveAfterRestart(@TempDir Path root) throws IOException {
        // Both post-restart status records (the 2nd and 3rd identity-status entries) report zero;
        // only the pre-restart one still reports the ship.
        passingRun()
                .replacingLast("\"event\":\"identity-status\"", 2, status(0))
                .writeTo(root, "run");
        assertTrue(codes(root).contains("SHIP_NEVER_ACTIVE_AFTER_RESTART"));
    }

    @Test
    @DisplayName("more than one active ship at once is reported")
    void multipleActiveShipsIsReported(@TempDir Path root) throws IOException {
        passingRun()
                .replacing("\"event\":\"identity-status\"", status(2, STABLE_SHIP_KEY, STABLE_SHIP_KEY + 1))
                .writeTo(root, "run");
        assertTrue(codes(root).contains("MULTIPLE_ACTIVE_SHIPS"));
    }

    @Test
    @DisplayName("a status record claiming one active ship but no ShipKey is reported")
    void malformedStatusIsReported(@TempDir Path root) throws IOException {
        passingRun()
                .replacing("\"event\":\"identity-status\"",
                        "{\"seq\":20,\"event\":\"identity-status\",\"activeShipCount\":1.0"
                                + ",\"shipKeys\":[],\"adapterAttached\":true}")
                .writeTo(root, "run");
        assertTrue(codes(root).contains("MALFORMED_STATUS"));
    }

    @Test
    @DisplayName("this is the whole point: a ShipKey that changed across the restart is reported")
    void identityNotStableAcrossRestart(@TempDir Path root) throws IOException {
        // Both post-restart status records agree with each other on a different key than the
        // pre-restart one, isolating cross-restart instability from within-phase instability.
        String differentKey = status(1, STABLE_SHIP_KEY + 100);
        passingRun()
                .replacingLast("\"event\":\"identity-status\"", 2, differentKey)
                .writeTo(root, "run");
        assertTrue(codes(root).contains("IDENTITY_NOT_STABLE_ACROSS_RESTART"));
    }

    @Test
    @DisplayName("a ShipKey that flickers within one phase is reported even if the phase's last"
            + " observation happens to be right")
    void shipKeyChangedWithinPhaseIsReported(@TempDir Path root) throws IOException {
        // Only the post-restart (not the post-clientB) status record disagrees, so the phase's LAST
        // observation is the stable key — a checker that only looked at the last record would miss
        // this entirely.
        passingRun()
                .replacingLast("\"event\":\"identity-status\"", 2, status(1, STABLE_SHIP_KEY + 100))
                .replacingLast("\"event\":\"identity-status\"", 1, status(1, STABLE_SHIP_KEY))
                .writeTo(root, "run");
        assertTrue(codes(root).contains("SHIP_KEY_CHANGED_WITHIN_PHASE"));
    }

    @Test
    @DisplayName("a lost evidence write fails the gate, since a silently incomplete record is not honest evidence")
    void evidenceWriteFailureIsReported(@TempDir Path root) throws IOException {
        passingRun()
                .replacing("\"event\":\"server-stopping\"",
                        "{\"seq\":9,\"event\":\"server-stopping\",\"ticks\":400.0,\"writeFailures\":2.0}")
                .writeTo(root, "run");
        assertTrue(codes(root).contains("EVIDENCE_WRITE_FAILED"));
    }

    @Test
    @DisplayName("a server-stopping record with no writeFailures field is reported, not assumed clean")
    void missingWriteFailuresFieldIsReported(@TempDir Path root) throws IOException {
        passingRun()
                .replacing("\"event\":\"server-stopping\"",
                        "{\"seq\":9,\"event\":\"server-stopping\",\"ticks\":400.0}")
                .writeTo(root, "run");
        assertTrue(codes(root).contains("EVIDENCE_WRITE_FAILED"));
    }

    @Test
    @DisplayName("a tick that threw fails the gate")
    void tickThrewIsReported(@TempDir Path root) throws IOException {
        passingRun()
                .plus("{\"seq\":99,\"event\":\"tick-failed\",\"tick\":5.0"
                        + ",\"exception\":\"java.lang.RuntimeException\",\"message\":\"boom\"}")
                .writeTo(root, "run");
        assertTrue(codes(root).contains("TICK_THREW"));
    }

    @Test
    @DisplayName("an unreadable evidence line is reported rather than skipped silently")
    void malformedEvidenceLineIsReported(@TempDir Path root) throws IOException {
        passingRun().plus("{ not json").writeTo(root, "run");
        assertTrue(codes(root).contains("MALFORMED_EVIDENCE"));
    }
}
