package dev.voidcraft.buildtools.smoke;

import static dev.voidcraft.buildtools.smoke.WeaponCombatEvidenceFixture.dispatched;
import static dev.voidcraft.buildtools.smoke.WeaponCombatEvidenceFixture.passingRun;
import static dev.voidcraft.buildtools.smoke.WeaponCombatEvidenceFixture.submitted;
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
 * Every check in {@link WeaponCombatEvidenceCheck} has a test here that makes it fail. Same
 * standard {@code IdentityPersistenceEvidenceCheckTest} holds itself to: a check nobody has
 * observed failing is an assumption, not a gate.
 */
class WeaponCombatEvidenceCheckTest {

    private static List<String> codes(Path root) throws IOException {
        return WeaponCombatEvidenceCheck.check(root).stream()
                .map(WeaponCombatEvidenceCheck.Finding::code)
                .toList();
    }

    @Test
    @DisplayName("a complete run produces no findings")
    void cleanRunPasses(@TempDir Path root) throws IOException {
        passingRun().writeTo(root, "weapon-combat");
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
        Path runDir = root.resolve("weapon-combat");
        Files.createDirectories(runDir);
        Files.writeString(runDir.resolve("run-environment.txt"), "label=x\n", StandardCharsets.UTF_8);
        assertEquals(List.of("NO_SERVER_EVIDENCE"), codes(root));
    }

    @Test
    @DisplayName("an evidence file with no records at all is reported")
    void emptyEvidenceIsReported(@TempDir Path root) throws IOException {
        Path runDir = root.resolve("weapon-combat");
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
    @DisplayName("a run where no fire ever reached APPLIED is reported")
    void noLegitimateFireApplied(@TempDir Path root) throws IOException {
        passingRun().without("fire-dispatched").writeTo(root, "run");
        assertTrue(codes(root).contains("NO_LEGITIMATE_FIRE_APPLIED"));
    }

    @Test
    @DisplayName("a run that never observed a disconnect is reported")
    void noDisconnectObserved(@TempDir Path root) throws IOException {
        passingRun().without("player-disconnected").writeTo(root, "run");
        assertTrue(codes(root).contains("NO_DISCONNECT_OBSERVED"));
    }

    @Test
    @DisplayName("a run whose only applied fires happen after the disconnect is reported")
    void noFireBeforeDisconnect(@TempDir Path root) throws IOException {
        passingRun()
                .replacing(dispatched(1, "APPLIED", null), submitted(1, "REJECTED", "RATE_LIMITED"))
                .replacing(dispatched(3, "APPLIED", null), submitted(3, "REJECTED", "RATE_LIMITED"))
                .replacing(dispatched(4, "APPLIED", null), submitted(4, "REJECTED", "RATE_LIMITED"))
                .writeTo(root, "run");
        assertTrue(codes(root).contains("NO_FIRE_BEFORE_DISCONNECT"));
    }

    @Test
    @DisplayName("a run that never proves combat resumed after reconnect is reported")
    void noFireAfterReconnect(@TempDir Path root) throws IOException {
        passingRun()
                .replacing(dispatched(5, "APPLIED", null), submitted(5, "REJECTED", "RATE_LIMITED"))
                .writeTo(root, "run");
        assertTrue(codes(root).contains("NO_FIRE_AFTER_RECONNECT"));
    }

    @Test
    @DisplayName("this is the whole point: a run that never refused an unauthorized fire is reported")
    void unauthorizedFireNotRefused(@TempDir Path root) throws IOException {
        passingRun()
                .replacing(submitted(2, "REJECTED", "NOT_AUTHENTICATED"), submitted(2, "ACCEPTED", null))
                .writeTo(root, "run");
        assertTrue(codes(root).contains("UNAUTHORIZED_FIRE_NOT_REFUSED"));
    }

    @Test
    @DisplayName("a rejected fire that names no reason is reported")
    void rejectedFireWithoutReason(@TempDir Path root) throws IOException {
        passingRun()
                .replacing(submitted(2, "REJECTED", "NOT_AUTHENTICATED"), submitted(2, "REJECTED", null))
                .writeTo(root, "run");
        assertTrue(codes(root).contains("REJECTED_FIRE_WITHOUT_REASON"));
    }

    @Test
    @DisplayName("too few applied shots to call it a sustained sequence is reported")
    void combatRateTooFewShots(@TempDir Path root) throws IOException {
        passingRun()
                .replacing(dispatched(3, "APPLIED", null), submitted(3, "REJECTED", "RATE_LIMITED"))
                .writeTo(root, "run");
        assertTrue(codes(root).contains("COMBAT_RATE_TOO_FEW_SHOTS"));
    }

    @Test
    @DisplayName("a lost evidence write fails the gate")
    void evidenceWriteFailureIsReported(@TempDir Path root) throws IOException {
        passingRun()
                .replacing("\"event\":\"server-stopping\"",
                        "{\"seq\":40,\"event\":\"server-stopping\",\"ticks\":900.0,\"writeFailures\":2.0}")
                .writeTo(root, "run");
        assertTrue(codes(root).contains("EVIDENCE_WRITE_FAILED"));
    }

    @Test
    @DisplayName("a server-stopping record with no writeFailures field is reported, not assumed clean")
    void missingWriteFailuresFieldIsReported(@TempDir Path root) throws IOException {
        passingRun()
                .replacing("\"event\":\"server-stopping\"",
                        "{\"seq\":40,\"event\":\"server-stopping\",\"ticks\":900.0}")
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
