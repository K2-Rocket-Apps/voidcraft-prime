package dev.voidcraft.model.time;

/**
 * The only two things that may advance a {@link ControlVersion}.
 *
 * <p>This enum is the executable form of ADR-0002's constraint on command freshness. Revisions 2
 * through 4 of that record measured freshness against a value the solvers rewrote every tick, which
 * no client with latency could ever match; the fix is not a bigger window but a version that moves
 * only when the operator's own picture of the ship actually changed. Adding a third constant here
 * is the change that would break that, so a test asserts there are two.
 */
public enum ControlVersionCause {

    /** A command was applied against authoritative state. */
    COMMAND_APPLIED,

    /** The ship's structure changed: blocks were added, removed, damaged, or repaired. */
    STRUCTURE_CHANGED
}
