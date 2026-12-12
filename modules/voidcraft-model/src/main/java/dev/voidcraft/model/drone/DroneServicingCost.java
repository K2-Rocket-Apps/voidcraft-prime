package dev.voidcraft.model.drone;

import dev.voidcraft.model.repair.RepairMaterial;
import dev.voidcraft.model.block.BlockTypeId;
import java.util.ArrayList;
import java.util.List;

/**
 * What servicing a damaged drone costs, spec section 11: 1 {@code component_parts} per 25 HP restored and 1
 * {@code hull_plating} per 50 HP (each rounded up, so any damage costs something), 2 s per 10 HP (rounded up), at
 * {@link #WATTS} while it runs.
 *
 * @param healthRestored hull points restored
 * @param materials the bill, reserved up front
 * @param ticks the time
 */
public record DroneServicingCost(int healthRestored, List<RepairMaterial> materials, int ticks) {

    /** The bay's draw while it services. */
    public static final int WATTS = 15;

    private static final BlockTypeId COMPONENT_PARTS = new BlockTypeId("voidcraft", "component_parts");
    private static final BlockTypeId HULL_PLATING = new BlockTypeId("voidcraft", "hull_plating");

    public DroneServicingCost {
        materials = List.copyOf(materials);
    }

    /**
     * @param missing hull points below maximum
     * @return the cost of restoring them all
     */
    public static DroneServicingCost restoring(int missing) {
        if (missing < 1) {
            throw new IllegalArgumentException("nothing to service");
        }
        List<RepairMaterial> bill = new ArrayList<>(2);
        bill.add(new RepairMaterial(COMPONENT_PARTS, ceil(missing, 25)));
        bill.add(new RepairMaterial(HULL_PLATING, ceil(missing, 50)));
        return new DroneServicingCost(missing, bill, ceil(missing, 10) * 2 * DroneClass.TICKS_PER_SECOND);
    }

    private static int ceil(int value, int per) {
        return (value + per - 1) / per;
    }
}
