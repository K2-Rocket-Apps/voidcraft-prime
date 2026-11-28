package dev.voidcraft.domain.collision;

import dev.voidcraft.model.block.BlockCollisionBox;
import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.fault.ShipResult;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.thread.CalledOn;
import dev.voidcraft.model.thread.ThreadRole;
import java.util.List;
import java.util.Objects;

/** Reads material inputs from authoritative resident block state, after contact geometry is resolved. */
@CalledOn(ThreadRole.GAME)
public interface CollisionMaterialPort {
    ShipResult<Sample> hullMaterial(ShipHandle ship, BlockCell cell);

    ShipResult<Sample> terrainMaterial(DimensionKey dimension, BlockCell cell);

    /** Raw balance inputs and bounded resident collision shape, relative to the sampled cell. */
    record Sample(BlockTypeId type, boolean contact, double hardness, double blastResistance,
            List<BlockCollisionBox> shape) {
        public static final int MAX_SHAPE_BOXES = 64;
        public static final Sample EMPTY = new Sample(BlockTypeId.AIR, false, 0, 0);

        public Sample {
            Objects.requireNonNull(type, "type");
            if (shape.size() > MAX_SHAPE_BOXES || contact == shape.isEmpty()) {
                throw new IllegalArgumentException("invalid contact material shape");
            }
            shape = List.copyOf(shape);
        }

        /** Full-cube fixture or a known pass-through cell. Native partial shapes use the full constructor. */
        public Sample(BlockTypeId type, boolean contact, double hardness, double blastResistance) {
            this(type, contact, hardness, blastResistance, contact ? List.of(BlockCollisionBox.FULL_CELL) : List.of());
        }
    }
}
