package dev.voidcraft.domain.drone;

import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.repair.RepairMaterial;
import dev.voidcraft.model.ship.ShipKey;
import java.util.List;

/**
 * The carrier's own cargo (spec sections 4.6 and 10). An implementation moves items only between the bay locker and
 * containers that stand among that ship's blocks and that the ship's owner and crew rule lets her use: never a player
 * inventory, never another ship, never a container outside the hull. A withdrawal removes the items from cargo in the
 * same call, so nothing is ever in both places.
 */
public interface ShipCargoPort {

    /** A ship without cargo. */
    ShipCargoPort NONE = new ShipCargoPort() {
        @Override
        public int withdraw(ShipKey ship, BlockTypeId type, int max) {
            return 0;
        }

        @Override
        public int deposit(ShipKey ship, BlockTypeId type, int count) {
            return 0;
        }
    };

    /** Loaded, authorised physical stores visible to the crew before the metered transfer. */
    default List<RepairMaterial> observedCargo(ShipKey ship) {
        return List.of();
    }

    /**
     * Takes up to {@code max} of one material out of the ship's authorised containers.
     *
     * @param ship the carrier, the only ship whose cargo may answer
     * @param type the material
     * @param max 1..64
     * @return how many were removed from cargo, 0..max
     */
    int withdraw(ShipKey ship, BlockTypeId type, int max);

    /**
     * Puts material back into the ship's authorised containers.
     *
     * @param ship the carrier
     * @param type the material
     * @param count 1..64
     * @return how many the containers took, 0..count; the rest stays with the caller
     */
    int deposit(ShipKey ship, BlockTypeId type, int count);
}
