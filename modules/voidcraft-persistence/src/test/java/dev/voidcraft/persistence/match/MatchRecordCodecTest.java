package dev.voidcraft.persistence.match;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.match.MatchResults;
import dev.voidcraft.model.match.MatchResults.ActorRow;
import dev.voidcraft.model.match.MatchResults.Award;
import dev.voidcraft.model.match.MatchResults.Family;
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
    @DisplayName("schema 1 JSON round-trips escaped Unicode, long damage, roles, and every weapon family")
    void roundTripsReadableFullResults() {
        MatchResults original = sample(UUID.fromString("a0eebc99-9c0b-4ef8-bb6d-6bb9bd380a11"), 75_000_000_123L);

        byte[] encoded = codec.encode(original);
        String json = new String(encoded, StandardCharsets.UTF_8);

        assertTrue(json.startsWith("{"));
        assertTrue(json.contains("\"schemaVersion\":1"));
        assertTrue(json.contains("\\\"Élan\\\""));
        assertEquals(original, codec.decode(encoded));
    }

    @Test
    @DisplayName("unknown schema versions, malformed JSON, duplicate keys, and oversized bytes are refused")
    void refusesInvalidDocuments() {
        assertThrows(IllegalArgumentException.class, () -> codec.decode(
                "{\"schemaVersion\":2}".getBytes(StandardCharsets.UTF_8)));
        assertThrows(IllegalArgumentException.class,
                () -> codec.decode("{\"schemaVersion\":1".getBytes(StandardCharsets.UTF_8)));
        assertThrows(IllegalArgumentException.class,
                () -> codec.decode("{\"schemaVersion\":1,\"schemaVersion\":1}".getBytes(StandardCharsets.UTF_8)));
        assertThrows(IllegalArgumentException.class, () -> codec.decode(new byte[256 * 1024 + 1]));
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
