package dev.voidcraft.model.weapon;

import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import java.util.Objects;
import java.util.Optional;

/**
 * Read-only view of the world the Nullstar terrain wave plans against. The adapter classifies each
 * cell; the model never mutates anything through this port.
 */
@FunctionalInterface
public interface TerrainProbe {

    /** How the wave treats a cell. */
    enum Kind {
        /** Empty: costs nothing, crossed for at most {@link NullstarTuning#AIR_RUN_CELLS} cells. */
        AIR,
        /** Fluid or pass-through: treated as air. */
        PASS,
        /** Ordinary breakable solid, priced by its material. */
        SOLID,
        /** Bedrock and friends: held. */
        UNBREAKABLE,
        /** Has a block entity: held in v1 (no item loss). */
        BLOCK_ENTITY,
        /** Claimed by a ship: reported for splash, never broken by the world path. */
        SHIP,
        /** Chunk not loaded: dropped from the frontier, never charged. */
        UNLOADED
    }

    /**
     * One probed cell.
     *
     * @param kind classification
     * @param type the block type
     * @param ship the managing ship, present only for {@link Kind#SHIP}
     */
    record Cell(Kind kind, BlockTypeId type, Optional<ShipKey> ship) {
        public Cell {
            Objects.requireNonNull(kind, "kind");
            Objects.requireNonNull(type, "type");
            Objects.requireNonNull(ship, "ship");
        }
    }

    /**
     * Classifies a world cell.
     *
     * @param cell world block coordinate
     * @return the classification
     */
    Cell probe(BlockCell cell);
}
