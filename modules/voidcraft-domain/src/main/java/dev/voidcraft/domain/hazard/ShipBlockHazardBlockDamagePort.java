package dev.voidcraft.domain.hazard;

import dev.voidcraft.domain.ship.ShipBlockPort;
import dev.voidcraft.model.block.BlockMutation;
import dev.voidcraft.model.block.BlockMutationPlan;
import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.block.PlanId;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.space.BlockCell;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.function.LongSupplier;

/** Removes only revalidated configured fuel blocks through the Ship API's atomic P8 plan. */
public final class ShipBlockHazardBlockDamagePort implements HazardBlockDamagePort {
    private final ShipBlockPort blocks;
    private final Set<BlockTypeId> fuel;
    private final LongSupplier planIds;

    public ShipBlockHazardBlockDamagePort(
            ShipBlockPort blocks, Set<BlockTypeId> fuel, LongSupplier planIds) {
        this.blocks = Objects.requireNonNull(blocks, "blocks");
        this.fuel = Set.copyOf(Objects.requireNonNull(fuel, "fuel"));
        this.planIds = Objects.requireNonNull(planIds, "planIds");
    }

    @Override
    public int damage(ShipHandle ship, List<BlockCell> cells) {
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(cells, "cells");
        List<BlockMutation> removals = cells.stream().distinct()
                .sorted(Comparator.comparingInt(BlockCell::x)
                        .thenComparingInt(BlockCell::y).thenComparingInt(BlockCell::z))
                .filter(cell -> {
                    var sampled = blocks.sample(ship, cell);
                    return sampled.isAvailable() && sampled.orElseThrow().solid()
                            && fuel.contains(sampled.orElseThrow().type());
                })
                .map(BlockMutation.RemoveBlock::new)
                .map(mutation -> (BlockMutation) mutation)
                .toList();
        if (removals.isEmpty()) {
            return 0;
        }
        long planId = planIds.getAsLong();
        if (planId <= 0L) {
            throw new IllegalStateException("hazard block-plan id source must stay positive");
        }
        return blocks.commit(new BlockMutationPlan(ship, new PlanId(planId), removals)).isAvailable()
                ? removals.size() : 0;
    }
}
