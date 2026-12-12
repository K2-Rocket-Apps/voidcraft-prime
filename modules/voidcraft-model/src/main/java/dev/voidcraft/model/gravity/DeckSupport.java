package dev.voidcraft.model.gravity;

import dev.voidcraft.model.block.BlockCollisionBox;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockRegion;
import dev.voidcraft.model.space.ModelPoint;

/** The shared server/client deck test, in the ship's own frame. */
public final class DeckSupport {

    /** Minecraft's ordinary player collision footprint is 0.6 blocks wide. */
    public static final double HALF_WIDTH = 0.3;
    /** The bounded downward search also allows jumps above a deck. */
    public static final int SEARCH_CELLS = 3;
    /** Tolerates frame conversion roundoff without turning an edge tangent into support. */
    private static final double EPSILON = 1e-7;

    private DeckSupport() {
    }

    /** @return at most sixteen cells: two across each horizontal axis and four down */
    public static BlockRegion searchRegion(ModelPoint feet) {
        int y = (int) Math.floor(feet.y());
        return BlockRegion.between(new BlockCell((int) Math.floor(feet.x() - HALF_WIDTH + EPSILON),
                        y - SEARCH_CELLS, (int) Math.floor(feet.z() - HALF_WIDTH + EPSILON)),
                new BlockCell((int) Math.floor(feet.x() + HALF_WIDTH - EPSILON), y,
                        (int) Math.floor(feet.z() + HALF_WIDTH - EPSILON)));
    }

    /** Whether the footprint overlaps an actual collision top within the downward search. */
    public static boolean supports(ModelPoint feet, BlockCell cell, BlockCollisionBox shape) {
        double top = cell.y() + shape.maxY();
        return top <= feet.y() + EPSILON && top >= feet.y() - SEARCH_CELLS - EPSILON
                && cell.x() + shape.maxX() > feet.x() - HALF_WIDTH + EPSILON
                && cell.x() + shape.minX() < feet.x() + HALF_WIDTH - EPSILON
                && cell.z() + shape.maxZ() > feet.z() - HALF_WIDTH + EPSILON
                && cell.z() + shape.minZ() < feet.z() + HALF_WIDTH - EPSILON;
    }
}
