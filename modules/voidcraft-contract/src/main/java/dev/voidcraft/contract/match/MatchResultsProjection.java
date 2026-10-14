package dev.voidcraft.contract.match;

import dev.voidcraft.model.match.MatchResults;
import dev.voidcraft.model.match.MatchResults.Award;
import dev.voidcraft.model.match.MatchResults.Role;
import dev.voidcraft.model.match.MatchResults.SideRow;
import dev.voidcraft.model.match.MatchResults.Totals;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/** Public statistical rows and an opaque match ID; no roster UUIDs, keys, provenance or server ship identities. */
public record MatchResultsProjection(UUID matchId, String definition, String outcome, String cause, int winner,
        List<ShipRow> ships, List<ActorRow> actors, List<SideRow> sides, List<Award> awards) {
    public static final int NAME_BYTES = 24;
    public static final int TEXT_BYTES = 96;
    public static final int AWARD_BYTES = 48;

    public MatchResultsProjection {
        Objects.requireNonNull(matchId, "matchId");
        boundedText(definition, TEXT_BYTES);
        boundedText(outcome, 32);
        boundedText(cause, TEXT_BYTES);
        if (!List.of("VICTORY", "DRAW", "ABANDONED", "ABORTED", "FAILED").contains(outcome)
                || winner < -1 || winner > 1 || outcome.equals("VICTORY") != (winner >= 0)) {
            throw new IllegalArgumentException("invalid public outcome");
        }
        ships = bounded(ships, MatchResults.MAX_SHIPS);
        actors = bounded(actors, MatchResults.MAX_ACTORS);
        sides = bounded(sides, 2).stream().map(row -> new SideRow(row.side(), publicTotals(row.totals()))).toList();
        awards = bounded(awards, MatchResults.MAX_AWARDS);
        for (int index = 0; index < ships.size(); index++) {
            if (ships.get(index).index() != index) {
                throw new IllegalArgumentException("noncontiguous ship display indices");
            }
        }
        for (ActorRow actor : actors) {
            if (actor.ship() >= ships.size() || (actor.ship() >= 0
                    && actor.side() != ships.get(actor.ship()).side())) {
                throw new IllegalArgumentException("invalid actor display assignment");
            }
        }
        if (sides.stream().map(SideRow::side).distinct().count() != sides.size()) {
            throw new IllegalArgumentException("duplicate public side");
        }
        sides.forEach(row -> publicTotals(row.totals()));
        for (Award award : awards) {
            boundedText(award.title(), AWARD_BYTES);
            if (award.actorIndex() >= actors.size()) {
                throw new IllegalArgumentException("invalid award display index");
            }
        }
    }

    public record ShipRow(int index, String name, int side, String status, Totals totals) {
        public ShipRow {
            new MatchResults.ShipRow(index, name, side, status, totals);
            boundedText(name, NAME_BYTES);
            boundedText(status, NAME_BYTES);
            totals = publicTotals(totals);
        }
    }

    public record ActorRow(String name, boolean ai, int ship, int side, Totals totals, Map<Role, Long> roleTicks) {
        public ActorRow {
            boundedText(name, NAME_BYTES);
            if (ship < -1 || ship >= MatchResults.MAX_SHIPS || side < -1 || side > 1
                    || (ship == -1) != (side == -1)) {
                throw new IllegalArgumentException("invalid public actor assignment");
            }
            totals = publicTotals(totals);
            roleTicks = Map.copyOf(roleTicks);
            roleTicks.values().forEach(MatchResultsProjection::publicTicks);
            roleTicks = roleTicks.entrySet().stream().filter(row -> row.getValue() != 0)
                    .collect(java.util.stream.Collectors.toUnmodifiableMap(Map.Entry::getKey, Map.Entry::getValue));
        }
    }

    /** Makes the irreversible disclosure boundary explicit; the detailed server cause stays in the archive. */
    public static MatchResultsProjection fromResults(MatchResults result) {
        Objects.requireNonNull(result, "result");
        String publicCause = switch (result.outcome()) {
            case "VICTORY" -> result.ships().stream().anyMatch(row -> row.side() != result.winner()
                            && row.status().equals("OUT_OF_BOUNDS")) ? "Opposing team stayed out of the fight"
                    : result.cause().startsWith("every ship of ") ? "All opposing ships destroyed"
                    : result.cause().startsWith("no ship of ") ? "Opposing repair window expired"
                    : "Last operational team";
            case "DRAW" -> result.cause().contains("time limit") ? "Time limit reached"
                    : result.cause().startsWith("both sides ") ? "Both teams lost operational ships" : "Match drawn";
            case "ABORTED" -> "Stopped by operator";
            case "ABANDONED" -> "No participants";
            default -> "Match setup or runtime failed";
        };
        String definitionId = result.definition().split(";", 2)[0];
        return new MatchResultsProjection(result.matchId(), display(definitionId, TEXT_BYTES),
                result.outcome(), publicCause,
                result.winner(), result.ships().stream().map(row -> new ShipRow(row.index(),
                        display(row.name(), NAME_BYTES), row.side(), display(row.status(), NAME_BYTES),
                        row.totals())).toList(),
                result.actors().stream().map(row -> new ActorRow(display(row.name(), NAME_BYTES), row.ai(),
                        row.ship(), row.side(), row.totals(), row.roleTicks())).toList(), result.sides(),
                result.awards().stream().map(row -> new Award(display(row.title(), AWARD_BYTES),
                        row.actorIndex())).toList());
    }

    /** Truncates at a Unicode code-point boundary and removes formatting/control characters. */
    private static String display(String text, int maxBytes) {
        StringBuilder result = new StringBuilder();
        int bytes = 0;
        for (int offset = 0; offset < text.length();) {
            int codePoint = text.codePointAt(offset);
            offset += Character.charCount(codePoint);
            if (codePoint >= Character.MIN_SURROGATE && codePoint <= Character.MAX_SURROGATE) {
                throw new IllegalArgumentException("unpaired surrogate in public text");
            }
            if (Character.isISOControl(codePoint) || codePoint == 0xA7
                    || Character.getType(codePoint) == Character.FORMAT) {
                continue;
            }
            String character = new String(Character.toChars(codePoint));
            int length = character.getBytes(StandardCharsets.UTF_8).length;
            if (bytes + length > maxBytes) {
                break;
            }
            result.append(character);
            bytes += length;
        }
        return result.toString();
    }

    private static Totals publicTotals(Totals totals) {
        Objects.requireNonNull(totals, "totals");
        publicTicks(totals.aliveTicks());
        return new Totals(totals.shieldDealt(), totals.hullDealt(), totals.shieldTaken(), totals.hullTaken(),
                totals.kills(), totals.assists(), totals.disables(), totals.destructions(), totals.repairs(),
                totals.aliveTicks(), totals.weapons().stream().filter(row -> row.shots() != 0 || row.hits() != 0)
                        .sorted(java.util.Comparator.comparing(MatchResults.WeaponCount::family)).toList());
    }

    private static void publicTicks(long ticks) {
        if (ticks < 0 || ticks > Integer.MAX_VALUE) {
            throw new IllegalArgumentException("public match ticks exceed the display bound");
        }
    }

    private static void boundedText(String text, int maximum) {
        Objects.requireNonNull(text, "text");
        if (!display(text, maximum).equals(text)) {
            throw new IllegalArgumentException("public match text is malformed or exceeds its display bound");
        }
    }

    private static <T> List<T> bounded(List<T> rows, int max) {
        if (rows.size() > max) {
            throw new IllegalArgumentException("public match rows exceed the display bound");
        }
        return List.copyOf(rows);
    }
}
