package dev.voidcraft.engine.lab;

import dev.voidcraft.engine.material.MaterialRow;
import dev.voidcraft.engine.material.MaterialTable;
import dev.voidcraft.engine.material.Place;
import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.space.BlockCell;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.stream.Stream;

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
 * @param load   where the two ships together bear on the ground
 */
public record Seat(int x, int z, int height, int cells, double share, Load load) {

    /** Force that each interface can balance at the centre of the load above it, in newtons. */
    public record Load(double x, double z, double support, double weight, double deck, double cargo) {

        boolean holds() {
            return support >= LabKeel.SPARE * weight && deck >= LabKeel.SPARE * cargo;
        }
    }

    /** How far to the side a place is looked for, in blocks. */
    private static final int FAR = 24;

    /**
     * The place nearest to straight above, or nothing if there is none. A place where the blocks hold her while she
     * stays level comes first, and so do the ones under the lower ship. Where there is none the blocks need only hold
     * her weight together, and she may lean until others touch as well. Every stone of her lowest layer needs a
     * block under it, because stone that sticks out tears off.
     */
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
        return Stream.of(true, false).flatMap(level -> places.stream().map(place -> at(back, ground, keel, place[0],
                place[1], level))).flatMap(Optional::stream).findFirst();
    }

    /**
     * A level static load need not be level on impact. At first all touching cells can push at
     * capacity, even the ones far from the centre of mass. Try translating the upper hull to put
     * her centre above that resultant. Accept only a strictly stronger balanced seat on the same
     * two hulls, checking every column, the stones and the lower keel again after each move.
     */
    Seat forLanding(LabHull lower, LabHull upper, MaterialTable table) {
        Side back = new Side(lower, table, true);
        Side ground = new Side(lower, table, false);
        Side keel = new Side(upper, table, false);
        Seat best = this;
        while (true) {
            double force = 0;
            double xMoment = 0;
            double zMoment = 0;
            for (int index = 0; index < keel.columns.size(); index++) {
                int[] column = keel.columns.get(index);
                int under = back.at(column[0] + best.x, column[1] + best.z);
                if (under >= 0 && back.columns.get(under)[2] + 1 - column[2] == best.height) {
                    double push = Math.min(keel.push.get(index), back.push.get(under));
                    force += push;
                    xMoment += push * (column[0] + 0.5 - keel.x);
                    zMoment += push * (column[1] + 0.5 - keel.z);
                }
            }
            int dx = (int) Math.round(xMoment / force);
            int dz = (int) Math.round(zMoment / force);
            if (dx == 0 && dz == 0) {
                return best;
            }
            Optional<Seat> next = at(back, ground, keel, best.x + dx, best.z + dz, true);
            if (next.isEmpty() || next.get().load.deck <= best.load.deck) {
                return best;
            }
            best = next.get();
        }
    }

    /**
     * Keep the deck feet on their backing blocks while sizing the lower feet. The deck must already
     * hold the cargo. The lower supports may still need more feet before the stack can land.
     */
    static Optional<Seat> supported(LabHull lower, LabHull upper, MaterialTable table, int x, int z) {
        return at(new Side(lower, table, true), new Side(lower, table, false), new Side(upper, table, false),
                x, z, false).filter(seat -> seat.load.deck >= LabKeel.SPARE * seat.load.cargo);
    }

    private static Optional<Seat> at(Side back, Side ground, Side keel, int x, int z, boolean level) {
        int height = Integer.MIN_VALUE;
        for (int[] column : keel.columns) {
            int under = back.at(column[0] + x, column[1] + z);
            height = under < 0 ? height : Math.max(height, back.columns.get(under)[2] + 1 - column[2]);
        }
        List<int[]> touching = new ArrayList<>();
        List<Double> pushes = new ArrayList<>();
        for (int index = 0; index < keel.columns.size(); index++) {
            int[] column = keel.columns.get(index);
            int under = back.at(column[0] + x, column[1] + z);
            if (under >= 0 && back.columns.get(under)[2] + 1 - column[2] == height) {
                touching.add(column);
                pushes.add(Math.min(keel.push.get(index), back.push.get(under)));
            }
        }
        if (keel.stones.stream().anyMatch(stone -> !touching.contains(stone))) {
            return Optional.empty();
        }
        double weight = keel.kilograms * LabKeel.GRAVITY;
        double share = pushes.stream().mapToDouble(Double::doubleValue).sum() / weight;
        double both = back.kilograms + keel.kilograms;
        double bothX = (back.x * back.kilograms + (keel.x + x) * keel.kilograms) / both;
        double bothZ = (back.z * back.kilograms + (keel.z + z) * keel.kilograms) / both;
        if (share < LabKeel.SPARE || !LabKeel.around(touching, keel.x, keel.z)
                || !LabKeel.around(ground.lowest, bothX, bothZ)) {
            return Optional.empty();
        }
        double deck = LabKeel.level(touching, pushes, keel.x, keel.z);
        if (level && deck < LabKeel.SPARE * weight) {
            return Optional.empty();
        }
        Load load = new Load(bothX, bothZ, LabKeel.level(ground.lowest, ground.lowestPush, bothX, bothZ),
                both * LabKeel.GRAVITY, deck, weight);
        return level && !load.holds() ? Optional.empty()
                : Optional.of(new Seat(x, z, height, touching.size(), share, load));
    }

    /** The highest or the lowest block of every column of a ship that can touch something. */
    private static final class Side {

        /** x, z and y of each. */
        final List<int[]> columns = new ArrayList<>();
        final List<Double> push = new ArrayList<>();
        /** The columns that end lowest, and what they push. */
        final List<int[]> lowest = new ArrayList<>();
        final List<Double> lowestPush = new ArrayList<>();
        /** Those of them that end in stone. */
        final List<int[]> stones = new ArrayList<>();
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
            BlockTypeId stoneBlock = LabTables.block("minecraft:stone");
            List<Boolean> stone = new ArrayList<>();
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
                    stone.add(ship.block(index).equals(stoneBlock));
                } else {
                    columns.set(numbers[slot], column);
                    push.set(numbers[slot], LabKeel.push(row));
                    stone.set(numbers[slot], ship.block(index).equals(stoneBlock));
                }
            }
            kilograms = mass;
            x = sumX / mass;
            z = sumZ / mass;
            int bottom = columns.stream().mapToInt(column -> column[2]).min().orElseThrow();
            for (int index = 0; index < columns.size(); index++) {
                if (columns.get(index)[2] == bottom) {
                    lowest.add(columns.get(index));
                    lowestPush.add(push.get(index));
                    if (stone.get(index)) {
                        stones.add(columns.get(index));
                    }
                }
            }
        }

        /** The number of the column at a place, or -1. */
        int at(int atX, int atZ) {
            int across = atX - lowX;
            int along = atZ - lowZ;
            return across < 0 || along < 0 || across >= wide || along >= deep ? -1 : numbers[across * deep + along];
        }
    }
}
