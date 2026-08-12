package dev.voidcraft.model.block;

import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockRegion;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;

/**
 * The complete set of block changes one interaction implies, committed whole or not at all.
 *
 * <p>ADR-0002 arrived at this shape the hard way. Revision 1 staged individual absolute-valued
 * mutations and deferred half of them when the budget ran out, so a hit deferred at tick <i>T</i>
 * could commit at <i>T+2</i> and silently revert a repair that completed at <i>T+1</i> — with no
 * rejection, no journal entry, and a journal that still said the repair succeeded. Deferring the
 * <i>interaction</i> rather than its mutations removes the failure at the root, and that is only
 * possible if the interaction has a single plan object to defer.
 *
 * <p>The mutation list is copied, so a caller that keeps its builder cannot change a plan after
 * submitting it. Two mutations naming the same cell are refused: a plan that contains its own
 * ordering dependency is a plan whose outcome depends on iteration order, which ADR-0002's G7
 * prohibits wherever an outcome depends on it.
 *
 * @param ship the incarnation the plan was resolved against
 * @param plan the plan's identity, carried into the causal journal
 * @param mutations the changes, non-empty, one per cell
 */
public record BlockMutationPlan(ShipHandle ship, PlanId plan, List<BlockMutation> mutations) {

    public BlockMutationPlan {
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(plan, "plan");
        Objects.requireNonNull(mutations, "mutations");
        mutations = List.copyOf(mutations);
        if (mutations.isEmpty()) {
            throw new IllegalArgumentException("a mutation plan must contain at least one mutation");
        }
        Set<BlockCell> seen = new HashSet<>();
        for (BlockMutation mutation : mutations) {
            if (!seen.add(mutation.cell())) {
                throw new IllegalArgumentException(
                        "plan " + plan + " mutates " + mutation.cell() + " more than once");
            }
        }
    }

    /**
     * The region the plan touches, for dirtying derived topology.
     *
     * @return the smallest block region containing every mutated cell
     */
    public BlockRegion affectedRegion() {
        BlockCell first = mutations.get(0).cell();
        int minX = first.x();
        int minY = first.y();
        int minZ = first.z();
        int maxX = first.x();
        int maxY = first.y();
        int maxZ = first.z();
        for (BlockMutation mutation : mutations) {
            BlockCell cell = mutation.cell();
            minX = Math.min(minX, cell.x());
            minY = Math.min(minY, cell.y());
            minZ = Math.min(minZ, cell.z());
            maxX = Math.max(maxX, cell.x());
            maxY = Math.max(maxY, cell.y());
            maxZ = Math.max(maxZ, cell.z());
        }
        return BlockRegion.between(new BlockCell(minX, minY, minZ), new BlockCell(maxX, maxY, maxZ));
    }
}
