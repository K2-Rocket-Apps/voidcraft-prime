package dev.voidcraft.engine.solver;

import dev.voidcraft.engine.body.EngineBody;
import dev.voidcraft.model.space.BlockCell;

/** Looks whether anything of another body, or of the ground, is in a cell of a body where she has no block. */
final class Probe {

    /** A touch may leave two blocks this deep in each other. */
    private static final double TOUCH = 0.25;

    private Probe() {
    }

    static boolean taken(EngineBody body, BlockCell cell, Mover other) {
        Mover own = new Mover(body, 0, Outside.NONE, false);
        double[] r = PairLook.turn(own, other);
        double[] reach = new double[3];
        double[] at = new double[3];
        double[] middle = {cell.x() + 0.5, cell.y() + 0.5, cell.z() + 0.5};
        double[] way = new double[3];
        for (int axis = 0; axis < 3; axis++) {
            way[axis] = own.pivot[axis] - other.pivot[axis] + own.r[3 * axis] * middle[0]
                    + own.r[3 * axis + 1] * middle[1] + own.r[3 * axis + 2] * middle[2];
        }
        for (int axis = 0; axis < 3; axis++) {
            at[axis] = other.r[axis] * way[0] + other.r[3 + axis] * way[1] + other.r[6 + axis] * way[2];
            reach[axis] = 0.5 * (Math.abs(r[3 * axis]) + Math.abs(r[3 * axis + 1]) + Math.abs(r[3 * axis + 2]));
        }
        int[] low = new int[3];
        int[] high = new int[3];
        for (int axis = 0; axis < 3; axis++) {
            low[axis] = (int) Math.floor(at[axis] - reach[axis]);
            high[axis] = (int) Math.floor(at[axis] + reach[axis]);
        }
        if (other.ground != null) {
            other.ground.need(low[0], low[1], low[2], high[0], high[1], high[2]);
        }
        for (int y = low[1]; y <= high[1]; y++) {
            for (int z = low[2]; z <= high[2]; z++) {
                for (int x = low[0]; x <= high[0]; x++) {
                    if (other.cells.solid(x, y, z) && Boxes.deep(0, other.cells.depthAt(x, y, z).packed(),
                            at[0] - x - 0.5, at[1] - y - 0.5, at[2] - z - 0.5, r) > TOUCH) {
                        return true;
                    }
                }
            }
        }
        return false;
    }
}
