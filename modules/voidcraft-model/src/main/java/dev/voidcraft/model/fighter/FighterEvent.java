package dev.voidcraft.model.fighter;

import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import java.util.Objects;

/**
 * Something the server decided in the fighter arena.
 *
 * @param kind what happened
 * @param subject the drone or ring it is about; 0 for the pilot
 * @param at where
 * @param velocity a shot's velocity; zero for the rest
 * @param amount damage, a lap's ticks or a wave's number
 */
public record FighterEvent(Kind kind, int subject, WorldPoint at, WorldVector velocity, double amount) {

    /** Every kind of event. */
    public enum Kind {
        /** The pilot's shot hit a drone. */
        HIT,
        /** ... and destroyed it. */
        KILL,
        /** A drone fired. */
        DRONE_SHOT,
        /** A drone's shot hit the pilot. */
        STRUCK,
        /** The pilot was shot down, and flies on with a whole ship after a moment. */
        DOWN,
        /** The next ring was flown through. */
        RING,
        /** The course was finished. */
        LAP,
        /** A new wave or duel began. */
        WAVE,
        /** A flip began. */
        FLIP
    }

    public FighterEvent {
        Objects.requireNonNull(kind, "kind");
        Objects.requireNonNull(at, "at");
        Objects.requireNonNull(velocity, "velocity");
    }

    public FighterEvent(Kind kind, int subject, WorldPoint at, double amount) {
        this(kind, subject, at, WorldVector.ZERO, amount);
    }
}
