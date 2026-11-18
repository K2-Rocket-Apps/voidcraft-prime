package dev.voidcraft.bootstrap.match;

import dev.voidcraft.model.combat.ShipCombatStatus;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalLong;

/**
 * ADR-0120 D4's match outcome, as a function of each match ship's ADR-0121 status and the Voidcraft tick.
 *
 * <ol>
 *   <li>When none of a side's ships is {@code OPERATIONAL}, its repair window opens. A ship of the side that
 *       returns to {@code OPERATIONAL} inside it closes it. When it runs out, or every ship of the side is
 *       {@code DESTROYED}, the side is out.
 *   <li>When exactly one side is still in, it wins.
 *   <li>When both go out on the same tick, it is a draw.
 *   <li>At the time limit with both sides in, it is a draw.
 * </ol>
 *
 * <p>Rule 6 (abandonment) is the runtime's, because it reads who is connected, not the ships. This class holds
 * only the two windows' opening ticks; it reads nothing and is evaluated over at most four ships a tick.
 */
public final class MatchOutcomeRule {

    /**
     * One match ship as the rule reads it.
     *
     * @param name the ship's match name
     * @param side its side
     * @param status its status; a ship whose hull is gone is {@code DESTROYED}
     * @param cause the status's cause in words, for the result line; empty while operational
     */
    public record Standing(String name, MatchSide side, ShipCombatStatus status, String cause) {
        public Standing {
            Objects.requireNonNull(name, "name");
            Objects.requireNonNull(side, "side");
            Objects.requireNonNull(status, "status");
            Objects.requireNonNull(cause, "cause");
        }
    }

    private final long liveSince;
    private int timeLimitTicks;
    private final int repairWindowTicks;
    private final Map<MatchSide, Long> windowSince = new EnumMap<>(MatchSide.class);

    /**
     * @param liveSince the Voidcraft tick the match went live
     * @param timeLimitTicks the time limit (ADR-0120 D6)
     * @param repairWindowTicks the repair window (ADR-0120 D4 rule 1)
     */
    public MatchOutcomeRule(long liveSince, int timeLimitTicks, int repairWindowTicks) {
        if (timeLimitTicks < 1 || repairWindowTicks < 1) {
            throw new IllegalArgumentException("the time limit and the repair window are at least a tick");
        }
        this.liveSince = liveSince;
        this.timeLimitTicks = timeLimitTicks;
        this.repairWindowTicks = repairWindowTicks;
    }

    int timeLimitTicks() {
        return timeLimitTicks;
    }

    /** Moves the deadline without reopening any side's repair window. */
    void extend(int ticks) {
        timeLimitTicks = Math.addExact(timeLimitTicks, ticks);
    }

    /**
     * @param side a side
     * @return the tick its repair window opened, while it is open
     */
    public OptionalLong windowSince(MatchSide side) {
        Long since = windowSince.get(side);
        return since == null ? OptionalLong.empty() : OptionalLong.of(since);
    }

    /**
     * Applies the rule for one tick.
     *
     * @param now the Voidcraft tick
     * @param ships every match ship, both sides
     * @return the result once the match is decided; empty while it goes on
     */
    public Optional<MatchResult> evaluate(long now, List<Standing> ships) {
        Objects.requireNonNull(ships, "ships");
        Map<MatchSide, String> out = new EnumMap<>(MatchSide.class);
        for (MatchSide side : MatchSide.values()) {
            List<Standing> fleet = ships.stream().filter(ship -> ship.side() == side).toList();
            if (fleet.isEmpty()) {
                out.put(side, side.title() + " has no ship");
                continue;
            }
            if (fleet.stream().allMatch(ship -> ship.status() == ShipCombatStatus.DESTROYED)) {
                out.put(side, "every ship of " + side.title() + " is DESTROYED (" + describe(fleet) + ")");
                continue;
            }
            if (fleet.stream().anyMatch(ship -> ship.status() == ShipCombatStatus.OPERATIONAL)) {
                windowSince.remove(side);
                continue;
            }
            long since = windowSince.computeIfAbsent(side, opened -> now);
            if (now - since >= repairWindowTicks) {
                out.put(side, String.format(Locale.ROOT, "no ship of %s was operational for %d s (%s)",
                        side.title(), repairWindowTicks / 20, describe(fleet)));
            }
        }
        if (out.size() == 2) {
            return Optional.of(new MatchResult(MatchResult.Kind.DRAW, Optional.empty(),
                    "both sides went out on the same tick: " + out.get(MatchSide.A) + "; " + out.get(MatchSide.B),
                    now));
        }
        if (out.size() == 1) {
            MatchSide loser = out.keySet().iterator().next();
            return Optional.of(new MatchResult(MatchResult.Kind.VICTORY, Optional.of(loser.other()),
                    out.get(loser), now));
        }
        if (now - liveSince >= timeLimitTicks) {
            return Optional.of(new MatchResult(MatchResult.Kind.DRAW, Optional.empty(), String.format(Locale.ROOT,
                    "the %d s time limit fell with both sides in", timeLimitTicks / 20), now));
        }
        return Optional.empty();
    }

    private static String describe(List<Standing> fleet) {
        List<String> parts = new ArrayList<>();
        for (Standing ship : fleet) {
            parts.add(ship.name() + " " + ship.status() + (ship.cause().isEmpty() ? "" : ", " + ship.cause()));
        }
        return String.join("; ", parts);
    }
}
