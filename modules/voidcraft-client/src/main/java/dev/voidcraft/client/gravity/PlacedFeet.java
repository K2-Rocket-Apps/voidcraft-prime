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
 *
 * <p>They cannot move meanwhile, so the wait has an end. The server's own word does not start it anew: a server that
 * hears nothing of them lets them go and takes them up again every second or so.
 */
public final class PlacedFeet {

    /** How long they wait for one ship: as long as the server keeps the place of somebody joining. */
    static final int WAIT_TICKS = 600;

    /** What to do about the place this tick. */
    public enum Step {
        /** There is none on that ship, or it was waited for long enough: they move like anybody else. */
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
    /** Ticks spent waiting for that ship since they last stood on one. */
    private int waited;

    /**
     * @param on the ship's engine id
     * @param at where their feet were put, in her frame
     */
    public void put(long on, ModelPoint at) {
        if (ship != on) {
            waited = 0;
        }
        ship = on;
        feet = Optional.of(Objects.requireNonNull(at, "at"));
    }

    /** @return whether this placement can spend another tick waiting for a stale transform */
    public boolean waitForTransform() {
        return step(ship, false, false) == Step.WAIT;
    }

    /** They were put somewhere else. */
    public void forget() {
        feet = Optional.empty();
    }

    /** They stand on her, or a new connection begins: whatever they wait for next, they wait for afresh. */
    public void arrived() {
        forget();
        waited = 0;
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
     * @return where they fly with her while they wait, empty when they wait for nothing or no longer
     */
    public Optional<ModelPoint> carried(long holding) {
        return waited < WAIT_TICKS ? on(holding) : Optional.empty();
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
        if (here && deck) {
            return Step.BOARD;
        }
        if (waited >= WAIT_TICKS) {
            return Step.NONE;
        }
        waited++;
        return here ? Step.CARRY : Step.WAIT;
    }
}
