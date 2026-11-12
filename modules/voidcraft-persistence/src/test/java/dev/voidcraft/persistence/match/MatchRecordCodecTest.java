package dev.voidcraft.persistence.match;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.match.MatchResults;
import dev.voidcraft.model.match.MatchResults.ActorRow;
import dev.voidcraft.model.match.MatchResults.Award;
import dev.voidcraft.model.match.MatchResults.Family;
import dev.voidcraft.model.match.MatchResults.Health;
import dev.voidcraft.model.match.MatchResults.Role;
import dev.voidcraft.model.match.MatchResults.ShipRow;
import dev.voidcraft.model.match.MatchResults.SideRow;
import dev.voidcraft.model.match.MatchResults.TickStats;
import dev.voidcraft.model.match.MatchResults.Timings;
import dev.voidcraft.model.match.MatchResults.Totals;
import dev.voidcraft.model.match.MatchResults.WeaponCount;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class MatchRecordCodecTest {

    private final MatchRecordCodec codec = new MatchRecordCodec();

    @Test
    @DisplayName("schema 2 JSON round-trips escaped Unicode, long damage, roles, and every weapon family")
    void roundTripsReadableFullResults() {
        MatchResults original = sample(UUID.fromString("a0eebc99-9c0b-4ef8-bb6d-6bb9bd380a11"), 75_000_000_123L);

        byte[] encoded = codec.encode(original);
        String json = new String(encoded, StandardCharsets.UTF_8);

        assertTrue(json.startsWith("{"));
        assertTrue(json.contains("\"schemaVersion\":2"));
        assertTrue(json.contains("\"health\":null"));
        assertTrue(json.contains("\\\"Élan\\\""));
        assertEquals(original, codec.decode(encoded));
    }

    @Test
    void readsARecordWrittenBeforeHealthLogging() {
        byte[] original = """
                {"schemaVersion":1,"matchId":"a0eebc99-9c0b-4ef8-bb6d-6bb9bd380a11","definition":"fleet",
                "outcome":"DRAW","cause":"time limit","winner":-1,"participants":[],"ships":[],"actors":[],
                "sides":[],"awards":[],"timings":{"setupTicks":50,"liveTicks":200,"resetTicks":10},
                "ticks":{"samples":200,"p50Nanos":100,"p95Nanos":500,"p99Nanos":700,"maxNanos":900}}
                """.getBytes(StandardCharsets.UTF_8);

        MatchResults decoded = codec.decode(original);

        assertEquals(Optional.empty(), decoded.health());
        assertEquals(new Timings(50, 200, 10), decoded.timings());
        assertEquals(new TickStats(200, 100, 500, 700, 900), decoded.ticks());
    }

    @Test
    void theLogAndRecordCarryTheSameHealthMeasurements() {
        UUID id = UUID.fromString("a0eebc99-9c0b-4ef8-bb6d-6bb9bd380a11");
        MatchResults result = withHealth(sample(id, 10L));
        byte[] archive = codec.encode(result);
        String json = new String(archive, StandardCharsets.UTF_8);
        String logPayload = MatchRecordCodec.healthSummary(result);
        String health = "\"health\":{\"setupNanos\":5000000,\"resetNanos\":1000000,\"cantKeepUpCount\":2,"
                + "\"playerCount\":2,\"leftoversFound\":1,\"leftovers\":[\"1 crew entity\"]}";

        assertTrue(json.contains(health));
        assertTrue(logPayload.contains(health));
        assertTrue(logPayload.contains(json.substring(json.indexOf("\"timings\""), json.indexOf("\"health\""))));
        assertTrue(logPayload.contains("\"matchId\":\"" + id + "\",\"outcome\":\"VICTORY\",\"winner\":1"));
        assertEquals(result, codec.decode(archive));
    }

    @Test
    @DisplayName("unknown schema versions, malformed JSON, duplicate keys, and oversized bytes are refused")
    void refusesInvalidDocuments() {
        assertThrows(IllegalArgumentException.class, () -> codec.decode(
                "{\"schemaVersion\":3}".getBytes(StandardCharsets.UTF_8)));
        assertThrows(IllegalArgumentException.class,
                () -> codec.decode("{\"schemaVersion\":1".getBytes(StandardCharsets.UTF_8)));
        assertThrows(IllegalArgumentException.class,
                () -> codec.decode("{\"schemaVersion\":1,\"schemaVersion\":1}".getBytes(StandardCharsets.UTF_8)));
        assertThrows(IllegalArgumentException.class, () -> codec.decode(new byte[256 * 1024 + 1]));
    }

    static MatchResults withHealth(MatchResults result) {
        return new MatchResults(result.matchId(), result.definition(), result.outcome(), result.cause(),
                result.winner(), result.participants(), result.ships(), result.actors(), result.sides(),
                result.awards(), result.timings(), result.ticks(),
                Optional.of(new Health(5_000_000, 1_000_000, 2, 2, List.of("1 crew entity"))));
    }

    static MatchResults sample(UUID id, long hullDealt) {
        Totals totals = new Totals(1_234_567L, hullDealt, 765_432L, 2_345_678L,
                2, 1, 3, 1, 5, 9_876L,
                List.of(new WeaponCount(Family.BEAM, 45, 32), new WeaponCount(Family.SPINAL, 2, 1),
                        new WeaponCount(Family.TORPEDO, 11, 9), new WeaponCount(Family.MISSILE, 7, 4),
                        new WeaponCount(Family.OTHER, 1, 1)));
        return new MatchResults(id, "mission \"Élan\" 🛰", "VICTORY", "OBJECTIVE_COMPLETE", 1,
                List.of(UUID.fromString("00000000-0000-0000-0000-000000000001"),
                        UUID.fromString("00000000-0000-0000-0000-000000000002")),
                List.of(new ShipRow(0, "Aster's Wake", 0, "DESTROYED", totals),
                        new ShipRow(1, "Nacre \u2604", 1, "OPERATIONAL", totals)),
                List.of(new ActorRow(81L, Optional.of(UUID.fromString("00000000-0000-0000-0000-000000000001")),
                                "Élan \"Ace\"", false, 0, 0, totals,
                                Map.of(Role.CAPTAIN, 12L, Role.TACTICAL, 30L, Role.ENGINEERING, 5L)),
                        new ActorRow(82L, Optional.empty(), "AI Gunner", true, 1, 1, totals,
                                Map.of(Role.TACTICAL, 9L, Role.HELM, 4L))),
                List.of(new SideRow(0, totals), new SideRow(1, totals)),
                List.of(new Award("Combat MVP", 0), new Award("Engineering MVP", 1)),
                new Timings(120L, 4_321L, 88L), new TickStats(4_529L, 41_000L, 48_000L, 57_000L, 91_000L));
    }
}
