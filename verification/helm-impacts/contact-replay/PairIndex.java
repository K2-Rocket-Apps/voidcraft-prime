package dev.voidcraft.verification.contact;

import java.lang.management.ManagementFactory;
import java.util.List;

final class PairIndex {
    private static long key(int i) {
        // Repeated low bits exercise collisions between independent ship cells.
        return ((long) (i * 8191) << 32) | (i % 31 + 1);
    }

    private static void batch(ContactSolver m, int count) {
        m.contacts.clear();
        for (int i = 0; i < count; i++) {
            long key = key(i);
            if (!Double.isNaN(m.contacts.time(key)) || m.contacts.plane(key) >= 0)
                throw new AssertionError("stale entry");
            m.contacts.enter(key, (double) i / count);
            if (i % 3 == 0) m.contacts.slide(key, i % 60);
        }
        for (int i = count - 1; i >= 0; i--) {
            long key = key(i);
            if (m.contacts.time(key) != (double) i / count) throw new AssertionError("lost time");
            int plane = m.contacts.plane(key);
            if (i % 3 == 0 ? plane != i % 60 : plane >= 0)
                throw new AssertionError("wrong plane");
        }
    }

    public static void main(String[] args) {
        var m = new ContactSolver(List.of(new ReplayMaterials.Cell(1, 0, 0, 0, "Block{minecraft:stone}")));
        batch(m, 20000);
        batch(m, 307);
        var runtime = ManagementFactory.getThreadMXBean();
        if (!(runtime instanceof com.sun.management.ThreadMXBean bean) || !bean.isThreadAllocatedMemoryEnabled())
            return;
        long thread = Thread.currentThread().getId();
        long before = bean.getThreadAllocatedBytes(thread);
        batch(m, 20000);
        long bytes = bean.getThreadAllocatedBytes(thread) - before;
        System.out.println("20000 contact times and 6667 sliding planes, " + bytes + " bytes after warmup");
        if (bytes < 0 || bytes > 4096) throw new AssertionError("allocating per contact pair");
    }
}
