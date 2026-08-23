package dev.voidcraft.model.atmosphere;

import dev.voidcraft.model.space.BlockCell;
import java.util.Objects;

/**
 * One committed cell classification change.
 *
 * <p>This is the only mutation the topology consumes: Issue #10 structure events and Issue #23/#24
 * breach commits both reduce to "this cell now means this". Writing {@link CellState#AIR} clears
 * the cell. The grid applies writes on the game thread; engines observe the applied write together
 * with the previous state, because a removed seal must still name what it used to separate.
 *
 * @param cell the ship-local cell
 * @param state the new classification
 */
public record CellWrite(BlockCell cell, CellState state) {

    public CellWrite {
        Objects.requireNonNull(cell, "cell");
        Objects.requireNonNull(state, "state");
    }
}
