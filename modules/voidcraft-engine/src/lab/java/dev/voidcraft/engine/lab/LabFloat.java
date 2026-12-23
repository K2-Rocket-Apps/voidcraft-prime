package dev.voidcraft.engine.lab;

import dev.voidcraft.engine.material.MaterialTable;

/**
 * Hand sums about how a ship swims, upright and with every door shut. They use the table and her blocks and nothing of
 * the solver. What water cannot reach from outside keeps the water out: her blocks and every room behind them.
 *
 * @param kilograms what she weighs
 * @param volume    cubic metres she keeps the water out of when all of her is under it
 * @param draught   how deep she lies in the water, from her lowest block, in blocks; all her height when she sinks
 * @param righting  how far the point she swings about lies above her centre of mass, in blocks. Below zero she tips
 *                  over
 * @param lean      degrees she leans because her centre of mass is beside the middle of what floats her
 */
public record LabFloat(double kilograms, double volume, double draught, double righting, double lean) {

    /** Whether she floats. */
    public boolean floats() {
        return false;
    }

    /** Whether she tips over once she floats. */
    public boolean tips() {
        return false;
    }

    /** Not worked out yet. */
    public static LabFloat sealed(LabHull ship, MaterialTable table) {
        return new LabFloat(0.0, 0.0, 0.0, 0.0, 0.0);
    }
}
