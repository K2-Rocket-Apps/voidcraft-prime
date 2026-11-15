package dev.voidcraft.model.match;

import java.nio.charset.StandardCharsets;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/** Immutable, bounded server record, frozen before a match's ships and occupants are reset. */
public record MatchResults(UUID matchId, String definition, String outcome, String cause, int winner,
        List<UUID> participants, List<ShipRow> ships, List<ActorRow> actors, List<SideRow> sides,
        List<Award> awards, Timings timings, TickStats ticks, Optional<Health> health) {
    public static final int MAX_SHIPS = 4;
    public static final int MAX_ACTORS = 64;
    public static final int MAX_PARTICIPANTS = 32;
    public static final int MAX_AWARDS = 4;

    /** Creates a result before reset or from an archive that predates the operator health summary. */
    public MatchResults(UUID matchId, String definition, String outcome, String cause, int winner,
            List<UUID> participants, List<ShipRow> ships, List<ActorRow> actors, List<SideRow> sides,
            List<Award> awards, Timings timings, TickStats ticks) {
        this(matchId, definition, outcome, cause, winner, participants, ships, actors, sides, awards, timings,
                ticks, Optional.empty());
    }

    public MatchResults {
        Objects.requireNonNull(matchId, "matchId");
        text(definition, 256);
        text(outcome, 32);
        text(cause, 1024);
        if (!List.of("VICTORY", "DRAW", "ABANDONED", "ABORTED", "FAILED").contains(outcome)
                || winner < -1 || winner > 1 || outcome.equals("VICTORY") != (winner >= 0)) {
            throw new IllegalArgumentException("invalid match outcome or winner");
        }
        participants = bounded(participants, MAX_PARTICIPANTS);
        ships = bounded(ships, MAX_SHIPS);
        actors = bounded(actors, MAX_ACTORS);
        sides = bounded(sides, 2);
        awards = bounded(awards, MAX_AWARDS);
        Objects.requireNonNull(timings, "timings");
        Objects.requireNonNull(ticks, "ticks");
        Objects.requireNonNull(health, "health");
        if (health.isPresent() && health.orElseThrow().playerCount() != participants.size()) {
            throw new IllegalArgumentException("health player count must equal the match roster size");
        }
        unique(participants);
        unique(actors.stream().map(ActorRow::key).toList());
        unique(sides.stream().map(SideRow::side).toList());
        for (int index = 0; index < ships.size(); index++) {
            if (ships.get(index).index() != index) {
                throw new IllegalArgumentException("ship display indices must be contiguous");
            }
        }
        for (ActorRow actor : actors) {
            if (actor.ship() >= ships.size() || (actor.ship() >= 0
                    && actor.side() != ships.get(actor.ship()).side())) {
                throw new IllegalArgumentException("actor ship or side is outside the roster");
            }
        }
        for (Award award : awards) {
            if (award.actorIndex() >= actors.size()) {
                throw new IllegalArgumentException("award actor is outside the roster");
            }
        }
    }

    public enum Family { BEAM, SPINAL, TORPEDO, MISSILE, OTHER }

    public enum Role { CAPTAIN, HELM, TACTICAL, OPERATIONS, SCIENCE, DAMAGE_CONTROL, ENGINEERING, OTHER }

    public record ShipRow(int index, String name, int side, String status, Totals totals) {
        public ShipRow {
            if (index < 0 || index >= MAX_SHIPS) {
                throw new IllegalArgumentException("ship display index is outside the roster");
            }
            text(name, 256);
            text(status, 64);
            MatchResults.side(side);
            Objects.requireNonNull(totals, "totals");
        }
    }

    public record ActorRow(long key, Optional<UUID> player, String name, boolean ai, int ship, int side,
            Totals totals, Map<Role, Long> roleTicks) {
        public ActorRow {
            Objects.requireNonNull(player, "player");
            text(name, 256);
            if (ship < -1 || ship >= MAX_SHIPS || side < -1 || side > 1
                    || (ship == -1) != (side == -1)) {
                throw new IllegalArgumentException("actor assignment is outside the roster");
            }
            Objects.requireNonNull(totals, "totals");
            roleTicks = Map.copyOf(roleTicks);
            roleTicks.values().forEach(MatchResults::nonnegative);
        }
    }

    public record SideRow(int side, Totals totals) {
        public SideRow {
            MatchResults.side(side);
            Objects.requireNonNull(totals, "totals");
        }
    }

    public record Award(String title, int actorIndex) {
        public Award {
            text(title, 128);
            if (actorIndex < 0 || actorIndex >= MAX_ACTORS) {
                throw new IllegalArgumentException("award actor is outside the roster");
            }
        }
    }

    public record Timings(long setupTicks, long liveTicks, long resetTicks) {
        public Timings {
            nonnegative(setupTicks);
            nonnegative(liveTicks);
            nonnegative(resetTicks);
        }
    }

    public record TickStats(long samples, long p50Nanos, long p95Nanos, long p99Nanos, long maxNanos) {
        public TickStats {
            nonnegative(samples);
            nonnegative(p50Nanos);
            if (p50Nanos > p95Nanos || p95Nanos > p99Nanos || p99Nanos > maxNanos) {
                throw new IllegalArgumentException("tick percentiles must be ordered");
            }
        }
    }

    /** Operator-only measurements and the findings from the final reset inspection. */
    public record Health(long setupNanos, long resetNanos, long cantKeepUpCount, int playerCount,
            List<String> leftovers) {
        public static final int MAX_LEFTOVER_FINDINGS = 16;
        public static final int MAX_FINDING_BYTES = 512;

        public Health {
            nonnegative(setupNanos);
            nonnegative(resetNanos);
            nonnegative(cantKeepUpCount);
            if (playerCount < 0 || playerCount > MAX_PARTICIPANTS) {
                throw new IllegalArgumentException("health player count is outside the roster bound");
            }
            leftovers = bounded(leftovers, MAX_LEFTOVER_FINDINGS);
            leftovers.forEach(finding -> text(finding, MAX_FINDING_BYTES));
        }
    }

    public record Totals(long shieldDealt, long hullDealt, long shieldTaken, long hullTaken,
            int kills, int assists, int disables, int destructions, int repairs, long aliveTicks,
            List<WeaponCount> weapons) {
        public Totals {
            nonnegative(shieldDealt);
            nonnegative(hullDealt);
            nonnegative(shieldTaken);
            nonnegative(hullTaken);
            nonnegative(kills);
            nonnegative(assists);
            nonnegative(disables);
            nonnegative(destructions);
            nonnegative(repairs);
            nonnegative(aliveTicks);
            weapons = bounded(weapons, Family.values().length);
            unique(weapons.stream().map(WeaponCount::family).toList());
        }

        public static Totals zero() {
            return new Totals(0, 0, 0, 0, 0, 0, 0, 0, 0, 0, List.of());
        }
    }

    public record WeaponCount(Family family, int shots, int hits) {
        public WeaponCount {
            Objects.requireNonNull(family, "family");
            nonnegative(shots);
            nonnegative(hits);
        }
    }

    private static void side(int side) {
        if (side < 0 || side > 1) {
            throw new IllegalArgumentException("side must be zero or one");
        }
    }

    private static void nonnegative(long value) {
        if (value < 0) {
            throw new IllegalArgumentException("match counters cannot be negative");
        }
    }

    private static <T> List<T> bounded(List<T> list, int max) {
        if (list.size() > max) {
            throw new IllegalArgumentException("match roster exceeds its bound");
        }
        return List.copyOf(list);
    }

    private static void unique(List<?> values) {
        if (new HashSet<>(values).size() != values.size()) {
            throw new IllegalArgumentException("duplicate match row");
        }
    }

    /** Validates complete UTF-8 text; malformed surrogate pairs cannot enter an archive. */
    private static void text(String value, int maxBytes) {
        Objects.requireNonNull(value, "text");
        for (int index = 0; index < value.length(); index++) {
            char character = value.charAt(index);
            if (Character.isHighSurrogate(character)) {
                if (++index >= value.length() || !Character.isLowSurrogate(value.charAt(index))) {
                    throw new IllegalArgumentException("unpaired surrogate");
                }
            } else if (Character.isLowSurrogate(character)) {
                throw new IllegalArgumentException("unpaired surrogate");
            }
        }
        if (value.getBytes(StandardCharsets.UTF_8).length > maxBytes) {
            throw new IllegalArgumentException("match text exceeds its byte bound");
        }
    }
}
