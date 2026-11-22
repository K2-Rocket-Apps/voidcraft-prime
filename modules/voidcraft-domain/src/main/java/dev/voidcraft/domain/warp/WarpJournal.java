package dev.voidcraft.domain.warp;

import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.WorldPoint;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/**
 * One ship's warp journal entry (Issue #43, ADR-0171 D5): what the runtime is about to do to her hull, or did, written
 * and acknowledged durable before the native move it names, so a crash at any point is resolved by observing where
 * the engine holds her rather than by guessing. The state machine's record says what the warp is; this says which
 * move is in hand.
 *
 * @param ship the ship
 * @param request the warp the move is for
 * @param stage the move's stage
 * @param slot her corridor slot, or -1 when she holds none
 * @param target where the move puts her anchor: the slot's centre, or her lane point
 * @param moveGeneration how many warp moves she has made, ever; a crew record names the generation it was taken at
 */
public record WarpJournal(ShipKey ship, long request, Stage stage, int slot, Optional<WorldPoint> target,
        long moveGeneration) {

    /** Where a move is. Saved by name. */
    public enum Stage {
        /** No move in hand. */
        NONE,
        /** About to move her into her corridor slot; durable before the move. */
        CORRIDOR_INTENT,
        /** She is in her corridor slot. */
        IN_CORRIDOR,
        /** About to place her at her lane point; durable before the move. */
        PLACE_INTENT
    }

    public WarpJournal {
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(stage, "stage");
        Objects.requireNonNull(target, "target");
        if (request < 0 || slot < -1 || moveGeneration < 0) {
            throw new IllegalArgumentException("invalid warp journal entry for " + ship);
        }
        if ((stage == Stage.CORRIDOR_INTENT || stage == Stage.PLACE_INTENT) && target.isEmpty()) {
            throw new IllegalArgumentException(stage + " names where the move puts her");
        }
        if ((stage == Stage.CORRIDOR_INTENT || stage == Stage.IN_CORRIDOR) && slot < 0) {
            throw new IllegalArgumentException(stage + " holds a corridor slot");
        }
    }

    /**
     * @param ship a ship
     * @return her journal with nothing in hand
     */
    public static WarpJournal none(ShipKey ship) {
        return new WarpJournal(ship, 0, Stage.NONE, -1, Optional.empty(), 0);
    }

    /**
     * A player who logged out aboard a ship (ADR-0171 D6): if her ship makes a warp move while they are away, they are
     * placed back aboard at the same point of her deck when they rejoin, instead of waking in empty space.
     *
     * @param player the player
     * @param ship the ship they were aboard
     * @param localX ship-local x
     * @param localY ship-local y
     * @param localZ ship-local z
     * @param moveGeneration her move generation when they logged out
     */
    public record CrewRecord(UUID player, ShipKey ship, double localX, double localY, double localZ,
            long moveGeneration) {
        public CrewRecord {
            Objects.requireNonNull(player, "player");
            Objects.requireNonNull(ship, "ship");
            if (!Double.isFinite(localX) || !Double.isFinite(localY) || !Double.isFinite(localZ)
                    || moveGeneration < 0) {
                throw new IllegalArgumentException("invalid warp crew record");
            }
        }
    }
}
