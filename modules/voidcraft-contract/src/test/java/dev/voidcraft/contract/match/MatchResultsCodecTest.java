package dev.voidcraft.contract.match;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.match.MatchResults;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.EnumMap;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class MatchResultsCodecTest {
    @Test
    void maximumRosterAndEveryMaximumCounterFitAndRoundTripExactly() {
        var projected = MatchResultsProjection.fromResults(maximum());
        var projection = new MatchResultsProjection(projected.matchId(), projected.definition(),
                projected.outcome(), "c".repeat(96),
                projected.winner(), projected.ships(), projected.actors(), projected.sides(), projected.awards());
        var codec = new MatchResultsCodec();
        byte[] bytes = codec.encode(projection);
        assertTrue(bytes.length + 2 <= 12_288, "packet including Fabric length prefix: " + bytes.length);
        assertTrue(MatchResultsCodec.WORST_CASE_PACKET_BYTES <= 12_288);
        assertTrue(bytes.length + 2 <= MatchResultsCodec.WORST_CASE_PACKET_BYTES);
        assertEquals(projection, codec.decode(bytes));
        assertEquals(projected.matchId(), codec.decode(bytes).matchId());
        assertEquals(Long.MAX_VALUE, codec.decode(bytes).actors().get(0).totals().hullDealt());
    }

    @Test
    void publicProjectionCarriesNoServerIdentity() {
        var result = maximum();
        String wire = new String(new MatchResultsCodec().encode(MatchResultsProjection.fromResults(result)),
                StandardCharsets.ISO_8859_1);
        assertFalse(wire.contains(result.participants().get(0).toString()));
        assertFalse(wire.contains(result.cause()));
        byte[] encoded = new MatchResultsCodec().encode(MatchResultsProjection.fromResults(result));
        assertFalse(contains(encoded, ByteBuffer.allocate(8).putLong(result.actors().get(0).key()).array()));
        UUID participant = result.participants().get(0);
        assertFalse(contains(encoded, ByteBuffer.allocate(16).putLong(participant.getMostSignificantBits())
                .putLong(participant.getLeastSignificantBits()).array()));
        assertFalse(Arrays.stream(MatchResultsProjection.ActorRow.class.getRecordComponents())
                .anyMatch(field -> field.getName().equals("key") || field.getName().equals("player")));
        assertEquals(0, MatchResultsProjection.fromResults(result).awards().get(0).actorIndex());
    }

    @Test
    void archiveDefinitionDetailsStayOutOfThePublicProjection() {
        var result = maximum();
        var detailed = new MatchResults(result.matchId(), "fleet; hulls=private-template; loadout=private-mount",
                result.outcome(), "private component key", result.winner(), result.participants(), result.ships(),
                result.actors(), result.sides(), result.awards(), result.timings(), result.ticks());
        var projection = MatchResultsProjection.fromResults(detailed);
        assertEquals("fleet", projection.definition());
        String wire = new String(new MatchResultsCodec().encode(projection), StandardCharsets.ISO_8859_1);
        assertFalse(wire.contains("private-template"));
        assertFalse(wire.contains("private-mount"));
        assertFalse(wire.contains("private component key"));
    }

    @Test
    void safePublicReasonDistinguishesTimeLimitFromBothTeamsLost() {
        var result = maximum();
        for (var row : java.util.Map.of("the 10 s time limit fell with both sides in", "Time limit reached",
                "both sides went out on the same tick: private component", "Both teams lost operational ships")
                .entrySet()) {
            var draw = new MatchResults(result.matchId(), result.definition(), "DRAW", row.getKey(), -1,
                    result.participants(), result.ships(), result.actors(), result.sides(), result.awards(),
                    result.timings(), result.ticks());
            assertEquals(row.getValue(), MatchResultsProjection.fromResults(draw).cause());
        }
    }

    private static boolean contains(byte[] bytes, byte[] sequence) {
        for (int i = 0; i <= bytes.length - sequence.length; i++) {
            if (Arrays.equals(Arrays.copyOfRange(bytes, i, i + sequence.length), sequence)) {
                return true;
            }
        }
        return false;
    }

    @Test
    void malformedVersionTruncationTrailingBytesAndOversizeAreRefused() {
        var codec = new MatchResultsCodec();
        byte[] bytes = codec.encode(MatchResultsProjection.fromResults(maximum()));
        byte[] badVersion = bytes.clone();
        badVersion[0] = 99;
        assertThrows(IllegalArgumentException.class, () -> codec.decode(badVersion));
        assertThrows(IllegalArgumentException.class, () -> codec.decode(Arrays.copyOf(bytes, bytes.length - 1)));
        assertThrows(IllegalArgumentException.class, () -> codec.decode(Arrays.copyOf(bytes, bytes.length + 1)));
        assertThrows(IllegalArgumentException.class, () -> codec.decode(new byte[12_289]));
        var empty = new MatchResultsProjection(UUID.randomUUID(), "", "DRAW", "", -1,
                List.of(), List.of(), List.of(), List.of());
        byte[] invalidCount = codec.encode(empty);
        invalidCount[invalidCount.length - 4] = 5;
        assertThrows(IllegalArgumentException.class, () -> codec.decode(invalidCount));
        byte[] invalidUtf8 = codec.encode(new MatchResultsProjection(UUID.randomUUID(), "x", "DRAW", "", -1,
                List.of(), List.of(), List.of(), List.of()));
        invalidUtf8[18] = (byte) 0xFF;
        assertThrows(IllegalArgumentException.class, () -> codec.decode(invalidUtf8));
    }

    private static MatchResults maximum() {
        var weapons = Arrays.stream(MatchResults.Family.values())
                .map(family -> new MatchResults.WeaponCount(family, Integer.MAX_VALUE, Integer.MAX_VALUE)).toList();
        var totals = new MatchResults.Totals(Long.MAX_VALUE, Long.MAX_VALUE, Long.MAX_VALUE, Long.MAX_VALUE,
                Integer.MAX_VALUE, Integer.MAX_VALUE, Integer.MAX_VALUE, Integer.MAX_VALUE, Integer.MAX_VALUE,
                Integer.MAX_VALUE, weapons);
        var roles = new EnumMap<MatchResults.Role, Long>(MatchResults.Role.class);
        for (var role : MatchResults.Role.values()) {
            roles.put(role, (long) Integer.MAX_VALUE);
        }
        var players = new ArrayList<UUID>();
        for (int i = 0; i < 32; i++) {
            players.add(UUID.randomUUID());
        }
        var ships = new ArrayList<MatchResults.ShipRow>();
        for (int i = 0; i < 4; i++) {
            ships.add(new MatchResults.ShipRow(i, "\u4e16".repeat(80), i % 2, "s".repeat(64), totals));
        }
        var actors = new ArrayList<MatchResults.ActorRow>();
        for (int i = 0; i < 64; i++) {
            actors.add(new MatchResults.ActorRow(i + 123456789L,
                    i < 32 ? Optional.of(players.get(i)) : Optional.empty(), "\u4e16".repeat(80), i >= 32,
                    i % 4, i % 2, totals, roles));
        }
        return new MatchResults(UUID.randomUUID(), "d".repeat(256), "ABANDONED", "c".repeat(1024), -1,
                players, ships, actors, List.of(new MatchResults.SideRow(0, totals),
                        new MatchResults.SideRow(1, totals)),
                List.of(new MatchResults.Award("a".repeat(128), 0), new MatchResults.Award("b".repeat(128), 32),
                        new MatchResults.Award("c".repeat(128), 1), new MatchResults.Award("d".repeat(128), 33)),
                new MatchResults.Timings(1, Integer.MAX_VALUE, 2), new MatchResults.TickStats(1, 2, 3, 4, 5));
    }
}
