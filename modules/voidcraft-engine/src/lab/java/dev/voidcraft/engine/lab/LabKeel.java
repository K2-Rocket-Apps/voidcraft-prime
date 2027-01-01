package dev.voidcraft.engine.lab;

import dev.voidcraft.engine.material.MaterialRow;
import dev.voidcraft.engine.material.MaterialTable;
import dev.voidcraft.engine.material.Place;
import dev.voidcraft.model.space.BlockCell;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.OptionalDouble;
import java.util.SortedMap;
import java.util.TreeMap;
import java.util.function.DoubleUnaryOperator;

/**
 * Hand sums about what a ship stands on, level and upright. They use the table and the push rule and nothing of the
 * solver, so that a landing in the lab can be compared with them.
 *
 * @param kilograms what she weighs
 * @param cells     how many blocks touch what she stands on
 * @param push      newtons these blocks push with before they break
 * @param balanced  whether her centre of mass is above them, half a block from the edge or more
 * @param level     newtons these blocks hold while she stays level: the ones far from her centre of mass can only push
 *                  as hard as others on its other side do
 * @param columns   how many of her columns end at each height above her lowest layer
 */
public record LabKeel(double kilograms, int cells, double push, boolean balanced, double level,
        SortedMap<Integer, Integer> columns) {

    /** Metres a second each second, as the game has it now. */
    public static final double GRAVITY = 10.0;
    /** What a keel must hold to be landed on: her weight and a fifth. */
    public static final double SPARE = 1.2;

    /** How hard a block pushes back, in newtons: its static strength, or its crush work over one block. */
    public static double push(MaterialRow row) {
        return Math.max(row.staticStrength(), row.crushWork());
    }

    /** What a ship stands on when she is on hard flat rock. */
    public static LabKeel onRock(LabHull ship, MaterialTable table) {
        Outline own = new Outline(ship, table);
        int bottom = own.lowest();
        SortedMap<Integer, Integer> columns = new TreeMap<>();
        List<int[]> touching = new ArrayList<>();
        List<Double> pushes = new ArrayList<>();
        double push = 0;
        for (Map.Entry<Long, BlockCell> end : own.low.entrySet()) {
            columns.merge(end.getValue().y() - bottom, 1, Integer::sum);
            if (end.getValue().y() == bottom) {
                touching.add(new int[] {end.getValue().x(), end.getValue().z()});
                pushes.add(own.lowPush.get(end.getKey()));
                push += own.lowPush.get(end.getKey());
            }
        }
        return new LabKeel(own.kilograms, touching.size(), push, around(touching, own.x, own.z),
                level(touching, pushes, own.x, own.z), columns);
    }

    /** What the blocks under her hold, as a share of her weight. */
    public double share() {
        return push / (kilograms * GRAVITY);
    }

    /** Whether they carry her with a fifth to spare. */
    public boolean carriesHer() {
        return carries(kilograms);
    }

    /** Whether they carry this weight above her centre of mass, with a fifth to spare. */
    public boolean carries(double weight) {
        return balanced && level >= SPARE * weight * GRAVITY;
    }

    /**
     * The most newtons that blocks hold together above a point without turning about it, when each pushes with at most
     * so much. No way to lean may be left over: it is the least sum of push x (1 + a x + b z), over the blocks where
     * this is more than nothing, that any a and b give.
     */
    static double level(List<int[]> cells, List<Double> push, double x, double z) {
        return least(a -> least(b -> {
            double sum = 0;
            for (int index = 0; index < cells.size(); index++) {
                int[] cell = cells.get(index);
                sum += push.get(index) * Math.max(0, 1 + a * (cell[0] + 0.5 - x) + b * (cell[1] + 0.5 - z));
            }
            return sum;
        }));
    }

    /** A support very near the centre can have an arbitrarily short arm. Bracket the minimum before narrowing. */
    private static double least(DoubleUnaryOperator of) {
        double middle = of.applyAsDouble(0);
        double low = -2;
        double high = 2;
        double left = of.applyAsDouble(low);
        double right = of.applyAsDouble(high);
        if (left < middle || right < middle) {
            double edge = left < right ? low : high;
            double value = Math.min(left, right);
            while (value > 0) {
                edge *= 2;
                double next = of.applyAsDouble(edge);
                if (next >= value) {
                    break;
                }
                value = next;
            }
            low = Math.min(0, edge);
            high = Math.max(0, edge);
        }
        // Reuse one sample on each cut. This solve is nested, once for each axis.
        double ratio = (Math.sqrt(5) - 1) / 2;
        double a = high - ratio * (high - low);
        double b = low + ratio * (high - low);
        double first = of.applyAsDouble(a);
        double second = of.applyAsDouble(b);
        for (int round = 0; round < 60 && a < b; round++) {
            if (first < second) {
                high = b;
                b = a;
                second = first;
                a = high - ratio * (high - low);
                first = of.applyAsDouble(a);
            } else {
                low = a;
                a = b;
                first = second;
                b = low + ratio * (high - low);
                second = of.applyAsDouble(b);
            }
        }
        return Math.min(middle, Math.min(first, second));
    }

    /** Whether some of these cells, given as x and z, reach half a block past a point whichever way one looks. */
    static boolean around(List<int[]> cells, double x, double z) {
        for (int part = 0; part < 64; part++) {
            double dx = Math.cos(part * Math.PI / 32);
            double dz = Math.sin(part * Math.PI / 32);
            double most = Double.NEGATIVE_INFINITY;
            for (int[] cell : cells) {
                double atX = cell[0] + (dx > 0 ? 1 : 0);
                double atZ = cell[1] + (dz > 0 ? 1 : 0);
                most = Math.max(most, dx * (atX - x) + dz * (atZ - z));
            }
            if (most < 0.5) {
                return false;
            }
        }
        return true;
    }

    /**
     * How deep she goes into soil before she stops, set down level at a speed. A column of soil holds its row, once
     * more for every block of it that is packed already, and never more than stone. Empty when 200 blocks do not stop
     * her.
     */
    public OptionalDouble depthInSoil(MaterialTable table, double speed) {
        double soil = push(table.row(table.number(LabTables.block("minecraft:dirt"), Place.GROUND)));
        double stone = push(table.row(table.number(LabTables.block("minecraft:stone"), Place.GROUND)));
        double step = 0.05;
        double motion = 0.5 * kilograms * speed * speed;
        for (double depth = 0; depth < 200; depth += step) {
            double held = 0;
            for (Map.Entry<Integer, Integer> entry : columns.entrySet()) {
                double in = depth - entry.getKey();
                held += in > 0 ? entry.getValue() * Math.min(stone, soil * (1 + Math.floor(in))) : 0;
            }
            motion += (kilograms * GRAVITY - held) * step;
            if (motion <= 0) {
                return OptionalDouble.of(depth + step);
            }
        }
        return OptionalDouble.empty();
    }

    /** The lowest block of every column of a ship that can touch something. */
    private static final class Outline {

        final Map<Long, BlockCell> low = new HashMap<>();
        final Map<Long, Double> lowPush = new HashMap<>();
        double kilograms;
        double x;
        double z;

        Outline(LabHull ship, MaterialTable table) {
            for (int index = 0; index < ship.count(); index++) {
                BlockCell cell = ship.cell(index);
                MaterialRow row = table.row(table.number(ship.block(index), Place.HULL));
                kilograms += row.kilograms();
                x += row.kilograms() * (cell.x() + 0.5);
                z += row.kilograms() * (cell.z() + 0.5);
                if (row.touches()) {
                    // Cells come from the bottom up.
                    long column = (long) cell.x() << 32 | cell.z() & 0xFFFFFFFFL;
                    if (low.putIfAbsent(column, cell) == null) {
                        lowPush.put(column, push(row));
                    }
                }
            }
            x /= kilograms;
            z /= kilograms;
        }

        int lowest() {
            return low.values().stream().mapToInt(BlockCell::y).min().orElseThrow();
        }
    }
}
