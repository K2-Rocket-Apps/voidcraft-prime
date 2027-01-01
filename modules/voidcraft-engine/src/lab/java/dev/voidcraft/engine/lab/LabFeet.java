package dev.voidcraft.engine.lab;

import dev.voidcraft.engine.contact.Strut;
import dev.voidcraft.engine.material.MaterialRow;
import dev.voidcraft.engine.material.MaterialTable;
import dev.voidcraft.engine.material.Place;
import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockFacing;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalDouble;
import java.util.function.ToIntFunction;

/**
 * Landing feet for a ship that has none, or too few, so that she can be set down in the lab. A foot is one block of
 * landing gear that gives way by half a block. It stands one block below the lowest block of the ship, or three on
 * soil, and a leg of strategic armour joins it to her.
 *
 * @param hull the ship with legs and feet
 * @param feet the feet, for the region
 */
public record LabFeet(LabHull hull, List<Strut> feet) {

    /** Newtons one foot pushes with while it gives way. */
    public static final double PUSH = 7.0e6;
    /** How far a foot gives way, in blocks. */
    public static final double GIVE = 0.5;

    /** How far below her lowest block she stands on soil. */
    private static final int SOIL_LEG = 3;

    private static final BlockTypeId GEAR = LabTables.block("voidcraft:landing_gear");
    private static final BlockTypeId LEG = LabTables.block("voidcraft:strategic_armor");

    /** A ship on her own keel. */
    public static LabFeet none(LabHull hull) {
        return new LabFeet(hull, List.of());
    }

    /**
     * Legs of strategic armour under her bow and her stern and none between: the worst way to stand. The legs of one
     * end alone would carry her and half of her weight again.
     */
    public static LabFeet atHerEnds(LabHull hull, MaterialTable table) {
        Map<Long, BlockCell> lowest = new HashMap<>();
        double kilograms = 0.0;
        for (int index = 0; index < hull.count(); index++) {
            BlockCell cell = hull.cell(index);
            MaterialRow row = table.row(table.number(hull.block(index), Place.HULL));
            kilograms += row.kilograms();
            if (row.touches()) {
                // Cells come from the bottom up, so the first one of a column is its lowest.
                lowest.putIfAbsent(key(cell.x(), cell.z()), cell);
            }
        }
        List<BlockCell> columns = new ArrayList<>(lowest.values());
        boolean alongX = spread(columns, BlockCell::x) > spread(columns, BlockCell::z);
        ToIntFunction<BlockCell> along = alongX ? BlockCell::x : BlockCell::z;
        columns.sort(Comparator.comparingInt(along).thenComparingInt(BlockCell::x).thenComparingInt(BlockCell::z));
        double carries = LabKeel.push(table.row(table.number(LEG, Place.HULL)));
        int each = Math.max(2, (int) Math.ceil(1.5 * kilograms * LabKeel.GRAVITY / carries));
        int rows = Math.min(columns.size() / 2, each) - 1;
        int bow = along.applyAsInt(columns.get(rows));
        int stern = along.applyAsInt(columns.get(columns.size() - 1 - rows));
        int bottom = columns.stream().mapToInt(BlockCell::y).min().orElseThrow() - 1;
        LabHull.Builder with = LabHull.builder(hull.name() + " on legs at her ends");
        for (int index = 0; index < hull.count(); index++) {
            BlockCell cell = hull.cell(index);
            with.put(cell.x(), cell.y(), cell.z(), hull.block(index));
        }
        for (BlockCell column : columns) {
            int at = along.applyAsInt(column);
            for (int y = bottom; (at <= bow || at >= stern) && y < column.y(); y++) {
                with.put(column.x(), y, column.z(), LEG);
            }
        }
        return none(with.build());
    }

    private static int spread(List<BlockCell> columns, ToIntFunction<BlockCell> along) {
        return columns.stream().mapToInt(along).max().orElseThrow() - columns.stream().mapToInt(along).min()
                .orElseThrow();
    }

