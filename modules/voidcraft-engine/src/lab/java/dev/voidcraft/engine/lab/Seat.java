package dev.voidcraft.engine.lab;

import dev.voidcraft.engine.material.MaterialRow;
import dev.voidcraft.engine.material.MaterialTable;
import dev.voidcraft.engine.material.Place;
import dev.voidcraft.model.space.BlockCell;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;

/**
 * A place on the back of one level ship where another one stands: her centre of mass is above blocks that touch, these
 * blocks hold her with a fifth to spare, and the two together do not tip over on what the lower one stands on. Most
 * backs are uneven, so two ships that are exactly above each other often have no such place, and one a few blocks to
 * the side has.
 *
 * @param x      how many blocks further along x the pivot of the upper ship is
 * @param z      how many blocks further along z
 * @param height how many blocks higher
 * @param cells  how many blocks touch
 * @param share  what they hold, as a share of the upper ship's weight
 */
public record Seat(int x, int z, int height, int cells, double share) {

    /** How far to the side a place is looked for, in blocks. */
    private static final int FAR = 24;

    /** The place nearest to straight above, or nothing if there is none. */
    public static Optional<Seat> find(LabHull lower, LabHull upper, MaterialTable table) {
        Side back = new Side(lower, table, true);
        Side ground = new Side(lower, table, false);
        Side keel = new Side(upper, table, false);
        List<int[]> places = new ArrayList<>();
        for (int x = -FAR; x <= FAR; x++) {
            for (int z = -FAR; z <= FAR; z++) {
                places.add(new int[] {x, z});
            }
        }
        places.sort((a, b) -> Integer.compare(a[0] * a[0] + a[1] * a[1], b[0] * b[0] + b[1] * b[1]));
        return places.stream().map(place -> at(back, ground, keel, place[0], place[1])).flatMap(Optional::stream)
                .findFirst();
    }

    private static Optional<Seat> at(Side back, Side ground, Side keel, int x, int z) {
        int height = Integer.MIN_VALUE;
        for (int[] column : keel.columns) {
            int under = back.at(column[0] + x, column[1] + z);
            height = under < 0 ? height : Math.max(height, back.columns.get(under)[2] + 1 - column[2]);
        }
        List<int[]> touching = new ArrayList<>();
        double push = 0;
        for (int index = 0; index < keel.columns.size(); index++) {
            int[] column = keel.columns.get(index);
            int under = back.at(column[0] + x, column[1] + z);
            if (under >= 0 && back.columns.get(under)[2] + 1 - column[2] == height) {
                touching.add(column);
                push += Math.min(keel.push.get(index), back.push.get(under));
            }
        }
        double share = push / (keel.kilograms * LabKeel.GRAVITY);
        double both = back.kilograms + keel.kilograms;
        double bothX = (back.x * back.kilograms + (keel.x + x) * keel.kilograms) / both;
        double bothZ = (back.z * back.kilograms + (keel.z + z) * keel.kilograms) / both;
        int bottom = ground.columns.stream().mapToInt(column -> column[2]).min().orElseThrow();
        boolean stands = share >= LabKeel.SPARE && LabKeel.around(touching, keel.x, keel.z)
                && LabKeel.around(ground.columns.stream().filter(column -> column[2] == bottom).toList(), bothX, bothZ);
        return stands ? Optional.of(new Seat(x, z, height, touching.size(), share)) : Optional.empty();
    }

    /** The highest or the lowest block of every column of a ship that can touch something. */
    private static final class Side {

        /** x, z and y of each. */
        final List<int[]> columns = new ArrayList<>();
        final List<Double> push = new ArrayList<>();
        final double kilograms;
        final double x;
        final double z;
        private final int[] numbers;
        private final int lowX;
        private final int lowZ;
        private final int wide;
        private final int deep;

        Side(LabHull ship, MaterialTable table, boolean top) {
            int[] from = {Integer.MAX_VALUE, Integer.MAX_VALUE};
            int[] to = {Integer.MIN_VALUE, Integer.MIN_VALUE};
            for (int index = 0; index < ship.count(); index++) {
                BlockCell cell = ship.cell(index);
                from[0] = Math.min(from[0], cell.x());
                from[1] = Math.min(from[1], cell.z());
                to[0] = Math.max(to[0], cell.x());
                to[1] = Math.max(to[1], cell.z());
            }
            lowX = from[0];
            lowZ = from[1];
            wide = to[0] - lowX + 1;
            deep = to[1] - lowZ + 1;
            numbers = new int[wide * deep];
            Arrays.fill(numbers, -1);
            double mass = 0;
            double sumX = 0;
            double sumZ = 0;
            for (int index = 0; index < ship.count(); index++) {
                BlockCell cell = ship.cell(index);
                MaterialRow row = table.row(table.number(ship.block(index), Place.HULL));
                mass += row.kilograms();
                sumX += row.kilograms() * (cell.x() + 0.5);
                sumZ += row.kilograms() * (cell.z() + 0.5);
                int slot = (cell.x() - lowX) * deep + cell.z() - lowZ;
                if (!row.touches() || !top && numbers[slot] >= 0) {
                    continue;
                }
                // Cells come from the bottom up.
                int[] column = {cell.x(), cell.z(), cell.y()};
                if (numbers[slot] < 0) {
                    numbers[slot] = columns.size();
                    columns.add(column);
                    push.add(LabKeel.push(row));
                } else {
                    columns.set(numbers[slot], column);
                    push.set(numbers[slot], LabKeel.push(row));
                }
            }
            kilograms = mass;
            x = sumX / mass;
            z = sumZ / mass;
        }

        /** The number of the column at a place, or -1. */
        int at(int atX, int atZ) {
            int across = atX - lowX;
            int along = atZ - lowZ;
            return across < 0 || along < 0 || across >= wide || along >= deep ? -1 : numbers[across * deep + along];
        }
    }
}
