package dev.voidcraft.model.space;

import dev.voidcraft.model.ship.ShipHandle;
import java.util.Objects;

/**
 * Where one block that belongs to a ship actually sits on that ship.
 *
 * <p>This is the answer to a question a world-space lookup cannot ask. A block that is part of a
 * ship is not stored at the world position the ship is <i>rendered</i> at: an engine keeps the
 * ship's blocks in a separate authoring region of the level — {@link CoordinateSpace#MODEL} calls
 * it the shipyard — and only the ship's transform relates the two. So a block entity, a tile
 * lookup, or anything else that starts from a level-stored {@link BlockCell} holds a
 * {@link CoordinateSpace#BLOCK} coordinate, and converting it as though it were a world metre
 * reading lands tens of millions of blocks away from the ship it belongs to.
 *
 * <p>Answering with the cell as well as the ship is deliberate. Which coordinate space a level
 * stores a ship's blocks in is an engine fact, so the adapter that knows the engine states the
 * ship-local cell rather than leaving every caller to assume it. A caller that receives one of
 * these never has to know whether the two coordinates coincide.
 *
 * @param ship the ship the block belongs to, at the incarnation the lookup observed
 * @param cell the block's ship-local cell
 */
public record ShipBlockSite(ShipHandle ship, BlockCell cell) {

    public ShipBlockSite {
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(cell, "cell");
    }
}
