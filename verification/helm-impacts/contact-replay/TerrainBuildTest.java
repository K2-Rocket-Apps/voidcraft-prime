package dev.voidcraft.adapter.vs.contact;

import java.util.ArrayList;
import java.util.ArrayDeque;

final class TerrainBuildTest {
    private static void launchCost(ContactMaterial.Cell cell) {
        var cells = new TerrainBuild.Stock();
        for (int i = 0; i < 2654687; i++) cells.add(cell);
        var work = new ArrayDeque<Runnable>();
        if (!(java.lang.management.ManagementFactory.getThreadMXBean() instanceof com.sun.management.ThreadMXBean meter)
                || !meter.isThreadAllocatedMemoryEnabled()) return;
        long id = Thread.currentThread().getId();
        long start = meter.getThreadAllocatedBytes(id);
        var job = new TerrainBuild(work::add, cells, true, 57);
        long allocated = meter.getThreadAllocatedBytes(id) - start;
        job.close();
        try {
            cells.add(cell);
            throw new AssertionError("worker snapshot still mutable");
        } catch (IllegalStateException expected) {
            if (cells.size() != 2654687 || cells.get(2654686) != cell)
                throw new AssertionError("last partial page");
        }
        if (work.size() != 1 || allocated > 32768)
            throw new AssertionError("survey copied on server " + allocated);
        System.out.println("server handoff " + allocated + " bytes");
    }

    public static void main(String[] args) throws Exception {
        var cells = new ArrayList<ContactMaterial.Cell>();
        cells.add(ReplayMaterials.recorded(1, 3,5,8, "Block{minecraft:dirt}"));
        var work = new ArrayDeque<Runnable>();
        var job = new TerrainBuild(work::add, cells, true, 54);
        if (job.poll(54) != null || work.size() != 1) throw new AssertionError("blocked on unfinished survey");
        cells.clear();
        var worker = new Thread(work.remove());
        worker.start();
        worker.join();
        var solver = job.poll(54);
        if (solver == null || solver.r.length != 1 || solver.r[0].q.c.x()!=3 || solver.r[0].q.center!=null)
            throw new AssertionError("aliased or expanded snapshot");
        if (job.poll(54) != null) throw new AssertionError("published twice");
        cells.add(solver.r[0].q.c);
        launchCost(solver.r[0].q.c);
        var stock = new TerrainBuild.Stock();
        for (int i = 0; i < 4100; i++)
            stock.add(ReplayMaterials.recorded(1, 3, 5, i, "Block{minecraft:dirt}"));
        var indexed = new TerrainBuild(work::add, stock, true, 58);
        worker = new Thread(work.remove());
        worker.start();
        worker.join();
        var loaded = indexed.poll(58);
        if (loaded == null || loaded.r.length != 4100 || loaded.at(0, 0, 4096).q.c != stock.get(4096))
            throw new AssertionError("page boundary");
        var stale = new TerrainBuild(work::add, cells, true, 55);
        var cancel = new TerrainBuild(work::add, cells, true, 56);
        cancel.close();
        worker = new Thread(() -> work.forEach(Runnable::run));
        worker.start();
        worker.join();
        if (stale.poll(56) != null || stale.poll(55) != null || cancel.poll(56) != null)
            throw new AssertionError("stale or cancelled build");
    }
}
