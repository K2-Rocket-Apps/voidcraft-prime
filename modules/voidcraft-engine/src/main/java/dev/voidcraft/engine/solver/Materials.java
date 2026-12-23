package dev.voidcraft.engine.solver;

import dev.voidcraft.engine.material.MaterialRow;
import dev.voidcraft.engine.material.MaterialTable;

/** The rows of one table as plain numbers, by row number. Row 0 is no block. */
final class Materials {

    final MaterialTable table;
    /** Newtons for each square metre a block pushes with until its crush work is used up. */
    final double[] push;
    final double[] staticStrength;
    final double[] shear;
    final double[] crush;
    final double[] tear;
    final double[] grip;
    final double[] kilograms;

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
        }
    }
}
