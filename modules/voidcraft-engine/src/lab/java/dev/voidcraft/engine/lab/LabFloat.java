package dev.voidcraft.engine.lab;

import dev.voidcraft.engine.material.MaterialRow;
import dev.voidcraft.engine.material.MaterialTable;
import dev.voidcraft.engine.material.Place;
import java.util.ArrayDeque;
import java.util.BitSet;
import java.util.Deque;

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

    /** Kilograms of a block of water. */
    public static final double WATER = 1000.0;

    /** Whether she floats. */
    public boolean floats() {
        return volume * WATER > kilograms;
    }

    /** Whether she tips over once she floats. */
    public boolean tips() {
        return righting <= 0.0;
    }

    public static LabFloat sealed(LabHull ship, MaterialTable table) {
        Box box = new Box(ship, table);
        box.pourIn();
        return box.swim();
    }

    /** Her blocks in a box that has one free cell around her on every side. */
    private static final class Box {

        final int[] low = {Integer.MAX_VALUE, Integer.MAX_VALUE, Integer.MAX_VALUE};
        final int[] size = new int[3];
        final BitSet solid = new BitSet();
        final BitSet wet = new BitSet();
        double kilograms;
        /** Kilograms times the middle of each block. */
        final double[] moment = new double[3];

        Box(LabHull ship, MaterialTable table) {
            int[] high = {Integer.MIN_VALUE, Integer.MIN_VALUE, Integer.MIN_VALUE};
            for (int index = 0; index < ship.count(); index++) {
                int[] cell = {ship.cell(index).x(), ship.cell(index).y(), ship.cell(index).z()};
                for (int axis = 0; axis < 3; axis++) {
                    low[axis] = Math.min(low[axis], cell[axis] - 1);
                    high[axis] = Math.max(high[axis], cell[axis] + 1);
                }
            }
            for (int axis = 0; axis < 3; axis++) {
                size[axis] = high[axis] - low[axis] + 1;
            }
            ship.forEach(table, (x, y, z, row) -> {
                MaterialRow block = table.row(row);
                kilograms += block.kilograms();
                moment[0] += block.kilograms() * (x - low[0] + 0.5);
                moment[1] += block.kilograms() * (y - low[1] + 0.5);
                moment[2] += block.kilograms() * (z - low[2] + 0.5);
                if (block.touches()) {
                    solid.set(at(x - low[0], y - low[1], z - low[2]));
                }
            });
        }

        int at(int x, int y, int z) {
            return (y * size[2] + z) * size[0] + x;
        }

        /** Lets water in from outside, wherever no block is in its way. */
        void pourIn() {
            Deque<int[]> next = new ArrayDeque<>();
            next.add(new int[] {0, 0, 0});
            wet.set(0);
            while (!next.isEmpty()) {
                int[] cell = next.poll();
                for (int way = 0; way < 6; way++) {
                    int[] to = cell.clone();
                    to[way >> 1] += (way & 1) == 0 ? 1 : -1;
                    if (to[way >> 1] < 0 || to[way >> 1] >= size[way >> 1]) {
                        continue;
                    }
                    int index = at(to[0], to[1], to[2]);
                    if (!solid.get(index) && !wet.get(index)) {
                        wet.set(index);
                        next.add(to);
                    }
                }
            }
        }

        LabFloat swim() {
            double[][] layers = new double[size[1]][];
            double volume = 0;
            for (int y = 0; y < size[1]; y++) {
                layers[y] = layer(y);
                volume += layers[y][0];
            }
            double wanted = kilograms / WATER;
            double[] middle = new double[3];
            double under = 0;
            int y = 0;
            double part = 0;
            for (; y < size[1]; y++) {
                double[] layer = layers[y];
                part = layer[0] == 0 ? 0 : Math.min(1, (wanted - under) / layer[0]);
                under += part * layer[0];
                middle[0] += part * layer[1];
                middle[1] += part * layer[0] * (y + 0.5 * part);
                middle[2] += part * layer[2];
                if (under >= wanted) {
                    break;
                }
            }
            int top = Math.min(y, size[1] - 1);
            double draught = y >= size[1] ? size[1] - 2 : y + part - 1;
            double[] cut = layers[top];
            double x = cut[1] / cut[0];
            double z = cut[2] / cut[0];
            double across = cut[3] - cut[0] * x * x + cut[0] / 12;
            double along = cut[4] - cut[0] * z * z + cut[0] / 12;
            double both = cut[5] - cut[0] * x * z;
            double least = 0.5 * (across + along) - Math.hypot(0.5 * (across - along), both);
            double righting = (cut[0] == 0 ? 0 : least / under) + middle[1] / under - moment[1] / kilograms;
            double beside = Math.hypot(middle[0] / under - moment[0] / kilograms,
                    middle[2] / under - moment[2] / kilograms);
            return new LabFloat(kilograms, volume, draught, righting, Math.toDegrees(Math.atan2(beside,
                    Math.max(righting, 0))));
        }

        /** The dry cells of a layer: how many, and the sums of x, z, x times x, z times z and x times z. */
        private double[] layer(int y) {
            double[] sums = new double[6];
            for (int z = 0; z < size[2]; z++) {
                int row = at(0, y, z);
                for (int x = wet.nextClearBit(row) - row; x < size[0]; x = wet.nextClearBit(row + x + 1) - row) {
                    double dx = x + 0.5;
                    double dz = z + 0.5;
                    sums[0]++;
                    sums[1] += dx;
                    sums[2] += dz;
                    sums[3] += dx * dx;
                    sums[4] += dz * dz;
                    sums[5] += dx * dz;
                }
            }
            return sums;
        }
    }
}
