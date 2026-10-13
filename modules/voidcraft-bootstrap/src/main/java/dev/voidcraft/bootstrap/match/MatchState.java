package dev.voidcraft.bootstrap.match;

/**
 * Where the server's one match is in its life (Issue #313, ADR-0122).
 *
 * <p>{@link #IDLE} holds nothing. {@link #STAGING} builds the arena and the ships; {@link #COUNTDOWN} is the
 * built battlefield before the fight is called; {@link #LIVE} is the fight, which ends by itself on ADR-0120 D4's
 * rule; {@link #ENDED} holds the result on screen; {@link #RESETTING} gives back everything the match took and
 * waits for its ships to be gone, then returns to {@link #IDLE}. Every state but {@code IDLE} has a watchdog, and a
 * failure anywhere leads to {@code RESETTING}.
 */
public enum MatchState {
    IDLE,
    STAGING,
    COUNTDOWN,
    LIVE,
    ENDED,
    RESETTING
}
