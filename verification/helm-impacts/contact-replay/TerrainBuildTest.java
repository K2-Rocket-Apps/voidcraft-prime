package dev.voidcraft.adapter.vs.contact;

import java.util.ArrayList;
import java.util.ArrayDeque;

final class TerrainBuildTest {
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
