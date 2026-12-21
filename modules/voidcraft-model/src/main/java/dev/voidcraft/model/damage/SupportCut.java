package dev.voidcraft.model.damage;

import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockRegion;
import java.util.List;
import java.util.Objects;

/**
 * Persistent work and observations for a collision cut, owned by its damage snapshot.
 * Seeds are removed cells or representative occupied cells, never authorizations to remove a block.
 */
public record SupportCut(long generation, long ordinal, long tick, List<BlockCell> seeds,
        PartitionVerdict verdict, List<Region> regions) {
    public static final int MAX_SEEDS = 16_384;
    public static final int MAX_REGIONS = 1_024;

    public SupportCut {
        seeds = List.copyOf(seeds);
        regions = List.copyOf(regions);
        Objects.requireNonNull(verdict);
        if (generation < 1 || ordinal < 1 || tick < 0 || seeds.isEmpty() || seeds.size() > MAX_SEEDS
                || regions.size() > MAX_REGIONS || verdict == PartitionVerdict.CONNECTED
                || (verdict == PartitionVerdict.DISCONNECTED) != !regions.isEmpty()) {
            throw new IllegalArgumentException("invalid structural cut");
        }
    }

    /** Bounds for display only. Equipment is classified by exact connected cells. */
    public record Region(BlockRegion box, int count) {
        public Region {
            if (count <= 0 || count > box.cellCount()) {
                throw new IllegalArgumentException("invalid disconnected cell count");
            }
        }
    }

    public SupportCut pending() {
        return verdict == PartitionVerdict.INCONCLUSIVE ? this
                : new SupportCut(generation, ordinal, tick, seeds, PartitionVerdict.INCONCLUSIVE, List.of());
    }
}
