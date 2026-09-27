package dev.voidcraft.domain.hazard;

import dev.voidcraft.domain.ship.ShipBlockPort;
import dev.voidcraft.model.block.BlockMutation;
import dev.voidcraft.model.block.BlockMutationPlan;
import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.block.PlanId;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.space.BlockCell;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.BiConsumer;
import java.util.function.LongSupplier;

/**
 * Removes only revalidated configured fuel blocks through the Ship API's atomic P8 plan.
 *
 * <p>ADR-0068: a block a fire burns through is physical damage that no damage plan describes, so
 * after a committed removal the optional observer is told exactly which cells went and what stood
 * there — the repair system turns them into rebuild work orders, as it does for a hit.
 */
public final class ShipBlockHazardBlockDamagePort implements HazardBlockDamagePort {
    private final ShipBlockPort blocks;
    private final Set<BlockTypeId> fuel;
    private final LongSupplier planIds;
    private final Optional<BiConsumer<ShipHandle, Map<BlockCell, BlockTypeId>>> burned;

    public ShipBlockHazardBlockDamagePort(
            ShipBlockPort blocks, Set<BlockTypeId> fuel, LongSupplier planIds) {
        this(blocks, fuel, planIds, Optional.empty());
    }

    /**
     * @param blocks the ship block port
     * @param fuel the block types a fire consumes
     * @param planIds the block-plan id source
     * @param burned told each committed removal: the ship and every removed cell with its old type
     */
    public ShipBlockHazardBlockDamagePort(
            ShipBlockPort blocks,
            Set<BlockTypeId> fuel,
            LongSupplier planIds,
            Optional<BiConsumer<ShipHandle, Map<BlockCell, BlockTypeId>>> burned) {
        this.blocks = Objects.requireNonNull(blocks, "blocks");
        this.fuel = Set.copyOf(Objects.requireNonNull(fuel, "fuel"));
        this.planIds = Objects.requireNonNull(planIds, "planIds");
        this.burned = Objects.requireNonNull(burned, "burned");
    }

    @Override
    public int damage(ShipHandle ship, List<BlockCell> cells) {
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(cells, "cells");
        Map<BlockCell, BlockTypeId> removed = new LinkedHashMap<>();
        cells.stream().distinct()
                .sorted(Comparator.comparingInt(BlockCell::x)
                        .thenComparingInt(BlockCell::y).thenComparingInt(BlockCell::z))
                .forEach(cell -> {
                    var sampled = blocks.sample(ship, cell);
                    if (sampled.isAvailable() && sampled.orElseThrow().solid()
                            && fuel.contains(sampled.orElseThrow().type())) {
                        removed.put(cell, sampled.orElseThrow().type());
                    }
                });
        if (removed.isEmpty()) {
            return 0;
        }
        List<BlockMutation> removals = removed.keySet().stream()
                .map(BlockMutation.RemoveBlock::new)
                .map(mutation -> (BlockMutation) mutation)
                .toList();
        long planId = planIds.getAsLong();
        if (planId <= 0L) {
            throw new IllegalStateException("hazard block-plan id source must stay positive");
        }
        if (!blocks.commit(new BlockMutationPlan(ship, new PlanId(planId), removals)).isAvailable()) {
            return 0;
        }
        burned.ifPresent(observer -> observer.accept(ship, java.util.Collections.unmodifiableMap(removed)));
        return removals.size();
    }
}