    /**
     * What a ship stands on when she is set down on rock with others on her back that weigh so many kilograms: her own
     * keel, or feet when it does not hold them all with a fifth to spare. Empty when there is no room for enough feet.
     */
    public static Optional<LabFeet> standing(LabHull hull, MaterialTable table, double speed, double onHerBack) {
        LabKeel keel = LabKeel.onRock(hull, table);
        return keel.carries(keel.kilograms() + onHerBack) ? Optional.of(none(hull))
                : find(hull, table, speed, onHerBack);
    }

    /** Whether every block of a ship's lowest layer is stone. Stone in a hull holds less than soil does. */
    public static boolean standsOnStone(LabHull hull) {
        BlockTypeId stone = LabTables.block("minecraft:stone");
        // Cells come from the bottom up.
        for (int index = 0; index < hull.count() && hull.cell(index).y() == hull.cell(0).y(); index++) {
            if (!hull.block(index).equals(stone)) {
                return false;
            }
        }
        return true;
    }

    /** How many feet stop a ship of this weight at this speed: her motion and half a block of falling. */
    public static int needed(double kilograms, double speed) {
        return (int) Math.ceil((0.5 * kilograms * speed * speed + kilograms * 10.0 * GIVE) / (PUSH * GIVE));
    }

    /** Puts enough feet under a ship to set her down at a speed, with a fifth to spare, far apart from each other. */
    public static LabFeet under(LabHull hull, MaterialTable table, double speed) {
        return find(hull, table, speed, 0.0).orElseThrow(() -> new IllegalArgumentException(hull.name()
                + " has no room for as many feet as she needs at " + speed + " m/s"));
    }

    /**
     * The same on soil. Feet go into it, so she gets longer legs, and so many of them that by a hand sum she stops half
     * a block above the ground or higher. Where there is no room for so many the legs get longer still: packed soil
     * holds more.
     */
    public static LabFeet onSoil(LabHull hull, MaterialTable table, double speed) {
        for (int leg = SOIL_LEG;; leg++) {
            for (int count = 4;; count *= 2) {
                LabFeet feet = under(hull, table, speed, 0.0, leg, count, Integer.MAX_VALUE, Optional.empty());
                OptionalDouble deep = LabKeel.onRock(feet.hull(), table).depthInSoil(table, speed);
                if (deep.isPresent() && deep.getAsDouble() <= leg - 0.5) {
                    return feet;
                }
                if (feet.feet().size() < count) {
                    break;
                }
            }
        }
    }

    /**
     * The same for a ship with other ships on her back that weigh so many kilograms. Legs have weight too, so they
     * need feet of their own. Those under the high parts of a big ship weigh more than their feet can stop: when twice
     * as many feet as she needs without legs do not hold her with them, only her lower parts get any.
     */
    static Optional<LabFeet> find(LabHull hull, MaterialTable table, double speed, double onHerBack) {
        return find(hull, table, speed, onHerBack, Optional.empty(), 4);
    }

    /** Arrange the feet about the load of the whole stack when the cargo is off centre. */
    static Optional<LabFeet> find(LabHull hull, MaterialTable table, double speed, double onHerBack,
            Optional<Seat.Load> load, int minimum) {
        int bottom = hull.cell(0).y();
        int without = withSpare(LabKeel.onRock(hull, table).kilograms() + onHerBack, speed);
        for (int high = hull.cell(hull.count() - 1).y() - bottom;; high /= 2) {
            int needed = Math.max(minimum, without);
            LabFeet feet;
            int asked;
            do {
                asked = needed;
                feet = under(hull, table, speed, onHerBack, 1, asked, high, load);
                needed = withSpare(LabKeel.onRock(feet.hull, table).kilograms() + onHerBack, speed);
                if (feet.feet.size() >= Math.max(minimum, needed)) {
                    return Optional.of(feet);
                }
            } while (feet.feet.size() >= asked && needed <= 2 * without);
            if (high == 0) {
                return Optional.empty();
            }
        }
    }

    /** What is needed, with a fifth to spare. */
    private static int withSpare(double kilograms, double speed) {
        return (int) Math.ceil(LabKeel.SPARE * needed(kilograms, speed));
    }

