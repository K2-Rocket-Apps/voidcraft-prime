package dev.voidcraft.model.gravity;

import dev.voidcraft.model.block.BlockCollisionBox;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockRegion;
import dev.voidcraft.model.space.ModelPoint;

/** The shared server/client deck test, in the ship's own frame. */
public final class DeckSupport {

    /** Minecraft's ordinary player collision footprint is 0.6 blocks wide. */
    public static final double HALF_WIDTH = 0.3;
    /**
     * How far above a deck a flying player already held stays held, how far one not yet held is caught inside her
     * (under her own ceiling: an airlock, a corridor), and the search with no reach named.
     */
    public static final int SEARCH_CELLS = 3;
    /**
     * How near a deck a player no field holds must come, out in the open over her hull, before it takes them: the
     * owner's "pretty close to hull" (2026-12-28), where it had caught them 2 to 3 blocks above it.
     */
    public static final double CATCH_REACH = 1.0;
    /**
     * How far down a deck may be for a player already held who is not flying: whoever jumps or steps off a high part of
     * her falls back onto her. Let go in the air, in space, they would drift away for good.
     */
    public static final double FALL_REACH = 16.0;
    /** How high over a player's head her own blocks make them inside her, in blocks. */
    public static final int CEILING_CELLS = 3;
    /** Minecraft's ordinary standing player is 1.8 blocks tall. */
    public static final double HEIGHT = 1.8;
    /** Tolerates frame conversion roundoff without turning an edge tangent into support. */
    private static final double EPSILON = 1e-7;

    private DeckSupport() {
    }

    /**
     * How far below the feet a deck counts.
     *
     * @param held whether this ship's field already holds them
     * @param flying whether they are flying of their own accord
     * @param covered whether her own blocks are over their head ({@link #ceilingRegion}): they are inside her
     * @return the reach, in blocks along the ship's down
     */
    public static double reach(boolean held, boolean flying, boolean covered) {
        if (!held) {
            // Flying in over her hull, they are caught only close to it; floating in through an airlock, as before.
            return covered ? SEARCH_CELLS : CATCH_REACH;
        }
        // Flown away on purpose, they are let go as before; a jump or a step down lands them on her.
        return flying ? SEARCH_CELLS : FALL_REACH;
    }

    /**
     * @param feet the feet, in the ship's frame
     * @return the cells over the head, along the ship's up, that make a ceiling: the footprint's columns, from the top
     *     of the head up {@link #CEILING_CELLS}; at most sixteen
     */
    public static BlockRegion ceilingRegion(ModelPoint feet) {
        int head = (int) Math.floor(feet.y() + HEIGHT);
        return BlockRegion.between(new BlockCell((int) Math.floor(feet.x() - HALF_WIDTH + EPSILON), head,
                        (int) Math.floor(feet.z() - HALF_WIDTH + EPSILON)),
                new BlockCell((int) Math.floor(feet.x() + HALF_WIDTH - EPSILON), head + CEILING_CELLS,
                        (int) Math.floor(feet.z() + HALF_WIDTH - EPSILON)));
    }

    /** Whether a collision shape in a cell over the head is a ceiling: some of it is above the top of the head. */
    public static boolean ceiling(ModelPoint feet, BlockCell cell, BlockCollisionBox shape) {
        double bottom = cell.y() + shape.minY();
        double top = cell.y() + shape.maxY();
        return top > feet.y() + HEIGHT - EPSILON && bottom <= feet.y() + HEIGHT + CEILING_CELLS + EPSILON
                && cell.x() + shape.maxX() > feet.x() - HALF_WIDTH + EPSILON
                && cell.x() + shape.minX() < feet.x() + HALF_WIDTH - EPSILON
                && cell.z() + shape.maxZ() > feet.z() - HALF_WIDTH + EPSILON
                && cell.z() + shape.minZ() < feet.z() + HALF_WIDTH - EPSILON;
    }

    /**
     * @param cell a cell below the feet
     * @param shape one of its collision boxes
     * @return the height, in the ship's frame, of that box's top, which is where they would stand on it
     */
    public static double top(BlockCell cell, BlockCollisionBox shape) {
        return cell.y() + shape.maxY();
    }

    /** @return at most sixteen cells: two across each horizontal axis and four down */
    public static BlockRegion searchRegion(ModelPoint feet) {
        return searchRegion(feet, SEARCH_CELLS);
    }

    /**
     * @param feet the feet, in the ship's frame
     * @param reach how far down a deck counts, in blocks
     * @return the cells to look in, two across each horizontal axis at most
     */
    public static BlockRegion searchRegion(ModelPoint feet, double reach) {
        int y = (int) Math.floor(feet.y());
        return BlockRegion.between(new BlockCell((int) Math.floor(feet.x() - HALF_WIDTH + EPSILON),
                        y - (int) Math.ceil(reach), (int) Math.floor(feet.z() - HALF_WIDTH + EPSILON)),
                new BlockCell((int) Math.floor(feet.x() + HALF_WIDTH - EPSILON), y,
                        (int) Math.floor(feet.z() + HALF_WIDTH - EPSILON)));
    }

    /** Whether the footprint overlaps an actual collision top within the downward search. */
    public static boolean supports(ModelPoint feet, BlockCell cell, BlockCollisionBox shape) {
        return supports(feet, cell, shape, SEARCH_CELLS);
    }

    /** Whether the footprint overlaps an actual collision top no more than {@code reach} blocks below the feet. */
    public static boolean supports(ModelPoint feet, BlockCell cell, BlockCollisionBox shape, double reach) {
        double top = cell.y() + shape.maxY();
        return top <= feet.y() + EPSILON && top >= feet.y() - reach - EPSILON
                && cell.x() + shape.maxX() > feet.x() - HALF_WIDTH + EPSILON
                && cell.x() + shape.minX() < feet.x() + HALF_WIDTH - EPSILON
                && cell.z() + shape.maxZ() > feet.z() - HALF_WIDTH + EPSILON
                && cell.z() + shape.minZ() < feet.z() + HALF_WIDTH - EPSILON;
    }
}
