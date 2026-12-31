package dev.voidcraft.engine.lab;

import dev.voidcraft.engine.contact.Strut;
import dev.voidcraft.engine.material.MaterialRow;
import dev.voidcraft.engine.material.MaterialTable;
import dev.voidcraft.engine.material.Place;
import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockFacing;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/** Head-on docking of two copies of a ship. Choose the supports before either ship starts moving. */
public final class LabDock {

    private static final BlockTypeId GEAR = LabTables.block("voidcraft:landing_gear");

    private LabDock() {
    }

    private record End(BlockCell cell, double push) {
    }

    /** One bow viewed from ahead. The other bow faces it, so left and right are reversed. */
    private static final class Bow {
        private final Map<Long, End> tips = new TreeMap<>();
        private int front = Integer.MIN_VALUE;
        private double mass;
        private double x;
        private double y;

        Bow(LabHull ship, MaterialTable table) {
            for (int n = 0; n < ship.count(); n++) {
                BlockCell cell = ship.cell(n);
                MaterialRow row = table.row(table.number(ship.block(n), Place.HULL));
                mass += row.kilograms();
                x += row.kilograms() * (cell.x() + 0.5);
                y += row.kilograms() * (cell.y() + 0.5);
                front = Math.max(front, cell.z());
                long key = key(cell.x(), cell.y());
                End old = tips.get(key);
                if (old == null || old.cell.z() < cell.z()) {
                    tips.put(key, new End(cell, row.touches() ? LabKeel.push(row) : 0));
                }
            }
            x /= mass;
            y /= mass;
        }

        private static long key(int x, int y) {
            return ((long) y << 32) | (x & 0xffffffffL);
        }

        End opposite(BlockCell cell) {
            return tips.get(key((int) Math.round(2 * x) - 1 - cell.x(), cell.y()));
        }

        boolean bare(double speed) {
            List<int[]> cells = new ArrayList<>();
            List<Double> pushes = new ArrayList<>();
            for (End end : tips.values()) {
                End other = opposite(end.cell);
                if (end.cell.z() == front && other != null && other.cell.z() == front) {
                    double holds = Math.min(end.push, other.push);
                    if (holds > 0) {
                        // Each quarter face can carry its share. This still has a moment arm
                        // on a one-block-thick bow. Coordinates here are half-block units.
                        for (int dx = 0; dx < 2; dx++) {
                            for (int dy = 0; dy < 2; dy++) {
                                cells.add(new int[] {2 * end.cell.x() + dx, 2 * end.cell.y() + dy});
                                pushes.add(holds / 4);
                            }
                        }
                    }
                }
            }
            // A quarter block of dent, well short of losing a block. In the centre-of-mass
            // frame both copies move at half speed, so together they must pay m*v*v/4.
            return LabKeel.around(cells, 2 * x, 2 * y)
                    && 0.25 * LabKeel.level(cells, pushes, 2 * x, 2 * y) >= LabKeel.SPARE * mass * speed * speed / 4;
        }

        /** A pair of supports placed opposite each other, or one on the centreline. */
        private record Pair(End left, End right, double push, double cost) {
        }

        /**
         * A strut gives at a fixed force. Even when the bow could support a level load, fitting every pad at
         * full force can lever the ship off its lower row. Reduce the stronger moment about the fitted centre.
         * Left and right already meet in mirrored pairs.
         */
        private static List<Strut> balance(List<Strut> pads, double centre) {
            double above = 0;
            double below = 0;
            for (Strut pad : pads) {
                double moment = pad.push() * (pad.cell().y() + 0.5 - centre);
                above += Math.max(0, moment);
                below -= Math.min(0, moment);
            }
            List<Strut> level = new ArrayList<>();
            for (Strut pad : pads) {
                double arm = pad.cell().y() + 0.5 - centre;
                double share = 1;
                if (arm > 0 && above > below) {
                    share = below / above;
                } else if (arm < 0 && below > above) {
                    share = above / below;
                }
                level.add(new Strut(pad.cell(), pad.toward(), pad.give(), pad.push() * share, pad.returnSpeed()));
            }
            return level;
        }

        /**
         * If fitting the gear centred the ship on one row, try that row alone. Recompute the centre and
         * check the quarter faces again without the mass of the unused uprights.
         */
        private List<Strut> oneRow(List<Strut> pads, double centre, double gearMass, double speed) {
            List<Strut> row = pads.stream().filter(pad -> pad.cell().y() + 0.5 == centre).toList();
            if (row.isEmpty()) {
                return List.of();
            }
            List<int[]> cells = new ArrayList<>();
            List<Double> forces = new ArrayList<>();
            double total = mass;
            double mx = mass * x;
            double my = mass * y;
            for (Strut pad : row) {
                BlockCell cell = pad.cell();
                double added = (cell.z() - tips.get(key(cell.x(), cell.y())).cell.z()) * gearMass;
                total += added;
                mx += added * (cell.x() + 0.5);
                my += added * (cell.y() + 0.5);
                for (int dx = 0; dx < 2; dx++) {
                    for (int dy = 0; dy < 2; dy++) {
                        cells.add(new int[] {2 * cell.x() + dx, 2 * cell.y() + dy});
                        forces.add(pad.push() / 4);
                    }
                }
            }
            double needed = LabKeel.SPARE * total * speed * speed / 4;
            return LabKeel.around(cells, 2 * mx / total, 2 * my / total)
                    && LabFeet.GIVE * LabKeel.level(cells, forces, 2 * mx / total, 2 * my / total) >= needed
                    ? row : List.of();
        }

