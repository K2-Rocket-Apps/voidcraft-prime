package dev.voidcraft.adapter.vs.contact;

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

    private static void activate(ContactSolver solver) {
        solver.active.clear();
        for (int i = 0; i < solver.r.length; i += 2) {
            solver.active.add(solver.r[i]);
            solver.active.add(solver.r[i]);
        }
        int index = 0;
        for (var c : solver.active) {
            if (solver.r[index] != c) throw new AssertionError("changed failure order");
            index += 2;
        }
        if (index != (solver.r.length + 1) / 2 * 2) throw new AssertionError("lost active cell");
        solver.active.clear();
        for (var c : solver.r)
            if (solver.active.contains(c)) throw new AssertionError("stale candidate");
    }

    // A deeper survey of the mountain must still skip air, independent of
    // the size limit for a dense Java reference array.
    private static void deepRidge() {
        var cells = new ArrayList<ContactMaterial.Cell>();
        for (int x = 0; x < 192; x++)
            for (int y = 0; y < 120; y++)
                for (int z : new int[] {0, 1, 2, 3, 4, 5, 6, 495})
                    cells.add(ReplayMaterials.recorded(1, x - 2304, y + 48, z - 2736, "Block{minecraft:stone}"));
        var m = ContactSolver.terrain(cells, true);
        for (int x : new int[] {0, 191}) {
            if (m.nextTarget(x, 119, 7, 495) != 495) throw new AssertionError("scanning empty ridge");
            m.retire(m.at(x, 119, 495).q.c);
            if (m.nextTarget(x, 119, 7, 495) != 496 || m.nextOriginal(x, 119, 7, 495) != 495)
                throw new AssertionError("stale or missing native ridge shape");
        }
    }

    public static void main(String[] args) {
        deepRidge();
        var cells = new ArrayList<ContactMaterial.Cell>();
        for (int x = 0; x < 88; x += 5)
            for (int y = 0; y < 92; y += 9)
                for (int z = 0; z < 240; z += 3)
                    cells.add(ReplayMaterials.recorded(1, x - 2216, y + 86, z - 2736, "Block{minecraft:stone}"));
        cells.add(ReplayMaterials.recorded(1, -2129, 177, -2497, "Block{minecraft:stone}"));
        var m = ContactSolver.terrain(cells, true);
        // Regional surveys can contain millions of untouched targets.
        // Do not build a second, mutable shape just to query coverage.
        for (var target : m.r)
            if (target.x != null || target.y != null || target.size != null || target.offset != null)
                throw new AssertionError("trial geometry allocated before first sweep");
        for (var target : m.r) {
            var c = target.q.c;
            if (m.at(c.x() + 2216, c.y() - 86, c.z() + 2736) != target)
                throw new AssertionError("missing terrain cell");
        }
        if (m.at(87, 91, 238) != null || m.at(82, 91, 224) != null) throw new AssertionError("ghost terrain");
        // A torn target still blocks native re-entry until world edits
        // and the host shape rebuild are confirmed.
        for (var target : m.r)
            if (target.q.center != null || target.q.shift != null || target.q.size != null)
                throw new AssertionError("untouched geometry expanded during survey");
        var v = new org.joml.Vector3d();
        var a = new Manifold.Body(v, v, new org.joml.Quaterniond(), v, v, 1, new org.joml.Matrix3d());
        var hitCell = m.at(0, 0, 0);
        ContactSolver.placeCube(hitCell, a);
        if (hitCell.q.center.z != -2735.5 || hitCell.q.size.x != 1 || hitCell.q.shift.y != 0)
            throw new AssertionError("native placement");
        var other = m.at(0, 0, 3);
        if (other.q.size != null) throw new AssertionError("expanded neighbor");
        other.q.place(a);
        if (other.q.size == hitCell.q.size || other.q.shift == hitCell.q.shift)
            throw new AssertionError("aliased surviving shapes");
        for (int k : new int[] {0, 63, 126, 192, 237}) {
            var hit = m.at(0, 0, k);
            m.retire(hit.q.c);
            if (m.nextTarget(0, 0, k, k) == k || m.nextOriginal(0, 0, k, k) != k)
                throw new AssertionError("retired cell lost at " + k);
        }
        if (m.nextOriginal(0, 0, 64, 66) != 66 || m.nextOriginal(0, 0, 239, 238) != 239)
            throw new AssertionError("native gap traversal");
        for (var c : m.r) m.active.add(c);
        activate(m);
        int expected = query(m);
        if (expected == 0 || expected == QUERIES) throw new AssertionError("missing hits or misses");
        var runtime = ManagementFactory.getThreadMXBean();
        if (!(runtime instanceof com.sun.management.ThreadMXBean bean) || !bean.isThreadAllocatedMemoryEnabled()) {
            System.out.println("Allocation measurement unavailable on this JVM");
            return;
        }
        long id = Thread.currentThread().getId();
        long prior = bean.getThreadAllocatedBytes(id);
        activate(m);
        long activation = bean.getThreadAllocatedBytes(id) - prior;
        System.out.println("active set allocation " + activation);
        if (activation < 0 || activation > 4096) throw new AssertionError("allocating per active cell");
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
