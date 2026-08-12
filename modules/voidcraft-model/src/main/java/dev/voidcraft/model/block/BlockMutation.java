package dev.voidcraft.model.block;

import dev.voidcraft.model.space.BlockCell;
import java.util.Objects;

/**
 * One block change inside a {@link BlockMutationPlan}.
 *
 * <p>Sealed, and deliberately small. There is no "damage block by N" mutation, because damage is a
 * gameplay model Issue #23 owns and the Ship API's job ends at "this cell becomes that type or
 * becomes empty". There is likewise no mutation that changes a cell conditionally: a plan is
 * resolved against a fixed structural view within one tick, so a condition would be re-evaluating
 * state ADR-0002 has already frozen.
 */
public sealed interface BlockMutation {

    /**
     * The cell this mutation affects.
     *
     * @return the cell
     */
    BlockCell cell();

    /**
     * Put a block type into a cell, replacing whatever was there.
     *
     * @param cell the cell
     * @param type the type to place
     */
    record SetBlock(BlockCell cell, BlockTypeId type) implements BlockMutation {

        public SetBlock {
            Objects.requireNonNull(cell, "cell");
            Objects.requireNonNull(type, "type");
        }
    }

    /**
     * Empty a cell.
     *
     * @param cell the cell
     */
    record RemoveBlock(BlockCell cell) implements BlockMutation {

        public RemoveBlock {
            Objects.requireNonNull(cell, "cell");
        }
    }
}
