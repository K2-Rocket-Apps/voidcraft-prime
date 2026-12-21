package dev.voidcraft.adapter.vs.contact;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.IdentityHashMap;

final class ShipBuildTest {
    private static ShipContact.Sample sample(Manifold.Body b) {
        return new ShipContact.Sample(b.p, b.origin, b.q, b.v, b.spin, b.mass, b.I);
    }

    public static void main(String[] args) throws Exception {
        var poses = Files.readAllLines(Path.of("approach100.txt"));
        var a = Replay.body(poses.get(0));
        var b = Replay.body(poses.get(1));
        var cells = new ArrayList<>(Severity.survey());
        var weights = Erosion.measuredWeights();
        var kg = new IdentityHashMap<ContactMaterial.Cell, Double>();
        for (var cell : cells) kg.put(cell, weights.get(cell.state().substring(6, cell.state().indexOf('}'))));
        var survey = new ShipBuild.Survey(cells, kg);
        cells.clear();
        kg.clear();
        var queue = new ArrayDeque<Runnable>();
        // Orbit155 surveyed 4,872 cells before Classic caught up with
        // the newly spawned second hull (122,500 of 2,516,200 kg).
        var partial = new ShipContact.Sample(b.p, b.origin, b.q, b.v, b.spin, 122500, b.I);
        var early = new ShipBuild(queue::add, 59, survey, sample(a), partial, null, null);
        if (survey.matchesMass(a.mass, 122500) || !queue.isEmpty() || early.poll(59) != null
                || !(early.failure() instanceof IllegalArgumentException))
            throw new AssertionError("dispatched incomplete pair");
        var bad = new ShipBuild(queue::add, 60, survey, sample(a),
                new ShipContact.Sample(b.p, b.origin, b.q, b.v, b.spin, b.mass,
                        new org.joml.Matrix3d().scaling(1)), null, null);
        var queued = new Thread(queue.remove());
        queued.start();
        queued.join();
        if (bad.poll(60) != null || !(bad.failure() instanceof IllegalArgumentException) || bad.poll(60) != null)
            throw new AssertionError("worker refusal not terminal");
        var congested = new ShipBuild(r -> { throw new java.util.concurrent.RejectedExecutionException(); },
                60, survey, sample(a), sample(b), null, null);
        if (congested.poll(60) != null || !(congested.failure() instanceof java.util.concurrent.RejectedExecutionException))
            throw new AssertionError("rejected task entered host");
        var task = new ShipBuild(queue::add, 61, survey, sample(a), sample(b), null, null);
        if (task.poll(61) != null || queue.size() != 1) throw new AssertionError("inline construction");
        a.origin.zero();
        b.I.zero();
        var worker = new Thread(queue.remove());
        worker.start();
        worker.join();
        a = Replay.body(poses.get(0));
        b = Replay.body(poses.get(1));
        var pair = task.poll(61);
        if (pair == null || !(pair.entryGap(sample(a), sample(b), .05, 0) > 0) || task.poll(61) != null)
            throw new AssertionError("lost or duplicated prepared pair");
        var invalid = new ShipBuild(queue::add, 62, survey, sample(a), sample(b), null, null);
        if (invalid.poll(63) != null) throw new AssertionError("published wrong generation");
        queue.remove().run();
        if (invalid.poll(62) != null) throw new AssertionError("revived stale survey");
        try (var direct = new ShipBuild(Runnable::run, 64, survey, sample(a), sample(b), null, null)) {
            if (direct.poll(64) != null || !(direct.failure() instanceof IllegalStateException))
                throw new AssertionError("ran pair build in host callback");
        }
        System.out.println("two complete hulls published once without mutable host input");
    }
}
