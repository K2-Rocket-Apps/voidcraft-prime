package dev.voidcraft.model.drone;

import dev.voidcraft.model.component.ComponentGrade;
import dev.voidcraft.model.repair.RepairMaterial;
import dev.voidcraft.model.block.BlockTypeId;
import java.util.List;
import java.util.Objects;

/**
 * The bay fabricator's bill of materials and time for exactly one drone, spec section 11.
 *
 * @param grade the class it builds
 * @param materials every material, reserved up front, refunded on cancel and consumed on completion
 * @param ticks fabrication time
 */
public record DroneFabricationRecipe(ComponentGrade grade, List<RepairMaterial> materials, int ticks) {

    private static final BlockTypeId COMPONENT_PARTS = new BlockTypeId("voidcraft", "component_parts");
    private static final BlockTypeId CONSOLE_PARTS = new BlockTypeId("voidcraft", "console_parts");
    private static final BlockTypeId POWER_CONDUIT = new BlockTypeId("voidcraft", "power_conduit");
    private static final BlockTypeId HULL_PLATING = new BlockTypeId("voidcraft", "hull_plating");
    private static final BlockTypeId CAPITAL_HULL_PLATE = new BlockTypeId("voidcraft", "capital_hull_plate");
    private static final BlockTypeId CAPITAL_ARMOR = new BlockTypeId("voidcraft", "capital_armor");
    private static final BlockTypeId COOLANT_CONDUIT = new BlockTypeId("voidcraft", "coolant_conduit");

    public DroneFabricationRecipe {
        Objects.requireNonNull(grade, "grade");
        materials = List.copyOf(materials);
        if (materials.isEmpty() || ticks < 1) {
            throw new IllegalArgumentException("a fabrication recipe needs materials and time");
        }
    }

    /**
     * @param grade a class
     * @return its spec section 11 recipe
     */
    public static DroneFabricationRecipe of(ComponentGrade grade) {
        int ticks = DroneClass.of(grade).fabricationTicks();
        return switch (grade) {
            case LIGHT -> new DroneFabricationRecipe(grade, List.of(
                    new RepairMaterial(COMPONENT_PARTS, 8), new RepairMaterial(CONSOLE_PARTS, 4),
                    new RepairMaterial(POWER_CONDUIT, 4), new RepairMaterial(HULL_PLATING, 6)), ticks);
            case STANDARD -> new DroneFabricationRecipe(grade, List.of(
                    new RepairMaterial(COMPONENT_PARTS, 16), new RepairMaterial(CONSOLE_PARTS, 8),
                    new RepairMaterial(POWER_CONDUIT, 8), new RepairMaterial(HULL_PLATING, 12),
                    new RepairMaterial(COOLANT_CONDUIT, 4)), ticks);
            case CAPITAL -> new DroneFabricationRecipe(grade, List.of(
                    new RepairMaterial(COMPONENT_PARTS, 32), new RepairMaterial(CONSOLE_PARTS, 16),
                    new RepairMaterial(POWER_CONDUIT, 16), new RepairMaterial(CAPITAL_HULL_PLATE, 16),
                    new RepairMaterial(CAPITAL_ARMOR, 8), new RepairMaterial(COOLANT_CONDUIT, 8)), ticks);
            case SUPERCAPITAL, STRATEGIC -> throw DroneGrades.refuse(grade);
        };
    }
}
