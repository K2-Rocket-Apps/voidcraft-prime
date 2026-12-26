package dev.voidcraft.client.gravity;

import dev.voidcraft.model.space.ModelPoint;
import java.util.Objects;
import java.util.Optional;

/**
 * Where the server last put a crew member's feet in a ship's own frame, until they stand there (ADR-0079).
 *
 * <p>Her transform and the blocks of her deck reach a client after its word: somebody logging in aboard her waits a
 * second or two for them. Until both are here the place is kept, since the world point they were put at is hers of
 * that moment only.
 */
public final class PlacedFeet {

    /** What to do about the place this tick. */
    public enum Step {
        /** There is none on that ship. */
        NONE,
        /** Nothing: they stay where they are until she is here. */
        WAIT,
        /** Carry them with her at the place, until her deck is here. */
        CARRY,
        /** Stand them there. */
        BOARD
    }

    private Optional<ModelPoint> feet = Optional.empty();
    private long ship;

    /**
     * @param on the ship's engine id
     * @param at where their feet were put, in her frame
     */
    public void put(long on, ModelPoint at) {
        ship = on;
        feet = Optional.of(Objects.requireNonNull(at, "at"));
    }

    /** They were put somewhere else, or stand there now. */
    public void forget() {
        feet = Optional.empty();
    }

    /**
     * @param holding the engine id of the ship whose field holds them
     * @return where they were put on her, empty when they were not
     */
    public Optional<ModelPoint> on(long holding) {
        return ship == holding ? feet : Optional.empty();
    }

    /**
     * @param holding the engine id of the ship whose field holds them
     * @return where they fly with her while they wait, empty when they wait for nothing
     */
    public Optional<ModelPoint> carried(long holding) {
        return on(holding);
    }

    /**
     * @param holding the engine id of the ship whose field holds them
     * @param here whether her transform is known here
     * @param deck whether the blocks under the place are here
     * @return what to do
     */
    public Step step(long holding, boolean here, boolean deck) {
        if (on(holding).isEmpty()) {
            return Step.NONE;
        }
        if (!here) {
            return Step.WAIT;
        }
        return deck ? Step.BOARD : Step.CARRY;
    }
}
