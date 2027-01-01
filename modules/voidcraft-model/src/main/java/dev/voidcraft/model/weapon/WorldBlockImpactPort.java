package dev.voidcraft.model.weapon;

import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.damage.DamageProvenance;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.space.WorldPoint;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * Server-authoritative ordinary-world collision and mutation for weapon paths. The adapter must
 * stop at the first solid world cell or the first unreadable in-height cell, without loading chunks.
 * Outside a dimension's terrain build height is known empty ordinary terrain. Ship cells and fields
 * are resolved separately through the Ship API, including outside those terrain limits.
 */
public interface WorldBlockImpactPort {

    /**
     * The earliest blocking cell on a bounded world segment. An empty {@code blockType} marks an
     * unloaded or otherwise unreadable cell: it stops the shot but cannot be damaged or exploded.
     * {@code entry} is the segment parameter used to order this hit against ship hull and fields.
     * Start-inside unreadable contacts use zero; an unreadable cell first reached at the endpoint
     * uses one. A cell touched only while departing its face at the start is behind the shot.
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

    /**
     * What a batch break did (Nullstar terrain wave, ADR-0151).
     *
     * @param broken cells actually removed
     * @param failed cells refused (protection, changed since probing): not charged
     * @param unloaded cells whose chunk was no longer loaded: not charged
     */
    record BreakResult(List<BlockCell> broken, List<BlockCell> failed, List<BlockCell> unloaded) {
        public BreakResult {
            broken = List.copyOf(broken);
            failed = List.copyOf(failed);
            unloaded = List.copyOf(unloaded);
        }
    }

    Optional<Hit> firstHit(DimensionKey dimension, WorldPoint from, WorldPoint to);

    /**
     * A read-only classifier for the Nullstar wave. The default answers every cell UNLOADED, so a
     * world without an adapter never loses a block.
     */
    default TerrainProbe probe(DimensionKey dimension) {
        return cell -> new TerrainProbe.Cell(TerrainProbe.Kind.UNLOADED, BlockTypeId.AIR, Optional.empty());
    }

    /**
     * Breaks a planned batch in one commit, rechecking each cell and its protection first. The
     * default breaks nothing and reports every cell unloaded.
     */
    default BreakResult breakCells(
            DimensionKey dimension, List<BlockCell> cells, Optional<DamageProvenance> provenance) {
        return new BreakResult(List.of(), List.of(), cells);
    }

    /** Recheck the cell and protection before breaking it; return whether it was actually removed. */
    boolean breakBlock(DimensionKey dimension, Hit hit, Optional<DamageProvenance> provenance);

    /** Detonate an armed projectile at its first loaded world-block contact. */
    void explode(DimensionKey dimension, Hit hit, int blastRadiusCells, int energy,
            Optional<DamageProvenance> provenance);

    /** Terrain and exposed entities only. The caller already allocated every eligible hull share. */
    default void explodeTerrainShare(DimensionKey dimension, Hit hit, int blastRadiusCells, int energy,
            Optional<DamageProvenance> provenance) {
        explode(dimension, hit, blastRadiusCells, energy, provenance);
    }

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
