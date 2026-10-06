package dev.voidcraft.model.weapon;

import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.damage.DamageProvenance;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.space.WorldPoint;
import java.util.Objects;
import java.util.Optional;

/**
 * Server-authoritative ordinary-world collision and mutation for weapon paths. The adapter must
 * stop at the first solid world cell or the first unreadable cell, without loading chunks. Ship
 * cells are resolved separately through the Ship API.
 */
public interface WorldBlockImpactPort {

    /**
     * The earliest blocking cell on a bounded world segment. An empty {@code blockType} marks an
     * unloaded or otherwise unreadable cell: it stops the shot but cannot be damaged or exploded.
     * {@code entry} is the segment parameter used to order this hit against ship hull and fields.
     */
    record Hit(WorldPoint point, double entry, BlockCell cell, Optional<BlockTypeId> blockType,
            boolean breakable) {
        public Hit {
            Objects.requireNonNull(point, "point");
            Objects.requireNonNull(cell, "cell");
            Objects.requireNonNull(blockType, "blockType");
            if (!Double.isFinite(entry) || entry < 0.0 || entry > 1.0) {
                throw new IllegalArgumentException("entry must be in [0, 1]");
            }
            if (blockType.isEmpty() && breakable) {
                throw new IllegalArgumentException("an unreadable cell cannot be breakable");
            }
        }
    }

    Optional<Hit> firstHit(DimensionKey dimension, WorldPoint from, WorldPoint to);

    /** Recheck the cell and protection before breaking it; return whether it was actually removed. */
    boolean breakBlock(DimensionKey dimension, Hit hit, Optional<DamageProvenance> provenance);

    /** Detonate an armed projectile at its first loaded world-block contact. */
    void explode(DimensionKey dimension, Hit hit, int blastRadiusCells, int energy,
            Optional<DamageProvenance> provenance);

    /** For pure-domain callers without a Minecraft world. */
    static WorldBlockImpactPort none() {
        return NoWorldBlocks.INSTANCE;
    }

    enum NoWorldBlocks implements WorldBlockImpactPort {
        INSTANCE;

        @Override
        public Optional<Hit> firstHit(DimensionKey dimension, WorldPoint from, WorldPoint to) {
            return Optional.empty();
        }

        @Override
        public boolean breakBlock(DimensionKey dimension, Hit hit, Optional<DamageProvenance> provenance) {
            return false;
        }

        @Override
        public void explode(DimensionKey dimension, Hit hit, int blastRadiusCells, int energy,
                Optional<DamageProvenance> provenance) {
        }
    }
}
