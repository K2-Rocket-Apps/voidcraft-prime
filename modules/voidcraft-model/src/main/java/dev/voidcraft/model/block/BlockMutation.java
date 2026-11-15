package dev.voidcraft.model.block;

import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockFacing;
import java.util.Objects;
import java.util.Optional;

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
     * <p><b>The facing is not decoration, and it arrived to fix a live defect.</b> An adapter
     * applying a {@code SetBlock} that named only a type had to place the block's <i>default</i>
     * state — and once Issue #130 made a thruster's ship-local thrust axis come from its block's
     * facing, that meant any plan which restored a thruster restored it pointing north. The
     * reachable case was a damage rollback: a hit destroys a player's aft-facing thruster, the
     * transaction fails, {@code LiveDamageHull} puts the block back, and the next discovery pass
     * authors thrust on an axis nobody chose and the allocator fires it. Carrying the facing is
     * what makes a restoration a restoration.
     *
     * <p>Empty means "the block's default state", which is the right answer for a mutation that
     * is placing something new — a damage remnant, a fresh hull plate — rather than putting back
     * something that was already there. A facing on a block type that has no facing property is
     * ignored by the adapter rather than refused: a plan is authored against a block type, and
     * which state properties that type happens to declare is the platform's business.
     *
     * <p><b>The other state properties follow the facing's rule</b> (ADR-0144). A plan that copies a structure from
     * one ship to another carries each block's properties with it, so a stair keeps its half and a chair its flight
     * style. A property the block type does not declare, or a value it does not allow, is ignored rather than
     * refused, and a mutation that names none places the type's default state, as before.
     *
     * @param cell the cell
     * @param type the type to place
     * @param facing the facing to restore, or empty for the type's default state
     * @param properties the state properties other than the facing to restore, none for the defaults
     */
    record SetBlock(BlockCell cell, BlockTypeId type, Optional<BlockFacing> facing, BlockProperties properties)
            implements BlockMutation {

        public SetBlock {
            Objects.requireNonNull(cell, "cell");
            Objects.requireNonNull(type, "type");
            Objects.requireNonNull(facing, "facing");
            Objects.requireNonNull(properties, "properties");
        }

        /**
         * Put a block type into a cell, pointing the way it used to, with its other state properties in their
         * defaults.
         *
         * @param cell the cell
         * @param type the type to place
         * @param facing the facing to restore, or empty for the type's default state
         */
        public SetBlock(BlockCell cell, BlockTypeId type, Optional<BlockFacing> facing) {
            this(cell, type, facing, BlockProperties.NONE);
        }

        /**
         * Put a block type into a cell in its default state.
         *
         * @param cell the cell
         * @param type the type to place
         */
        public SetBlock(BlockCell cell, BlockTypeId type) {
            this(cell, type, Optional.empty());
        }

        /**
         * Put a block type back into a cell pointing the way it used to.
         *
         * @param cell the cell
         * @param type the type to place
         * @param facing the facing to restore
         * @return the mutation
         */
        public static SetBlock oriented(BlockCell cell, BlockTypeId type, BlockFacing facing) {
            Objects.requireNonNull(facing, "facing");
            return new SetBlock(cell, type, Optional.of(facing));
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
