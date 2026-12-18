package dev.voidcraft.verification.contact;

import java.lang.management.ManagementFactory;
import java.util.ArrayList;

/** Exercise the full rock6 survey extent, including empty, partial and nonadjacent tiles. */
final class TerrainIndex {
    private static final int QUERIES = 1 << 20;

    private static int query(ContactSolver solver) {
        int matches = 0;
        for (int i = 0; i < QUERIES; i++) {
            int x = (i * 29) % 88, y = (i * 13) % 92, z = (i * 23) % 240;
            var hit = solver.at(x, y, z);
            if (hit == null) continue;
            if (hit.q.c.x() != x - 2216 || hit.q.c.y() != y + 86 || hit.q.c.z() != z - 2736)
                throw new AssertionError("tile alias");
            matches++;
        }
        return matches;
    }

    public static void main(String[] args) {
        var cells = new ArrayList<ReplayMaterials.Cell>();
        for (int x = 0; x < 88; x += 5)
            for (int y = 0; y < 92; y += 9)
                for (int z = 0; z < 240; z += 3)
                    cells.add(new ReplayMaterials.Cell(1, x - 2216, y + 86, z - 2736, "Block{minecraft:stone}"));
        cells.add(new ReplayMaterials.Cell(1, -2129, 177, -2497, "Block{minecraft:stone}"));
        var m = new ContactSolver(cells);
        for (var target : m.r) {
            var c = target.q.c;
            if (m.at(c.x() + 2216, c.y() - 86, c.z() + 2736) != target)
                throw new AssertionError("missing terrain cell");
        }
        if (m.at(87, 91, 238) != null || m.at(82, 91, 224) != null) throw new AssertionError("ghost terrain");
        int expected = query(m);
        if (expected == 0 || expected == QUERIES) throw new AssertionError("missing hits or misses");
        var runtime = ManagementFactory.getThreadMXBean();
        if (!(runtime instanceof com.sun.management.ThreadMXBean bean) || !bean.isThreadAllocatedMemoryEnabled()) {
            System.out.println("Allocation measurement unavailable on this JVM");
            return;
        }
        long id = Thread.currentThread().getId();
        long start = System.nanoTime();
        long before = bean.getThreadAllocatedBytes(id);
        int actual = query(m);
        long bytes = bean.getThreadAllocatedBytes(id) - before;
        double millis = (System.nanoTime() - start) / 1e6;
        System.out.println(QUERIES + " lookups, " + actual + " hits, " + bytes + " bytes, " + millis + " ms");
        if (actual != expected || bytes < 0 || bytes > 4096)
            throw new AssertionError("allocating per terrain lookup");
    }
}
