package dev.voidcraft.model.drone;

import dev.voidcraft.model.component.ComponentGrade;

/**
 * The classes repair drones are built in (ADR-0174 D4).
 *
 * <p>The owner's direction for the five-class expansion is to leave drones alone: drones, drone bays and drone
 * fabrication stay {@link ComponentGrade#LIGHT}, {@link ComponentGrade#STANDARD} and {@link ComponentGrade#CAPITAL}.
 * Work on a supercapital or strategic component is capital work for the crew rule
 * ({@code RepairMaterialCatalog.workGrade}), so no drone ever needs a larger class. Every per-class drone table
 * refuses the two larger classes with {@link #refuse}; the drone system never asks, because no drone, bay or
 * fabrication order of those classes can exist.
 */
public final class DroneGrades {

    private DroneGrades() {
    }

    /**
     * Whether drones are built in this class.
     *
     * @param grade the class
     * @return true for light, standard and capital
     */
    public static boolean built(ComponentGrade grade) {
        return !grade.aboveCapital();
    }

    /**
     * The refusal every drone table gives a class drones are not built in.
     *
     * @param grade the class
     * @return the exception to throw
     */
    public static IllegalArgumentException refuse(ComponentGrade grade) {
        return new IllegalArgumentException(
                "repair drones are not built in the " + grade + " class (ADR-0174 D4)");
    }
}
