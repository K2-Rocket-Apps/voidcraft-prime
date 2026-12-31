package dev.voidcraft.engine.solver;

import dev.voidcraft.engine.material.MaterialRow;
import dev.voidcraft.engine.material.MaterialTable;
import dev.voidcraft.engine.material.Place;
import dev.voidcraft.model.block.BlockTypeId;
import java.util.Arrays;

/** The rows of one table as plain numbers, by row number. Row 0 is no block. */
final class Materials {

    private static final BlockTypeId ROCK = new BlockTypeId("minecraft", "stone");

    final MaterialTable table;
    /** Newtons for each square metre a block pushes with until its crush work is used up. */
    final double[] push;
    final double[] staticStrength;
    final double[] shear;
    final double[] crush;
    final double[] tear;
    final double[] grip;
    final double[] kilograms;
    /** The least work that tears a joint apart, of those that take any. */
    final double leastTear;
    /** The same rows, each as one. */
    final Strength[] strength;
    /** What rock in the ground holds. Packed soil never holds more. */
    final Strength rock;

    Materials(MaterialTable table) {
        this.table = table;
        int rows = table.rows().size() + 1;
        this.push = new double[rows];
        this.staticStrength = new double[rows];
        this.shear = new double[rows];
        this.crush = new double[rows];
        this.tear = new double[rows];
        this.grip = new double[rows];
        this.kilograms = new double[rows];
        this.strength = new Strength[rows];
        for (int number = 1; number < rows; number++) {
            MaterialRow row = table.row(number);
            // The crush work of a block over the one block it is crushed along is a push.
            push[number] = Math.max(row.staticStrength(), row.crushWork());
            staticStrength[number] = row.staticStrength();
            shear[number] = row.shearStrength();
            crush[number] = row.crushWork();
            tear[number] = row.tearWork();
            grip[number] = row.grip();
            kilograms[number] = row.kilograms();
            strength[number] = new Strength(push[number], staticStrength[number], shear[number], crush[number],
                    tear[number]);
        }
        this.leastTear = Arrays.stream(tear).filter(joules -> joules > 0.0).min().orElse(Double.POSITIVE_INFINITY);
        this.rock = strength[table.number(ROCK, Place.GROUND)];
    }
}
