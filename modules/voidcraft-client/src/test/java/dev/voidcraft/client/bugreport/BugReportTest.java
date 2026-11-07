package dev.voidcraft.client.bugreport;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class BugReportTest {

    @Test
    void aPressIsChainedToItsSubmitDrainAndFireResult() {
        BugRecording recording = fight("REJECTED", "NO_CONTROL_LEASE");
        List<OutcomeChains.Chain> chains = OutcomeChains.of(recording);
        assertEquals(3, chains.size());
        OutcomeChains.Chain fire = chains.get(1);
        assertEquals("button", fire.action().kind());
        assertEquals(List.of("submit voidcraft:weapon.request_fire ACCEPTED -> REJECTED NO_CONTROL_LEASE",
                "fire fire MISS out of range #m"), fire.signature());
        assertTrue(fire.pressed().isPresent());
        assertTrue(chains.get(2).outcomes().isEmpty());
    }

    @Test
    void theStepsAreNumberedAndNameTheServersAnswer() {
        String steps = BugReportText.steps(fight("REJECTED", "NO_CONTROL_LEASE"));
        assertTrue(steps.contains("1. Right-click voidcraft:tactical_console at 10 64 3"), steps);
        assertTrue(steps.contains("2. In TacticalConsoleScreen (voidcraft:tactical console, station StationId[value=4],"
                + " ship#9), press button 32"), steps);
        assertTrue(steps.contains("- server: voidcraft:weapon.request_fire: submit ACCEPTED, drained REJECTED"
                + " NO_CONTROL_LEASE"), steps);
        assertTrue(steps.contains(">> BUG MARKED (incident 1)"), steps);
        assertTrue(steps.contains("3. Close TacticalConsoleScreen"), steps);
        assertTrue(steps.contains("Player Pilot in minecraft:overworld at 1.00 64.00 2.00"), steps);
    }

    @Test
    void theSummaryPutsExpectedBesideObservedAndNamesTheRefusal() {
        String summary = BugReportText.summary(fight("REJECTED", "NO_CONTROL_LEASE"));
        assertTrue(summary.contains("Expected: the phaser fires"), summary);
        assertTrue(summary.contains("Observed: nothing happens"), summary);
        assertTrue(summary.contains("Step 2: voidcraft:weapon.request_fire"), summary);
        assertTrue(summary.contains("Server trace: received"), summary);
    }

    @Test
    void aRecordingWithoutTheServersTraceSaysSo() {
        BugRecording recording = new BugRecording("r", "NORMAL", 0);
        recording.add(client("button", 1, 3, Map.of("button", "32", "screen", "TacticalConsoleScreen")));
        recording.add(new RecordedEvent(RecordedEvent.SERVER, "server.refused", 2, 1, 5, 0,
                Map.of("reason", "the server trace is for a permission level 4 operator")));
        assertFalse(recording.hasServerTrace());
        assertTrue(BugReportText.summary(recording).contains("refused: the server trace is for"));
        assertTrue(BugReportText.gaps(recording).get(0).startsWith("No server trace"));
    }

    @Test
    void theReplayFileRoundTripsAndRefusesAnotherFormat() {
        BugRecording original = fight("REJECTED", "NO_CONTROL_LEASE");
        original.environment("minecraft", "1.20.1");
        BugRecording read = RecordingJson.read(RecordingJson.write(original));
        assertEquals(original.events(), read.events());
        assertEquals(original.environment(), read.environment());
        assertThrows(IllegalArgumentException.class, () -> RecordingJson.read("{\"format\":\"other\"}"));
        assertThrows(IllegalArgumentException.class,
                () -> RecordingJson.read("{\"format\":\"voidcraft.bugrecording\",\"version\":2}"));
        assertThrows(IllegalArgumentException.class, () -> RecordingJson.read("not json"));
    }

    @Test
    void aReplayThatGetsTheSameAnswersMatchesAndOneThatDoesNotDiverges() {
        BugRecording original = fight("REJECTED", "NO_CONTROL_LEASE");
        ReplayComparison same = ReplayComparison.compare(original, fight("REJECTED", "NO_CONTROL_LEASE"));
        assertEquals(3, same.matched());
        ReplayComparison fixed = ReplayComparison.compare(original, fight("APPLIED", ""));
        assertEquals(ReplayComparison.Verdict.DIVERGED, fixed.rows().get(1).verdict());
        String markdown = fixed.markdown("a", "b");
        assertTrue(markdown.contains("**Determinism: not claimed.**"), markdown);
        assertTrue(markdown.contains("observed: submit voidcraft:weapon.request_fire ACCEPTED -> APPLIED"), markdown);
        BugRecording shorter = new BugRecording("s", "NORMAL", 0);
        assertEquals(ReplayComparison.Verdict.UNOBSERVED,
                ReplayComparison.compare(original, shorter).rows().get(0).verdict());
    }

    @Test
    void aWithheldPayloadIsNeitherAStepNorReplayed() {
        BugRecording recording = fight("APPLIED", "");
        recording.add(client("payload", 90, 9, Map.of("channel", "voidcraft:lumen_request", "bytes", "7",
                "withheld", "true")));
        recording.add(client("payload", 95, 10, Map.of("channel", "voidcraft:seat_command", "bytes", "3",
                "withheld", "false", "data", "AQID")));
        List<OutcomeChains.Chain> chains = OutcomeChains.of(recording);
        assertEquals(4, chains.size());
        assertEquals("voidcraft:seat_command", chains.get(3).action().field("channel"));
        assertFalse(BugReportText.steps(recording).contains("lumen_request"));
        assertTrue(BugReportText.gaps(recording).stream().anyMatch(gap -> gap.startsWith("1 withheld payloads")));
    }

    @Test
    void aFullRecordingCountsWhatItDrops() {
        BugRecording recording = new BugRecording("r", "NORMAL", 0);
        for (int index = 0; index < BugRecording.MAX_EVENTS + 5; index++) {
            recording.add(client("perf.client", index, 0, Map.of()));
        }
        assertEquals(BugRecording.MAX_EVENTS, recording.events().size());
        assertEquals(5, recording.dropped());
    }

    private static BugRecording fight(String drained, String reason) {
        BugRecording recording = new BugRecording("2026-11-07_120000", "NORMAL", 0);
        recording.add(new RecordedEvent(RecordedEvent.SERVER, "server.snapshot", 0, 5, 100, 0, Map.of(
                "player", "Pilot", "dimension", "minecraft:overworld", "pos", "1.00 64.00 2.00", "rot", "0.0 0.0",
                "gamemode", "creative", "vehicle", "none", "sessions", "none", "spawned", "none")));
        recording.add(client("use.block", 10, 1, Map.of("block", "voidcraft:tactical_console",
                "block_pos", "10 64 3", "face", "north", "player_pos", "10.5 64 5.5", "player_rot", "180 10")));
        recording.add(client("screen.open", 12, 0, Map.of("screen", "TacticalConsoleScreen")));
        recording.add(client("button", 40, 2, Map.of("button", "32", "screen", "TacticalConsoleScreen")));
        recording.add(new RecordedEvent(RecordedEvent.SERVER, "server.button", 41, 900, 140, 2, Map.of(
                "console", "voidcraft:tactical", "station", "StationId[value=4]", "ship", "ship#9")));
        recording.add(new RecordedEvent(RecordedEvent.SERVER, "server.submit", 41, 900, 140, 2, Map.of(
                "session", "3", "sequence", "17", "kind", "voidcraft:weapon.request_fire", "status", "ACCEPTED",
                "reason", "", "attributed", "press")));
        Map<String, String> drain = new LinkedHashMap<>();
        drain.put("session", "3");
        drain.put("sequence", "17");
        drain.put("kind", "voidcraft:weapon.request_fire");
        drain.put("status", drained);
        drain.put("reason", reason);
        recording.add(new RecordedEvent(RecordedEvent.SERVER, "server.drain", 42, 950, 141, 0, drain));
        recording.add(new RecordedEvent(RecordedEvent.SERVER, "server.fire_result", 43, 1000, 142, 0, Map.of(
                "kind", "fire", "ship", "ship#9", "result", "MISS out of range 412.5m")));
        recording.add(client("mark", 60, 0, Map.of("incident", "1", "after_action", "2",
                "expected", "the phaser fires", "observed", "nothing happens")));
        recording.add(client("screen.close", 80, 0, Map.of("screen", "TacticalConsoleScreen")));
        return recording;
    }

    private static RecordedEvent client(String kind, long tick, long action, Map<String, String> fields) {
        return new RecordedEvent(RecordedEvent.CLIENT, kind, tick, tick * 50, -1, action, fields);
    }
}
