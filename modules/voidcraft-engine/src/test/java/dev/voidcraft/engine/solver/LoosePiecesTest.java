package dev.voidcraft.engine.solver;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.engine.body.BodyId;
import dev.voidcraft.engine.body.BodyMotion;
import dev.voidcraft.engine.body.BodyStart;
import dev.voidcraft.engine.body.EngineBody;
import dev.voidcraft.engine.lab.LabHull;
import dev.voidcraft.engine.lab.LabTables;
import dev.voidcraft.engine.material.MaterialTable;
import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.Rotation;
import dev.voidcraft.model.space.WorldPoint;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Deque;
import java.util.HashSet;
import java.util.List;
import java.util.Random;
import java.util.Set;
import java.util.TreeSet;
import org.junit.jupiter.api.Test;

/** The search for loose pieces looks only near the blocks that went, and finds what a look at the whole hull finds. */
class LoosePiecesTest {

    private static final MaterialTable TABLE = LabTables.named(LabTables.TODAY);
    private static final BlockTypeId PLATE = LabTables.block("voidcraft:hull_plating");
    private static final BlockTypeId TORCH = LabTables.block("minecraft:torch");

    private static EngineBody body(LabHull hull) {
        return new EngineBody(BodyStart.hull(new BodyId(1), hull.with(TABLE), BodyMotion.still(WorldPoint.ORIGIN,
                Rotation.IDENTITY)), TABLE);
    }

    private static Set<BlockCell> cells(EngineBody body) {
        Set<BlockCell> cells = new TreeSet<>(GroupStep.BY_CELL);
        body.forEachCell((x, y, z, material) -> cells.add(new BlockCell(x, y, z)));
        return cells;
    }

    /** Every part of a set of cells that hangs together, found by filling it from one end to the other. */
    private static List<Set<BlockCell>> parts(Set<BlockCell> cells) {
        List<Set<BlockCell>> parts = new ArrayList<>();
        Set<BlockCell> left = new TreeSet<>(GroupStep.BY_CELL);
        left.addAll(cells);
        while (!left.isEmpty()) {
            Set<BlockCell> part = new TreeSet<>(GroupStep.BY_CELL);
            Deque<BlockCell> next = new ArrayDeque<>();
            BlockCell first = left.iterator().next();
            left.remove(first);
            next.add(first);
            while (!next.isEmpty()) {
                BlockCell cell = next.poll();
                part.add(cell);
                for (int[] way : new int[][] {{1, 0, 0}, {-1, 0, 0}, {0, 1, 0}, {0, -1, 0}, {0, 0, 1}, {0, 0, -1}}) {
                    BlockCell beside = new BlockCell(cell.x() + way[0], cell.y() + way[1], cell.z() + way[2]);
                    if (left.remove(beside)) {
                        next.add(beside);
                    }
                }
            }
            parts.add(part);
        }
        return parts;
    }

    /** The answer as it follows from the rule: of each part there was, the biggest piece stays. */
    private static List<List<BlockCell>> byTheRule(Set<BlockCell> before, Set<BlockCell> lost) {
        List<List<BlockCell>> loose = new ArrayList<>();
        for (Set<BlockCell> part : parts(before)) {
            Set<BlockCell> rest = new TreeSet<>(GroupStep.BY_CELL);
            rest.addAll(part);
            rest.removeAll(lost);
            List<List<BlockCell>> pieces = new ArrayList<>();
            parts(rest).forEach(piece -> pieces.add(List.copyOf(piece)));
            pieces.sort(Comparator.<List<BlockCell>>comparingInt(piece -> -piece.size())
                    .thenComparing(piece -> piece.get(0), GroupStep.BY_CELL));
            loose.addAll(pieces.subList(Math.min(1, pieces.size()), pieces.size()));
        }
        loose.sort(Comparator.comparing(piece -> piece.get(0), GroupStep.BY_CELL));
        return loose;
    }

