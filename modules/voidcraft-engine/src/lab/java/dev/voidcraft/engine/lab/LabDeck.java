package dev.voidcraft.engine.lab;

import dev.voidcraft.engine.contact.Strut;
import dev.voidcraft.engine.material.MaterialRow;
import dev.voidcraft.engine.material.MaterialTable;
import dev.voidcraft.engine.material.Place;
import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockFacing;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;

/** Feet between two hulls when the only bare seat puts too much weight on one end of the lower ship. */
final class LabDeck {

    private static final BlockTypeId GEAR = LabTables.block("voidcraft:landing_gear");
    private static final BlockTypeId LEG = LabTables.block("voidcraft:strategic_armor");

    private LabDeck() {
    }

    private record End(BlockCell cell, double push) {
    }

    private static long key(BlockCell cell) {
        return (long) cell.x() << 32 | cell.z() & 0xffffffffL;
    }

    /** Line the ships up at their pivots and bridge only columns with solid backing at both ends. */
    static Optional<LabFeet> fit(LabHull lower, LabHull upper, MaterialTable table, double speed) {
        Map<Long, End> back = new TreeMap<>();
        for (int index = 0; index < lower.count(); index++) {
            BlockCell c = lower.cell(index);
            MaterialRow row = table.row(table.number(lower.block(index), Place.HULL));
            back.put(key(c), new End(c, row.touches() ? LabKeel.push(row) : 0));
        }
        Map<Long, End> bottom = new TreeMap<>();
        double mass = 0;
        double x = 0;
        double z = 0;
        for (int index = 0; index < upper.count(); index++) {
            BlockCell c = upper.cell(index);
            MaterialRow row = table.row(table.number(upper.block(index), Place.HULL));
            bottom.putIfAbsent(key(c), new End(c, row.touches() ? LabKeel.push(row) : 0));
            mass += row.kilograms();
            x += row.kilograms() * (c.x() + 0.5);
            z += row.kilograms() * (c.z() + 0.5);
        }
        int height = Integer.MIN_VALUE;
        double push = 0;
        for (End end : bottom.values()) {
            End below = back.get(key(end.cell));
            if (below != null) {
                height = Math.max(height, below.cell.y() + 2 - end.cell.y());
                push = Math.max(push, Math.min(end.push, below.push));
            }
        }
        if (push == 0) {
            return Optional.empty();
        }
        push = Math.min(push, LabFeet.PUSH);
        List<int[]> free = new ArrayList<>();
        for (End end : bottom.values()) {
            End below = back.get(key(end.cell));
            if (below != null && end.push >= push && below.push >= push) {
                free.add(new int[] {end.cell.x(), end.cell.y(), end.cell.z(), below.cell.y() + 1 - height});
            }
        }
        double leg = table.row(table.number(LEG, Place.HULL)).kilograms();
        double foot = table.row(table.number(GEAR, Place.HULL)).kilograms();
        double loaded = mass;
        while (true) {
            int count = Math.max(4, needed(loaded, speed, push));
            if (count > free.size()) {
                return Optional.empty();
            }
            List<int[]> chosen = LabFeet.spread(free, count, x / mass, z / mass);
            if (chosen.size() < count) {
                return Optional.empty();
            }
            loaded = mass;
            for (int[] column : chosen) {
                loaded += foot + (column[1] - column[3] - 1) * leg;
            }
            if (chosen.size() >= needed(loaded, speed, push)) {
                return Optional.of(build(upper, chosen, push));
            }
        }
    }

    private static int needed(double mass, double speed, double push) {
        double work = mass * (0.5 * speed * speed + LabKeel.GRAVITY * LabFeet.GIVE);
        return (int) Math.ceil(LabKeel.SPARE * Math.ceil(work / (push * LabFeet.GIVE)));
    }

    private static LabFeet build(LabHull ship, List<int[]> chosen, double push) {
        LabHull.Builder with = LabHull.builder(ship.name() + " on deck feet");
        for (int index = 0; index < ship.count(); index++) {
            BlockCell c = ship.cell(index);
            with.put(c.x(), c.y(), c.z(), ship.block(index));
        }
        List<Strut> feet = new ArrayList<>();
        for (int[] column : chosen) {
            int foot = column[3];
            for (int y = foot; y < column[1]; y++) {
                with.put(column[0], y, column[2], y == foot ? GEAR : LEG);
            }
            feet.add(new Strut(new BlockCell(column[0], foot, column[2]), BlockFacing.DOWN, LabFeet.GIVE,
                    push, 0.1));
        }
        return new LabFeet(with.build(), List.copyOf(feet));
    }
}
