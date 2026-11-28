package dev.voidcraft.domain.collision;

import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.fault.ShipResult;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.thread.CalledOn;
import dev.voidcraft.model.thread.ThreadRole;
import java.util.Objects;

/** Reads material inputs from authoritative resident block state, after contact geometry is resolved. */
@CalledOn(ThreadRole.GAME)
public interface CollisionMaterialPort {
    ShipResult<Sample> hullMaterial(ShipHandle ship, BlockCell cell);

    ShipResult<Sample> terrainMaterial(DimensionKey dimension, BlockCell cell);

    /** Raw block identity and game balance inputs. Contact means the cell has a physical collision shape. */
    record Sample(BlockTypeId type, boolean contact, double hardness, double blastResistance) {
        public static final Sample EMPTY = new Sample(BlockTypeId.AIR, false, 0, 0);

        public Sample {
            Objects.requireNonNull(type, "type");
        }
    }
}