    @Test
    void itFindsWhatALookAtTheWholeHullFinds() {
        Random random = new Random(1049);
        int found = 0;
        for (int round = 0; round < 400; round++) {
            int x = 1 + random.nextInt(9);
            int y = 1 + random.nextInt(9);
            int z = 1 + random.nextInt(24);
            double full = 0.35 + 0.6 * random.nextDouble();
            LabHull.Builder hull = LabHull.builder("round " + round);
            hull.put(0, 0, 0, PLATE);
            for (int at = 0; at < x * y * z; at++) {
                if (random.nextDouble() < full) {
                    // Any block holds two others together, also one that nothing can bump into.
                    hull.put(at % x - 3, at / x % y - 20, at / x / y - 9, random.nextInt(8) == 0 ? TORCH : PLATE);
                }
            }
            EngineBody body = body(hull.build());
            for (int step = 0; step < 6 && body.cellCount() > 1; step++) {
                Set<BlockCell> before = cells(body);
                List<BlockCell> list = new ArrayList<>(before);
                Set<BlockCell> lost = new HashSet<>();
                int most = 1 + random.nextInt(Math.max(1, list.size() / 5));
                BlockCell middle = list.get(random.nextInt(list.size()));
                for (int at = 0; at < most && lost.size() < list.size() - 1; at++) {
                    // Half of them close together, so that a cut goes right through.
                    BlockCell cell = random.nextBoolean() ? list.get(random.nextInt(list.size()))
                            : new BlockCell(middle.x() + random.nextInt(3), middle.y() + random.nextInt(3),
                                    middle.z() + random.nextInt(2));
                    if (lost.add(cell) && !body.remove(cell)) {
                        lost.remove(cell);
                    }
                }
                List<List<BlockCell>> loose = new LoosePieces(body).find(lost);
                assertEquals(byTheRule(before, lost), loose, "round " + round + ", step " + step);
                found += loose.size();
            }
        }
        assertTrue(found > 1000, "only " + found + " pieces came loose, so this tries nothing");
    }

    @Test
    void aHoleInABigHullIsLookedAtOnlyNearIt() {
        EngineBody body = body(LabHull.box("a big hull", PLATE, 40, 30, 60));
        Set<BlockCell> lost = new HashSet<>();
        for (int at = 0; at < 125; at++) {
            BlockCell cell = new BlockCell(20 + at % 5, 25 + at / 5 % 5, 30 + at / 25);
            body.remove(cell);
            lost.add(cell);
        }
        LoosePieces pieces = new LoosePieces(body);
        assertEquals(List.of(), pieces.find(lost));
        assertTrue(pieces.looked < 1500, pieces.looked + " of " + body.cellCount() + " blocks were looked at");
    }

    @Test
    void aSmallPieceCostsNoMoreThanItsSizeOnEachSide() {
        LabHull.Builder ship = LabHull.builder("a hull with a pylon");
        for (int at = 0; at < 30 * 30 * 30; at++) {
            ship.put(at % 30, at / 30 % 30, at / 900, PLATE);
        }
        for (int x = 30; x < 50; x++) {
            ship.put(x, 15, 15, PLATE);
        }
        EngineBody body = body(ship.build());
        BlockCell cut = new BlockCell(34, 15, 15);
        body.remove(cut);
        LoosePieces pieces = new LoosePieces(body);
        List<List<BlockCell>> loose = pieces.find(List.of(cut));
        assertEquals(1, loose.size());
        assertEquals(15, loose.get(0).size());
        assertTrue(pieces.looked <= 2 * 15 + 2, pieces.looked + " blocks were looked at");
    }

    /** What a cut through a whole plane leaves is what a look at the two sides by themselves finds. */
    @Test
    void aCutLeavesThePartsOfBothSides() {
        for (long seed = 1; seed <= 60; seed++) {
            Random random = new Random(seed);
            LabHull.Builder hull = LabHull.builder("lump");
            for (int cell = 0; cell < 500; cell++) {
                hull.put(random.nextInt(9) - 2, random.nextInt(10) + 3, random.nextInt(12) - 20, PLATE);
            }
            EngineBody body = body(hull.build());
            // Only what hangs together counts: the search does not look at blocks that were loose before.
            List<Set<BlockCell>> before = parts(cells(body));
            Set<BlockCell> most = before.stream().max(Comparator.comparingInt(Set::size)).orElseThrow();
            before.stream().filter(part -> part != most).forEach(part -> part.forEach(body::remove));
            int axis = random.nextInt(3);
            int plane = body.low(axis) + 1 + random.nextInt(body.end(axis) - body.low(axis) - 1);
            Set<BlockCell> low = new HashSet<>();
            Set<BlockCell> high = new HashSet<>();
            cells(body).forEach(cell -> ((axis == 0 ? cell.x() : axis == 1 ? cell.y() : cell.z()) < plane ? low : high)
                    .add(cell));
            List<Set<BlockCell>> wanted = parts(low);
            wanted.addAll(parts(high));
            int biggest = wanted.stream().mapToInt(Set::size).max().orElseThrow();
            List<List<BlockCell>> found = new LoosePieces(body).across(axis, plane);
            assertEquals(wanted.size() - 1, found.size(), "seed " + seed);
            int all = 0;
            for (List<BlockCell> part : found) {
                assertTrue(wanted.stream().map(HashSet::new).toList().contains(new HashSet<>(part)), "seed " + seed);
                all += part.size();
            }
            assertEquals(body.cellCount() - biggest, all, "seed " + seed);
        }
    }
}