        List<Strut> supports(double speed, double gearMass) {
            // Pick supports from both sides of the centre of mass. Taking all of a
            // projecting upper deck before trying a lower leg can outweigh the cargo.
            List<Pair> above = new ArrayList<>();
            List<Pair> below = new ArrayList<>();
            for (End end : tips.values()) {
                End other = opposite(end.cell);
                if (other == null || end.cell.x() > other.cell.x() || end.push <= 0 || other.push <= 0) {
                    continue;
                }
                double push = Math.min(LabFeet.PUSH, Math.min(end.push, other.push));
                int reach = front + 1 - Math.min(end.cell.z(), other.cell.z());
                double distance = Math.hypot(end.cell.x() + 0.5 - x, end.cell.y() + 0.5 - y);
                Pair pair = new Pair(end, other, push, (reach + distance) / push);
                (end.cell.y() + 0.5 >= y ? above : below).add(pair);
            }
            above.sort(Comparator.comparingDouble(Pair::cost));
            below.sort(Comparator.comparingDouble(Pair::cost));
            int up = 0;
            int down = 0;
            int nextCheck = 1;
            List<Strut> pads = new ArrayList<>();
            List<int[]> cells = new ArrayList<>();
            double total = mass;
            double mx = mass * x;
            double my = mass * y;
            double torque = 0;
            double thrust = 0;
            while (up < above.size() || down < below.size()) {
                boolean lower = up == above.size() || down < below.size() && torque > 0;
                Pair pair = lower ? below.get(down++) : above.get(up++);
                for (int side = 0; side < (pair.left == pair.right ? 1 : 2); side++) {
                    BlockCell c = side == 0 ? pair.left.cell : pair.right.cell;
                    double added = (front + 1 - c.z()) * gearMass;
                    total += added;
                    mx += added * (c.x() + 0.5);
                    my += added * (c.y() + 0.5);
                    torque += pair.push * (c.y() + 0.5 - y);
                    thrust += pair.push;
                    cells.add(new int[] {c.x(), c.y()});
                    pads.add(new Strut(new BlockCell(c.x(), c.y(), front + 1), BlockFacing.SOUTH, LabFeet.GIVE,
                            pair.push, 0.1));
                }
                // Bound the number of full moment solves on a capital ship. Always
                // check the last configuration even when the last batch was small.
                double needed = LabKeel.SPARE * total * speed * speed / 4;
                if (LabFeet.GIVE * thrust < needed || pads.size() < nextCheck
                        && (up < above.size() || down < below.size())) {
                    continue;
                }
                if (LabKeel.around(cells, mx / total, my / total)) {
                    List<Strut> level = balance(pads, my / total);
                    List<Double> forces = level.stream().map(Strut::push).toList();
                    if (forces.contains(0.0)) {
                        List<Strut> row = oneRow(pads, my / total, gearMass, speed);
                        if (!row.isEmpty()) {
                            return row;
                        }
                    } else if (LabFeet.GIVE * LabKeel.level(cells, forces, mx / total, my / total) >= needed) {
                        return level;
                    }
                }
                nextCheck = pads.size() + Math.max(1, pads.size() / 4);
            }
            throw new IllegalArgumentException("the bow has too little support for docking at " + speed + " m/s");
        }
    }

    /** Bare where the bow can take it, otherwise with lab pads that weigh as much as landing gear. */
    public static Scene together(LabHull ship, double speed, MaterialTable table) {
        Bow bow = new Bow(ship, table);
        if (bow.bare(speed)) {
            return Approach.noseToNose(ship, ship, speed, table);
        }
        List<Strut> pads = bow.supports(speed, table.row(table.number(GEAR, Place.HULL)).kilograms());
        LabHull.Builder with = ship.withGear("");
        for (Strut pad : pads) {
            BlockCell cell = pad.cell();
            End behind = bow.tips.get(Bow.key(cell.x(), cell.y()));
            for (int z = behind.cell.z() + 1; z <= cell.z(); z++) {
                with.put(cell.x(), cell.y(), z, GEAR);
            }
        }
        LabHull fitted = with.build();
        Scene scene = Approach.noseToNose(fitted, fitted, speed, table);
        List<LabBody> bodies = scene.bodies().stream().map(body -> new LabBody(body.name(), body.kind(), fitted,
                body.motion(), pads)).toList();
        return Scene.inSpace(scene.title() + " on " + pads.size() + " docking pads each", table, bodies,
                scene.meetings(), scene.steps());
    }
}
