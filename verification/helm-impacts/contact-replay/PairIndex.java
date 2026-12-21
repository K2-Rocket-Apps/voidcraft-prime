package dev.voidcraft.adapter.vs.contact;

import java.lang.management.ManagementFactory;
import java.util.List;
import org.joml.Matrix3d;
import org.joml.Quaterniond;
import org.joml.Vector3d;

final class PairIndex {
    private static long key(int i) {
        // Repeated low bits exercise collisions between independent ship cells.
        return ((long) (i * 8191) << 32) | (i % 31 + 1);
    }

    private static void batch(ContactSolver m, ContactSolver.Pair[] entries, int count) {
        m.contacts.clear();
        for (int i = 0; i < count; i++) {
            long key = key(i);
            if (m.contacts.entry(key) != null || m.contacts.plane(key) >= 0)
                throw new AssertionError("stale entry");
            m.contacts.enter(key, entries[i]);
            if (i % 3 == 0) m.contacts.slide(key, i % 60);
        }
        for (int i = count - 1; i >= 0; i--) {
            long key = key(i);
            if (m.contacts.entry(key) != entries[i]) throw new AssertionError("lost time");
            int plane = m.contacts.plane(key);
            if (i % 3 == 0 ? plane != i % 60 : plane >= 0)
                throw new AssertionError("wrong plane");
        }
    }

    private static void repeatedTrials() {
        var m = new ContactSolver(List.of(
                ReplayMaterials.recorded(0, 0, 0, 0, "Block{minecraft:stone}"),
                ReplayMaterials.recorded(1, 0, 0, 0, "Block{minecraft:stone}"))) {
            double time = .25;
            @Override double sweep(TrialCell x, TrialCell y) { return time; }
        };
        m.sample(m.l[0], m.r[0]);
        var first = m.pairs.get(0);
        m.time = .75;
        for (int i = 0; i < 16; i++) {
            m.pairs.clear();
            m.sample(m.l[0], m.r[0]);
            if (m.pairs.get(0) != first)
                throw new AssertionError("allocated another ordering entry on a repeated trial");
        }
        m.contacts.clear();
        m.pairs.clear();
        m.contacts.slide(1, 4);
        m.sample(m.l[0], m.r[0]);
        if (first.toi() != .25 || m.pairs.get(0).toi() != .75 || m.contacts.plane(1) != 4)
            throw new AssertionError("reused stale entry or lost sliding plane across callbacks");
    }

    private static Manifold.Body still(double z) {
        return new Manifold.Body(new Vector3d(0, 0, z), new Vector3d(.5), new Quaterniond(),
                new Vector3d(), new Vector3d(), 1000, new Matrix3d().scaling(500));
    }

    private static void sharedTravel() {
        var solver = new ContactSolver(List.of(
                ReplayMaterials.recorded(0, 0, 0, 0, "Block{minecraft:stone}"),
                ReplayMaterials.recorded(1, 0, 0, 0, "Block{minecraft:stone}")));
        var a = still(0);
        var b = still(1.4);
        solver.before.axes(a, b);
        solver.u.set(a, .016, new Vector3d(), new Vector3d(), -1);
        solver.v.set(b, .016, new Vector3d(), new Vector3d(), 1);
        solver.pairs(a, b);
        if (!solver.pairs.isEmpty()) throw new AssertionError("false initial contact");
        // The two predicted endpoints travel together. Neither end of
        // the relative sweep moves, even when world travel exceeds PAD.
        solver.u.p.add(0, 0, .83);
        solver.v.p.add(0, 0, .83);
        solver.pairs(a, b);
        if (solver.pa.z != 0) throw new AssertionError("rebuilt a translated candidate set");
        solver.u.p.z += .45;
        solver.pairs(a, b);
        if (solver.pairs.size() != 1 || solver.pa.z != solver.u.p.z)
            throw new AssertionError("lost new contact during relative approach");
    }

    public static void main(String[] args) {
        sharedTravel();
        repeatedTrials();
        var m = new ContactSolver(List.of(ReplayMaterials.recorded(1, 0, 0, 0, "Block{minecraft:stone}")));
        var entries = new ContactSolver.Pair[20000];
        for (int i = 0; i < entries.length; i++)
            entries[i] = new ContactSolver.Pair(null, m.r[0], (double) i / entries.length);
        batch(m, entries, 20000);
        batch(m, entries, 307);
        var runtime = ManagementFactory.getThreadMXBean();
        if (!(runtime instanceof com.sun.management.ThreadMXBean bean) || !bean.isThreadAllocatedMemoryEnabled())
            return;
        long thread = Thread.currentThread().getId();
        long before = bean.getThreadAllocatedBytes(thread);
        batch(m, entries, 20000);
        long bytes = bean.getThreadAllocatedBytes(thread) - before;
        System.out.println("20000 contact times and 6667 sliding planes, " + bytes + " bytes after warmup");
        if (bytes < 0 || bytes > 4096) throw new AssertionError("allocating per contact pair");
    }
}
