package dev.voidcraft.adapter.vs.contact;

import dev.voidcraft.domain.collision.CollisionMaterialPort.Sample;
import dev.voidcraft.model.block.BlockCollisionBox;
import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockRegion;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.IdentityHashMap;

final class ShipBuildTest {
    private static ShipContact.Sample sample(Manifold.Body b) {
        return new ShipContact.Sample(b.p, b.origin, b.q, b.v, b.spin, b.mass, b.I);
    }

    private static ShipBuild.Survey capture(java.util.List<ContactMaterial.Cell> cells,
            IdentityHashMap<ContactMaterial.Cell, Double> kg) {
        var source = new java.util.HashMap<BlockCell, ContactMaterial.Cell>();
        for (var c : cells) source.put(new BlockCell(c.x(), c.y(), c.z()), c);
        var left = BlockRegion.between(new BlockCell(-28669965, 128, 12290026),
                new BlockCell(-28669939, 137, 12290073));
        // Deliberately different extents, including empty sections.
        var right = BlockRegion.between(new BlockCell(-28665870, 127, 12290024),
                new BlockCell(-28665841, 140, 12290075));
        var ticket = new ShipBuild.Capture(left, right, 17);
        int[] seen = {0}, remaining = {0};
        ShipBuild.Source reader = (side, x, y, z) -> {
            if (remaining[0] < 0) throw new AssertionError("unbudgeted read");
            seen[0]++;
            var c = source.get(new BlockCell(x, y, z));
            return c == null ? null : new ShipBuild.Voxel(c, kg.get(c));
        };
        if (ticket.advance(17, reader, () -> false) != null || seen[0] != 0)
            throw new AssertionError("empty allowance");
        ShipBuild.Survey result;
        do {
            remaining[0] = 37;
            result = ticket.advance(17, reader, () -> remaining[0]-- > 0);
        } while (result == null && seen[0] <= left.cellCount() + right.cellCount());
        if (result == null || seen[0] != left.cellCount() + right.cellCount()
                || !result.matchesMass(2516200, 2516200)) throw new AssertionError("incomplete pair");
        expectClosed(() -> ticket.advance(17, reader, () -> true));
        var stale = new ShipBuild.Capture(left, right, 21);
        remaining[0] = 11;
        stale.advance(21, reader, () -> remaining[0]-- > 0);
        expectClosed(() -> stale.advance(22, reader, () -> true));
        expectClosed(() -> stale.advance(21, reader, () -> true));
        var wrong = new ShipBuild.Capture(left, right, 17);
        expectClosed(() -> wrong.advance(17, (side, x, y, z) -> new ShipBuild.Voxel(cells.get(0), 123), () -> true));
        expectClosed(() -> wrong.advance(17, reader, () -> true));
        return result;
    }

    private static void expectClosed(Runnable action) {
        try {
            action.run();
            throw new AssertionError("accepted invalid survey");
        } catch (IllegalStateException expected) { }
    }

    // In the Endeavour 5 vs 3 flight the 1,450th edit saw the core go offline.
    private static void powerCut() {
        var r = new ContactMaterial.Resistance(409000, .32444987775061124);
        var on = "Block{voidcraft:transporter_core}[charge=0,condition=active,facing=west,motion=idle]";
        var off = on.replace("active", "offline");
        java.util.function.Function<String, ShipBuild.Voxel> read = state -> new ShipBuild.Voxel(
                new ContactMaterial.Cell(0, -28669946, 130, 12290053, state, r), 1000);
        var original = read.apply(on);
        var fresh = read.apply(off);
        var core = new Sample(new BlockTypeId("voidcraft", "transporter_core"), true, 2, 3);
        var measured = new ShipBuild.Voxel(ContactMaterial.Cell.sampled(0, 1, 2, 3, on, core), 1000);
        if (!measured.matchesSample(off, core, 1000) || measured.matchesSample(off, Sample.EMPTY, 1000)
                || measured.matchesSample(off, new Sample(new BlockTypeId("voidcraft", "transporter_core_light"), true, 2, 3), 1000)
                || measured.matchesSample(off, core, Double.NaN)
                || measured.matchesSample(off, new Sample(new BlockTypeId("minecraft", "bedrock"), true, -1, 0), 1000)
                || measured.matchesSample(off, new Sample(core.type(), true, 2, 3, java.util.List.of(
                        new BlockCollisionBox(0, 0, 0, 1, .5, 1), new BlockCollisionBox(0, .5, 0, 1, 1, 1))), 1000))
            throw new AssertionError("invalid or changed resurvey");

        if (!original.sameMaterial(fresh) || !fresh.sameMaterial(original))
            throw new AssertionError("power indicator lost the outstanding edit");
        for (var changed : new String[]{off.replace("west", "east"), off.replace("charge=0", "charge=1"),
                off.replace("idle", "charging"), off.replace("core", "core_light"), off.replace("offline", "damaged")})
            if (original.sameMaterial(read.apply(changed))) throw new AssertionError(changed);
        if (original.sameMaterial(null) || original.sameMaterial(new ShipBuild.Voxel(fresh.cell(), 999))
                || original.sameMaterial(new ShipBuild.Voxel(new ContactMaterial.Cell(1, -28669946, 130, 12290053, off, r), 1000))
                || original.sameMaterial(new ShipBuild.Voxel(new ContactMaterial.Cell(0, -28669946, 130, 12290054, off, r), 1000))
                || original.sameMaterial(new ShipBuild.Voxel(new ContactMaterial.Cell(0, -28669946, 130, 12290053,
                        off, new ContactMaterial.Resistance(409001, r.slip())), 1000))
                || original.sameMaterial(new ShipBuild.Voxel(new ContactMaterial.Cell(0, -28669946, 130, 12290053,
                        off, r, false, new BlockCollisionBox(0, 0, 0, 1, .5, 1)), 1000)))
            throw new AssertionError("different physical voxel");
    }

    public static void main(String[] args) throws Exception {
        powerCut();
        var poses = Files.readAllLines(Path.of("approach100.txt"));
        var a = Replay.body(poses.get(0));
        var b = Replay.body(poses.get(1));
        var cells = new ArrayList<>(Severity.survey());
        var weights = Erosion.measuredWeights();
        var kg = new IdentityHashMap<ContactMaterial.Cell, Double>();
        for (var cell : cells) kg.put(cell, weights.get(cell.state().substring(6, cell.state().indexOf('}'))));
        var copied = new ShipBuild.Survey(cells, kg);
        var survey = capture(cells, kg);
        cells.clear();
        kg.clear();
        var queue = new ArrayDeque<Runnable>();
        var original = new ShipBuild(queue::add, 58, copied, sample(a), sample(b), null, null);
        var copyWorker = new Thread(queue.remove());
        copyWorker.start();
        copyWorker.join();
        if (original.poll(58) == null) throw new AssertionError("copied survey aliased caller input");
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
