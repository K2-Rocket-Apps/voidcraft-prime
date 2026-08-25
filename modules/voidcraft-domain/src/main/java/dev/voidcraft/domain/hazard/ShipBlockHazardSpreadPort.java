package dev.voidcraft.domain.hazard;

import dev.voidcraft.domain.ship.ShipBlockPort;
import dev.voidcraft.model.block.BlockSample;
import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.space.BlockCell;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.Set;

/** Six-cell Ship API query; only a server-configured fuel catalog may admit spread targets. */
public final class ShipBlockHazardSpreadPort implements HazardSpreadPort {
    private static final int[][] NEIGHBOURS = {
            {1, 0, 0}, {-1, 0, 0}, {0, 1, 0}, {0, -1, 0}, {0, 0, 1}, {0, 0, -1}};
    private final ShipBlockPort blocks;
    private final Set<BlockTypeId> fuel;

    public ShipBlockHazardSpreadPort(ShipBlockPort blocks, Set<BlockTypeId> fuel) {
        this.blocks = Objects.requireNonNull(blocks, "blocks");
        this.fuel = Set.copyOf(Objects.requireNonNull(fuel, "fuel"));
    }

    @Override
    public List<BlockCell> targets(ShipHandle ship, BlockCell source, int limit) {
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(source, "source");
        if (limit < 1) {
            return List.of();
        }
        List<BlockCell> targets = new ArrayList<>(Math.min(limit, NEIGHBOURS.length));
        for (int[] offset : NEIGHBOURS) {
            if (targets.size() >= limit) {
                break;
            }
            BlockCell cell = source.offset(offset[0], offset[1], offset[2]);
            var sampled = blocks.sample(ship, cell);
            if (!sampled.isAvailable()) {
                continue;
            }
            BlockSample sample = sampled.orElseThrow();
            if (sample.solid() && fuel.contains(sample.type())) {
                targets.add(cell);
            }
        }
        targets.sort(Comparator.comparingInt(BlockCell::x)
                .thenComparingInt(BlockCell::y)
                .thenComparingInt(BlockCell::z));
        return List.copyOf(targets);
    }

    @Override
    public boolean ignitable(ShipHandle ship, BlockCell cell) {
        var sampled = blocks.sample(Objects.requireNonNull(ship, "ship"),
                Objects.requireNonNull(cell, "cell"));
        return sampled.isAvailable()
                && sampled.orElseThrow().solid()
                && fuel.contains(sampled.orElseThrow().type());
    }
}
