package dev.voidcraft.bootstrap.match;

import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * What one match is, as data (ADR-0120): its sides and the hull of every ship on each, the seats each hull offers,
 * how long each stage of the match may last, and the rule that ends it. The runtime reads nothing else, so a
 * second definition is a second value of this record, not new code.
 *
 * <p>Every length is in Voidcraft ticks (ADR-0059), so a developer timescale slows a match with everything else.
 *
 * @param id the definition's name, in logs and status
 * @param title the name announced to participants
 * @param sides each side's hulls, in slot order; both sides the same count, 1 or 2 (ADR-0120 D2)
 * @param outcome the rule that decides the match
 * @param countdownTicks how long the built battlefield waits before the match goes live
 * @param timeLimitTicks the time limit (D6: 15 min)
 * @param repairWindowTicks how long a side with no operational ship has to bring one back (D4: 60 s)
 * @param resultsTicks how long the result is held before the reset (D6: 30 s)
 * @param abandonTicks how long a live match may have no participant connected before it is abandoned (D4 rule 6)
 * @param stagingWatchdogTicks the longest staging may take before the match is reset as stalled
 * @param resetWatchdogTicks the longest the reset may wait for its ships to be gone before it reports what is left
 *     and returns to idle anyway
 */
public record MatchDefinition(
        String id,
        String title,
        Map<MatchSide, List<MatchHull>> sides,
        OutcomeRule outcome,
        int countdownTicks,
        int timeLimitTicks,
        int repairWindowTicks,
        int resultsTicks,
        int abandonTicks,
        int stagingWatchdogTicks,
        int resetWatchdogTicks) {

    /** The outcome rules a definition may name. */
    public enum OutcomeRule {
        /** ADR-0120 D4: last side with an operational ship, a repair window, a time-limit draw. */
        LAST_SIDE_OPERATIONAL
    }

    /** The most ships a side fields (ADR-0120 D2). */
    public static final int MAX_SHIPS_PER_SIDE = 2;

    /** ADR-0120 D6: 15 minutes. */
    public static final int TIME_LIMIT_TICKS = 18_000;
    /** ADR-0120 D4 rule 1: 60 s. */
    public static final int REPAIR_WINDOW_TICKS = 1_200;
    /** ADR-0120 D6: 30 s of results. */
    public static final int RESULTS_TICKS = 600;
    /** ADR-0120 D4 rule 6: 60 s with nobody connected. */
    public static final int ABANDON_TICKS = 1_200;
    /** ADR-0122: 10 s from built to live. */
    public static final int COUNTDOWN_TICKS = 200;
    /**
     * ADR-0122: three minutes for staging, twice ADR-0120 D6's 90 s setup target, so a slow but moving build is not
     * cut off while a stalled one is not waited on forever. Each step's own watchdog usually fires first.
     */
    public static final int STAGING_WATCHDOG_TICKS = 3_600;
    /** ADR-0122: 10 s for a match's ships to be gone once the reset has deleted them. */
    public static final int RESET_WATCHDOG_TICKS = 200;

    public MatchDefinition {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(title, "title");
        Objects.requireNonNull(sides, "sides");
        Objects.requireNonNull(outcome, "outcome");
        Map<MatchSide, List<MatchHull>> copy = new EnumMap<>(MatchSide.class);
        for (MatchSide side : MatchSide.values()) {
            List<MatchHull> hulls = sides.get(side);
            if (hulls == null || hulls.isEmpty() || hulls.size() > MAX_SHIPS_PER_SIDE) {
                throw new IllegalArgumentException(side.title() + " fields 1 to " + MAX_SHIPS_PER_SIDE
                        + " ships, not " + (hulls == null ? 0 : hulls.size()));
            }
            copy.put(side, List.copyOf(hulls));
        }
        if (copy.get(MatchSide.A).size() != copy.get(MatchSide.B).size()) {
            throw new IllegalArgumentException("both sides field the same number of ships (ADR-0120 D2)");
        }
        sides = Map.copyOf(copy);
        positive("countdown", countdownTicks);
        positive("time limit", timeLimitTicks);
        positive("repair window", repairWindowTicks);
        positive("results", resultsTicks);
        positive("abandonment", abandonTicks);
        positive("staging watchdog", stagingWatchdogTicks);
        positive("reset watchdog", resetWatchdogTicks);
    }

    private static void positive(String what, int ticks) {
        if (ticks < 1) {
            throw new IllegalArgumentException("the " + what + " is at least one tick, not " + ticks);
        }
    }

    /**
     * The first definition: the alpha fleet battle (ADR-0120). One ship a side is a mirror of Endeavours; two a side
     * gives each side an Endeavour and a Strake. ADR-0120 D3 leaves the pairings to #323; these are the runtime's
     * defaults until it decides them.
     *
     * @param shipsPerSide 1 or 2
     * @return the definition
     */
    public static MatchDefinition alphaFleetBattle(int shipsPerSide) {
        List<MatchHull> fleet = switch (shipsPerSide) {
            case 1 -> List.of(MatchHull.ENDEAVOUR);
            case 2 -> List.of(MatchHull.ENDEAVOUR, MatchHull.STRAKE);
            default -> throw new IllegalArgumentException("a side fields 1 or 2 ships, not " + shipsPerSide);
        };
        return new MatchDefinition("alpha-fleet-battle", "FLEET BATTLE", Map.of(MatchSide.A, fleet, MatchSide.B, fleet),
                OutcomeRule.LAST_SIDE_OPERATIONAL, COUNTDOWN_TICKS, TIME_LIMIT_TICKS, REPAIR_WINDOW_TICKS,
                RESULTS_TICKS, ABANDON_TICKS, STAGING_WATCHDOG_TICKS, RESET_WATCHDOG_TICKS);
    }

    /** @return how many ships each side fields */
    public int shipsPerSide() {
        return sides.get(MatchSide.A).size();
    }

    /** @return every seat both sides' hulls offer (ADR-0120 D2) */
    public int seats() {
        return sides.values().stream().flatMap(List::stream).mapToInt(MatchHull::seats).sum();
    }

    /**
     * @param ticks the new time limit
     * @return this definition with it
     */
    public MatchDefinition withTimeLimitTicks(int ticks) {
        return new MatchDefinition(id, title, sides, outcome, countdownTicks, ticks, repairWindowTicks, resultsTicks,
                abandonTicks, stagingWatchdogTicks, resetWatchdogTicks);
    }

    /**
     * @param countdown the countdown
     * @param results the results hold
     * @return this definition with them
     */
    public MatchDefinition withPacing(int countdown, int results) {
        return new MatchDefinition(id, title, sides, outcome, countdown, timeLimitTicks, repairWindowTicks, results,
                abandonTicks, stagingWatchdogTicks, resetWatchdogTicks);
    }

    /**
     * @param ticks the staging watchdog
     * @return this definition with it
     */
    public MatchDefinition withStagingWatchdogTicks(int ticks) {
        return new MatchDefinition(id, title, sides, outcome, countdownTicks, timeLimitTicks, repairWindowTicks,
                resultsTicks, abandonTicks, ticks, resetWatchdogTicks);
    }
}
