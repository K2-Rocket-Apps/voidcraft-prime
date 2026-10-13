package dev.voidcraft.bootstrap.match;

import java.util.EnumMap;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * How a match ended, with the cause in words.
 *
 * @param kind which way it ended
 * @param winner the side that won, for {@link Kind#VICTORY} only
 * @param cause what decided it, from committed state
 * @param tick the Voidcraft tick it was decided on
 */
public record MatchResult(Kind kind, Optional<MatchSide> winner, String cause, long tick) {

    /** Which way a match ended. */
    public enum Kind {
        /** One side was still in when the other went out (ADR-0120 D4 rule 2). */
        VICTORY,
        /** Both sides went out on one tick, or the time limit fell with both in (rules 3 and 4). */
        DRAW,
        /** No participant was connected for the abandonment window (rule 6): no winner is recorded. */
        ABANDONED,
        /** An operator aborted it. */
        ABORTED,
        /** A step threw or stalled past its watchdog; the match reset itself. */
        FAILED
    }

    /** What a match's result means for one side. */
    public enum Verdict {
        VICTORY,
        DEFEAT,
        DRAW,
        NONE
    }

    public MatchResult {
        Objects.requireNonNull(kind, "kind");
        Objects.requireNonNull(winner, "winner");
        Objects.requireNonNull(cause, "cause");
        if ((kind == Kind.VICTORY) != winner.isPresent()) {
            throw new IllegalArgumentException("a victory, and only a victory, names a winner");
        }
    }

    /**
     * @param side a side
     * @return what this result is for it
     */
    public Verdict verdict(MatchSide side) {
        return switch (kind) {
            case VICTORY -> winner.orElseThrow() == side ? Verdict.VICTORY : Verdict.DEFEAT;
            case DRAW -> Verdict.DRAW;
            case ABANDONED, ABORTED, FAILED -> Verdict.NONE;
        };
    }

    /** @return every side's verdict */
    public Map<MatchSide, Verdict> verdicts() {
        Map<MatchSide, Verdict> all = new EnumMap<>(MatchSide.class);
        for (MatchSide side : MatchSide.values()) {
            all.put(side, verdict(side));
        }
        return all;
    }

    /** @return the result in one line */
    public String describe() {
        return switch (kind) {
            case VICTORY -> "VICTORY for " + winner.orElseThrow().title() + ", DEFEAT for "
                    + winner.orElseThrow().other().title() + ": " + cause;
            case DRAW -> "DRAW: " + cause;
            case ABANDONED -> "ABANDONED, no winner: " + cause;
            case ABORTED -> "ABORTED: " + cause;
            case FAILED -> "FAILED: " + cause;
        };
    }
}