    /** As many feet as that, or as many as there is room for, under blocks at most so high above her lowest one. */
    private static LabFeet under(LabHull hull, MaterialTable table, double speed, double onHerBack, int below,
            int atLeast, int high, Optional<Seat.Load> load) {
        Map<Long, int[]> under = new HashMap<>();
        double[] sum = new double[4];
        int lowest = Integer.MAX_VALUE;
        for (int index = 0; index < hull.count(); index++) {
            BlockCell cell = hull.cell(index);
            var row = table.row(table.number(hull.block(index), Place.HULL));
            double kg = row.kilograms();
            sum[0] += kg;
            sum[1] += kg * (cell.x() + 0.5);
            sum[2] += kg * (cell.z() + 0.5);
            if (row.touches()) {
                lowest = Math.min(lowest, cell.y());
                // Cells come from the bottom up, so the first one of a column is its lowest.
                under.putIfAbsent((long) cell.x() << 32 | cell.z() & 0xFFFFFFFFL, new int[] {cell.x(), cell.y(),
                    cell.z()});
            }
        }
        List<int[]> free = new ArrayList<>(under.values());
        int bottom = lowest;
        free.removeIf(column -> column[1] - bottom > high);
        free.sort((a, b) -> a[0] != b[0] ? Integer.compare(a[0], b[0]) : Integer.compare(a[2], b[2]));
        int count = Math.max(atLeast, withSpare(sum[0] + onHerBack, speed));
        double x = load.map(Seat.Load::x).orElse(sum[1] / sum[0]);
        double z = load.map(Seat.Load::z).orElse(sum[2] / sum[0]);
        List<int[]> chosen = spread(free, count, x, z);
        LabHull.Builder with = hull.withGear(" on feet");
        List<Strut> feet = new ArrayList<>();
        for (int[] column : chosen) {
            int foot = lowest - below;
            for (int y = foot; y < column[1]; y++) {
                with.put(column[0], y, column[2], y == foot ? GEAR : LEG);
            }
            feet.add(new Strut(new BlockCell(column[0], foot, column[2]), BlockFacing.DOWN, GIVE, PUSH, 0.1));
        }
        return new LabFeet(with.build(), feet);
    }

    /**
     * Takes places in pairs, one on each side of the centre of mass, each pair as far as it can be from the places
     * taken before. So the feet carry the same load, and they stand wide apart. There may be room for fewer.
     */
    static List<int[]> spread(List<int[]> free, int count, double x, double z) {
        Map<Long, int[]> at = new HashMap<>();
        free.forEach(column -> at.put(key(column[0], column[2]), column));
        double[] nearest = new double[free.size()];
        Arrays.fill(nearest, Double.POSITIVE_INFINITY);
        List<int[]> chosen = new ArrayList<>();
        while (chosen.size() < count) {
            int best = -1;
            double far = 0.5;
            for (int index = 0; index < nearest.length; index++) {
                int[] column = free.get(index);
                // The first pair has nothing to stay away from, so it goes as far out as it can.
                double from = chosen.isEmpty() ? square(column[0] + 0.5 - x, column[2] + 0.5 - z) : nearest[index];
                if (from > far && at.containsKey(mirrored(column, x, z))) {
                    best = index;
                    far = from;
                }
            }
            if (best < 0) {
                return chosen;
            }
            int[] across = at.get(mirrored(free.get(best), x, z));
            for (int[] column : across == free.get(best) ? List.of(across) : List.of(free.get(best), across)) {
                chosen.add(column);
                for (int index = 0; index < nearest.length; index++) {
                    int[] other = free.get(index);
                    nearest[index] = Math.min(nearest[index], square(other[0] - column[0], other[2] - column[2]));
                }
            }
        }
        return chosen;
    }

    private static double square(double x, double z) {
        return x * x + z * z;
    }

    private static long key(int x, int z) {
        return (long) x << 32 | z & 0xFFFFFFFFL;
    }

    private static long mirrored(int[] column, double x, double z) {
        return key((int) Math.floor(2 * x - column[0] - 0.5), (int) Math.floor(2 * z - column[2] - 0.5));
    }
}
