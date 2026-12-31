package dev.voidcraft.engine.lab;

import dev.voidcraft.engine.material.MaterialTable;

/** Head-on docking of two copies of a ship, with a measured bare bow for comparison. */
public final class LabDock {

    private LabDock() {
    }

    /** The bare-bow baseline. */
    public static Scene together(LabHull ship, double speed, MaterialTable table) {
        return Approach.noseToNose(ship, ship, speed, table);
    }
}
