package dev.voidcraft.adapter.vs.contact;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.IdentityHashMap;
import org.joml.Vector3d;

/** The same complete surveys and velocity samples consumed by the adapter. */
final class PairBridge implements ShipContact.Reaction {
    ShipContact pair;
    int sent, reviews;
    boolean accept, stopOnSubmit;
    ShipContact.Proposal pending;

    @Override public boolean review(ShipContact.Proposal proposal) {
        reviews++;
        pending = proposal;
        if (!(proposal.impulse().length() > 0) || pair.issued() != 0)
            throw new AssertionError("response on empty or already paid interval");
        return true;
    }

    @Override public boolean submit() {
        if (pair.issued() != 0 || pending == null) throw new AssertionError("incorrect submission order");
        if (accept && stopOnSubmit) {
            var check = java.util.concurrent.CompletableFuture.supplyAsync(() -> {
                // Orbit 173 stopped during the final physics step. A zero
                // backlog does not imply that its producer is finished.
                if (pair.retire(1)) throw new AssertionError("in-flight step reported final");
                try {
                    pair.snapshot();
                    throw new AssertionError("snapshotted an unsettled step");
                } catch (IllegalStateException expected) { }
                Thread.currentThread().interrupt();
                try {
                    if (pair.retire(1000) || !Thread.currentThread().isInterrupted())
                        throw new AssertionError("ignored interrupt");
                } finally {
                    Thread.interrupted();
                }
                return pair.stopAndDrain(new EditWindow(1), () -> 0,
                        () -> { throw new AssertionError("premature drain"); });
            });
            if (check.orTimeout(2, java.util.concurrent.TimeUnit.SECONDS).join())
                throw new AssertionError("shutdown raced past host submission");
        }
        sent++;
        return accept;
    }

    private static ShipContact.Sample sample(Manifold.Body b) {
        return new ShipContact.Sample(b.p, b.origin, b.q, b.v, b.spin, b.mass, b.I);
    }

    private static void indicators() {
        // A shutdown at receipt 291 in vs5d changed the reactor light from warm to cold.
        for (String suffix : new String[]{"_strategic", "", "_light", "_capital", "_supercapital"}) {
            var state = "Block{voidcraft:reactor_core" + suffix + "}[heat=1]";
            var core = new ContactMaterial.Cell(0, -28669953, 130, 12290039, state,
                    new ContactMaterial.Resistance(1021000, .309794319294809));
            for (int heat = 0; heat <= 3; heat++)
                if (!core.sameStructure(state.replace("=1", "=" + heat)))
                    throw new AssertionError("rejected reactor indicator " + state);
            for (String bad : new String[]{"4]", "10]", "0,active=false]", "-1]"})
                if (core.sameStructure(state.replace("1]", bad))) throw new AssertionError("invalid heat");
            if (core.sameStructure(state.replace("core", "core_fake").replace("1", "0"))
                    || core.sameStructure(state.replace("heat=1", "load=0")))
                throw new AssertionError("accepted different equipment");
        }
        // Keel120 lost power to 23 surviving conduits. The alert indicator
        // changed on the west-facing engineering console in the same tick range.
        for (String state : new String[]{"power_conduit}[load=1]", "power_conduit_strategic}[load=1]",
                "power_conduit_supercapital}[load=1]",
                "engineering_console}[alert_level=1,facing=west]", "computer_station}[alert_level=1,facing=west]"}) {
            var initial = "Block{voidcraft:" + state;
            var cell = new ContactMaterial.Cell(0, -28669963, 133, 12290060, initial,
                    new ContactMaterial.Resistance(1600000, .375));
            if (!cell.sameStructure(initial.replace("=1", "=0")) || !cell.sameStructure(initial.replace("=1", "=3")))
                throw new AssertionError("rejected powered indicator " + state);
            for (var bad : new String[]{initial.replace("=1", "=4"), initial.replace("=1", "=12"),
                    initial.replace("=1", "=2").replace("voidcraft:", "other:"),
                    initial.replace("=1", "=0").replace("west", "east").replace("load=", "heat="),
                    initial.replace("=1", "=0").replace("]", ",open=true]")})
                if (cell.sameStructure(bad)) throw new AssertionError("accepted different block " + bad);
        }
    }

    // Keel141 separated at 28070. Losing power between the two surveys
    // must not reset the surviving shape or discard the following fall.
    private static void powerLoss() {
        var resistance = new ContactMaterial.Resistance(1600000, .375);
        for (String machine : new String[]{"transporter_pad}[condition=active",
                "transporter_emitter}[condition=active,facing=down",
                "transporter_core_light}[charge=0,condition=active,facing=west",
                "pattern_buffer}[charge=0,condition=active,facing=west"}) {
            var on = "Block{voidcraft:" + machine + ",motion=idle]";
            var off = on.replace("active", "offline");
            var source = new ContactMaterial.Cell(0, -28669948, 129, 12290053, on, resistance);
            var target = new ContactMaterial.Cell(0, source.x(), source.y(), source.z(), off, resistance);
            var floor = ReplayMaterials.recorded(1, 3, 5, 8, "Block{minecraft:dirt}");
            var nodes = new ContactSolver(java.util.List.of(source, floor)).grid.left;
            nodes[0].left *= .75;
            nodes[0].size.y = .75;
            nodes[0].shift.y = .125;
            var result = ContactSolver.resume(nodes, java.util.List.of(target, floor), false, ContactMaterial.Cell::sameStructure);
            var node = result.grid.left[0];
            if (node.left != nodes[0].left || node.size.y != .75 || node.shift.y != .125
                    || node.c != target || !target.sameStructure(on))
                throw new AssertionError("lost surviving material or stale state");
            for (var bad : new String[]{off.replace("idle", "charging"), off.replace("offline", "damaged"),
                    off.replace("voidcraft:", "other:"), off.replace("}[", "_fake}["),
                    off.replace("]", ",lit=true]"), off.replace("west", "east").replace("down", "up"),
                    off.replace("charge=0", "charge=1")})
                if (!bad.equals(off) && source.sameStructure(bad))
                    throw new AssertionError("accepted changed transporter " + bad);
        }
    }

    private void run() throws Exception {
        powerLoss();
        indicators();
        var poses = Files.readAllLines(Path.of("approach100.txt"));
        var a = Replay.body(poses.get(0));
        var b = Replay.body(poses.get(1));
        var cells = Severity.survey();
        var weights = Erosion.measuredWeights();
        var kg = new IdentityHashMap<ContactMaterial.Cell, Double>();
        for (var cell : cells) kg.put(cell, weights.get(cell.state().substring(6, cell.state().indexOf('}'))));
        pair = new ShipContact(cells, kg, sample(a), sample(b));
        var zero = new Vector3d();
        var free = new ShipContact.Drive(zero, zero, zero, zero, new Vector3d(0, -10, 0));
        double dt = 1. / 60;
        ShipContact.Permission allowed = (cell, before, after) -> kg.containsKey(cell) && before > after;
        // A worker may finish the survey several ticks before claim.
        // The first paid step would refuse these hosts. Never switch off
        // native collision for the pair when that is known up front.
        var prepared = new ShipContact(cells, kg, sample(a), sample(b));
        if (!(prepared.entryGap(sample(a), sample(b), 3 * dt, 0) > 0))
            throw new AssertionError("lost intact approach");
        for (var side : new Manifold.Body[]{a, b}) {
            var lighter = new ShipContact.Sample(side.p, side.origin, side.q, side.v,
                    side.spin, side.mass - 1000, side.I);
            if (prepared.entryGap(side == a ? lighter : sample(a),
                    side == b ? lighter : sample(b), 3 * dt, 0) > 0)
                throw new AssertionError("armed stale mass");
            side.origin.x += .01;
            if (prepared.entryGap(sample(a), sample(b), 3 * dt, 0) > 0)
                throw new AssertionError("armed stale centroid");
            side.origin.x -= .01;
            double moment = side.I.m00();
            side.I.scaling(moment * 1.01);
            if (prepared.entryGap(sample(a), sample(b), 3 * dt, 0) > 0)
                throw new AssertionError("armed stale inertia");
            side.I.scaling(moment);
        }
        if (!(prepared.entryGap(sample(a), sample(b), 3 * dt, 0) > 0))
            throw new AssertionError("refusal consumed survey");
        prepared.seal();
        if (prepared.entryGap(sample(a), sample(b), 3 * dt, 0) > 0)
            throw new AssertionError("armed retired survey");
        // In keel116 both masses matched, but the upper centre had a
        // persistent 0.43 micrometre difference after the native rebuild.
        var left = Replay.body(poses.get(0));
        var right = Replay.body(poses.get(1));
        right.p.z -= 150;
        right.v.z = -12;
        var departing = new ShipContact(cells, kg, sample(left), sample(right));
        var mapping = new ShipContact.Reaction() {
            @Override public boolean review(ShipContact.Proposal p) { return p.impulse().lengthSquared() == 0; }
            @Override public boolean submit() { return true; }
        };
        left.origin.x += 4.32e-7;
        if (departing.releaseGap(sample(left), sample(right), dt, .02) > 0)
            throw new AssertionError("pending lever change");
        var coast = departing.step(1, sample(left), sample(right), free, free, dt, 32, allowed, mapping);
        var next = Replay.body(poses.get(1));
        next.p.set(right.p).fma(dt, right.v);
        next.v.set(right.v);
        if (coast == null || coast.work() != 0 || !(departing.releaseGap(sample(left), sample(next), dt, .02) > 0))
            throw new AssertionError("keel116 stable measured arm prevented release");
        // Orbit143 lost one transform while the partner and force
        // queues continued. Changing the velocity of the frozen body
        // must not count as an observed interval or authorize a handback.
        left.p.x += .001;
        if (departing.releaseGap(sample(left), sample(right), dt, .02) > 0)
            throw new AssertionError("returned a frozen partner before proposal");
        right.v.z -= .1;
        right.q.set(-right.q.x, -right.q.y, -right.q.z, -right.q.w);
        if (departing.step(2, sample(left), sample(right), free, free, dt, 32, allowed, mapping) != null)
            throw new AssertionError("credited a repeated host pose");
        if (departing.releaseGap(sample(left), sample(right), dt, .02) > 0)
            throw new AssertionError("released after a stale host pose");
        right.p.fma(dt, right.v);
        if (departing.step(3, sample(left), sample(right), free, free, dt, 32, allowed, mapping) != null
                || departing.issued() != 0 || departing.releaseGap(sample(left), sample(right), dt, .02) > 0)
            throw new AssertionError("skipped missing sweep");
        left.origin.x += 4e-8;
        if (departing.releaseGap(sample(left), sample(right), dt, .02) > 0)
            throw new AssertionError("unsettled second rebuild");
        // Flight 128, step 26210. Reapply the measured external loads on
        // the complete departing hull. Even a zero-work lever correction
        // needs the final spin, not the velocity used for contact work.
        var trace = Files.readAllLines(Path.of("../keel128-sweep.txt"));
        var loads = WrenchTest.recorded(trace.stream().takeWhile(s -> !s.startsWith("VCLOADMAP")).toList(),
                "VCLOAD ADD 13002 26210 1 ");
        var predicted = loads.predict(left.spin, left.q, dt, left.I.m00());
        var end = new org.joml.Quaterniond(left.q);
        var finalSpin = ContactSolver.Pose.endSpin(predicted, zero, dt, end);
        var measured = ShipContact.Drive.measured(loads, free.gravity());
        var sweep = departing.step(2, sample(left), sample(right), measured, free, dt, 32, allowed,
                new ShipContact.Reaction() {
                    @Override public boolean review(ShipContact.Proposal p) {
                        Replay.check(p.left().spin().distance(finalSpin), 0, 1e-12);
                        Replay.check(end.difference(p.left().rotation()).angle(), 0, 1e-7);
                        return p.impulse().lengthSquared() == 0;
                    }
                    @Override public boolean submit() { return true; }
                });
        if (sweep == null || sweep.work() != 0 || finalSpin.distance(left.spin) < 1e-5)
            throw new AssertionError("missing turning coast");
        var reference = new ContactSolver(cells);
        boolean partial = false;
        for (int i = 1; i <= 12; i++) {
            var x = sample(a);
            var y = sample(b);
            accept = false;
            int start = sent;
            var result = pair.step(i, x, y, free, free, dt, 32, allowed, this);
            if (result != null) {
                if (sent != start || result.work() != 0) throw new AssertionError("unpaid motion");
                advance(reference, a, b, dt, i, result);
                continue;
            }
            if (sent != start + 1 || pair.issued() != 0) throw new AssertionError("refusal published edits");
            var first = new Vector3d(pending.impulse());
            if (pair.step(i, x, y, free, free, dt, 32, (c,p,r) -> false, this) != null || sent != start + 1)
                throw new AssertionError("bypassed cell veto");
            accept = true;
            stopOnSubmit = partial;
            var paid = pair.step(i, x, y, free, free, dt, 32, allowed, this);
            if (paid == null || paid.work() <= 0 || paid.material() <= 0 || sent != start + 2
                    || !first.equals(pending.impulse()) || paid.end() != pair.issued())
                throw new AssertionError("retry failed " + paid + " sends=" + sent + " distance=" + first.distance(pending.impulse()));
            try {
                var duplicate = pair.step(i, x, y, free, free, dt, 32, allowed, this);
                if (!stopOnSubmit || duplicate != null) throw new AssertionError("duplicate accepted");
            } catch (IllegalStateException expected) { }
            if (sent != start + 2 || reviews < 2) throw new AssertionError("duplicate impulse");
            advance(reference, a, b, dt, i, paid);
            if (paid.end() == 0) {
                if (paid.exported() != 0) throw new AssertionError("export without failure");
                withheld(pair);
                pair.seal();
                var old = pair.history(0);
                var other = pair.history(1);
                var floor = new TerrainBuild.Stock();
                for (var c : cells) if (c.side() == 0) floor.add(c);
                floor.add(ReplayMaterials.recorded(1, 0, -61, 0, "Block{minecraft:grass_block}"));
                var queue = new java.util.ArrayDeque<Runnable>();
                var build = new TerrainBuild(queue::add, floor, false, 96, old);
                if (build.poll(96) != null) throw new AssertionError("blocking floor handoff");
                var worker = new Thread(queue.remove());
                worker.start();
                worker.join();
                var wreck = build.poll(96);
                if (wreck == null || wreck.excavate || wreck.receiptCount() != 0 || build.poll(96) != null)
                    throw new AssertionError("bad floor handoff");
                for (int j = 0; j < reference.grid.left.length; j++) {
                    var original = reference.grid.left[j];
                    var landed = wreck.grid.left[j];
                    if (original.left != landed.left || !original.size.equals(landed.size)
                            || !original.shift.equals(landed.shift)) throw new AssertionError("repaired wreck");
                }
                try {
                    ShipContact.resume(cells, kg, sample(a), sample(b), old, pair.history(0));
                    throw new AssertionError("same hull used twice");
                } catch (IllegalArgumentException expected) { }
                var fresh = ShipContact.resume(cells, kg, sample(a), sample(b), old, null);
                fresh.seal();
                checkHistory(fresh.history(0), reference.grid.left);
                checkHistory(fresh.history(1), new ContactSolver(cells).grid.right);
                pair = ShipContact.resume(cells, kg, sample(a), sample(b), old, other);
                if (pair.issued() != 0 || pair.drained()) throw new AssertionError("stale receipt state");
                partial = true;
                continue;
            }
            if (!partial || !(paid.exported() > 0)) throw new AssertionError("missing load history or export");
            if (!pair.retire(0)) throw new AssertionError("missed final publication");
            // Orbit 169 closed with 153 paid cuts and only 152 confirmations.
            // Simulate the last missing acknowledgement on this complete pair.
            withheld(pair);
            for (int j = 0; j < pair.issued(); j++) {
                if (!kg.containsKey(pair.cell(j)) || pair.failedAt(j) != i) throw new AssertionError("wrong cut");
                if (j + 1 < pair.issued()) pair.confirm(j, pair.cell(j));
            }
            var frozen = pair.snapshot();
            var window = new EditWindow(100);
            Runnable unexpected = () -> { throw new AssertionError("duplicate or unbudgeted drain"); };
            if (pair.stopAndDrain(window, () -> 0, unexpected)) throw new AssertionError("lost tail");
            if (pair.step(i + 1, x, y, free, free, dt, 32, allowed, this) != null || sent != start + 2)
                throw new AssertionError("reopened contact during shutdown");
            window.beginTick();
            if (pair.stopAndDrain(window, () -> 0, () -> {})) throw new AssertionError("unconfirmed tail");
            if (!pair.stopAndDrain(window, () -> 1, () -> {
                int last = pair.applied();
                pair.confirm(last, pair.cell(last));
            }) || !pair.stopAndDrain(window, () -> 2, unexpected) || !pair.drained())
                throw new AssertionError("undelivered tail");
            if (frozen.applied() != pair.applied() - 1 || frozen.issued() != pair.issued()
                    || frozen.failure(frozen.applied()) != pair.cell(frozen.applied())
                    || frozen.failedAt(frozen.applied()) != i || pair.snapshot().applied() != pair.applied())
                throw new AssertionError("unconfirmed tail changed after handoff");
            java.util.concurrent.CompletableFuture.runAsync(() -> checkSnapshot(frozen, reference)).join();
            // Orbit 158 advanced from 730 to 734 server edits between two reads
            // of one physics interval. Geometry and work must share one snapshot.
            if (paid.applied() != 0 || pair.applied() != paid.end() || paid.end() <= paid.applied())
                throw new AssertionError("server delivery rewrote the completed interval");
            archive(frozen, reference);
            archive(pair.snapshot(), reference);
            System.out.println("two full hulls, veto, retry, paid cells " + pair.issued());
            return;
        }
        throw new AssertionError("no collision");
    }

    private static void archive(ShipContact.Snapshot snapshot, ContactSolver reference) throws Exception {
        var left = new dev.voidcraft.model.ship.ShipHandle(new dev.voidcraft.model.ship.ShipKey(4),
                dev.voidcraft.model.ship.ShipEpoch.INITIAL);
        var right = new dev.voidcraft.model.ship.ShipHandle(new dev.voidcraft.model.ship.ShipKey(8),
                dev.voidcraft.model.ship.ShipEpoch.INITIAL);
        var space = new dev.voidcraft.model.space.DimensionKey("voidcraft", "space");
        var key = new ShipArchive.Key(4, 29, space, left, right);
        var bytes = new java.io.ByteArrayOutputStream();
        ShipArchive.write(bytes, key, snapshot);
        var image = bytes.toByteArray();
        int count = snapshot.count(0) + snapshot.count(1);
        var read = ShipArchive.read(new java.io.ByteArrayInputStream(image), key, count);
        if (snapshot.applied() < snapshot.issued()) {
            try {
                read.history(left);
                throw new AssertionError("restored unconfirmed damage");
            } catch (IllegalStateException expected) { }
        } else {
            var missing = new dev.voidcraft.model.ship.ShipHandle(left.ship(),
                    new dev.voidcraft.model.ship.ShipEpoch(left.epoch().value() + 1));
            try {
                read.history(missing);
                throw new AssertionError("changed epoch");
            } catch (IllegalArgumentException expected) { }
            for (int side = 0; side < 2; side++) {
                var handle = side == 0 ? left : right;
                var survivors = java.util.Arrays.stream(side == 0 ? reference.grid.left : reference.grid.right)
                        .filter(n -> n.left > 0).toArray(Manifold.Node[]::new);
                var history = read.history(handle);
                checkHistory(history, survivors);
                if (history != read.history(handle)) throw new AssertionError("duplicate history");
                try {
                    history.restore(new Manifold.Node[0]);
                    throw new AssertionError("restored incomplete survey");
                } catch (IllegalArgumentException expected) { }
            }
        }
        if (read.applied() != snapshot.applied() || read.issued() != snapshot.issued())
            throw new AssertionError("lost terminal tail");
        for (int side = 0; side < 2; side++) {
            if (read.count(side) != snapshot.count(side)) throw new AssertionError("different hull");
            for (int i = 0; i < read.count(side); i++)
                if (!snapshot.at(side, i).equals(read.at(side, i)))
                    throw new AssertionError("lost surviving material");
        }
        for (int i = 0; i < read.issued(); i++) {
            if (!read.failure(i).equals(snapshot.failure(i)) || read.failedAt(i) != snapshot.failedAt(i))
                throw new AssertionError("reordered paid work");
        }
        rejectImage(image, new ShipArchive.Key(4, 29, space, right, left), count);
        rejectImage(image, new ShipArchive.Key(4, 30, space, left, right), count);
        rejectImage(image, key, count - 1);
        rejectImage(java.util.Arrays.copyOf(image, image.length - 1), key, count);
        rejectImage(java.util.Arrays.copyOf(image, image.length + 1), key, count);
        image[image.length / 2] ^= 1;
        rejectImage(image, key, count);
    }

    private static void rejectImage(byte[] data, ShipArchive.Key key, int max) {
        try {
            ShipArchive.read(new java.io.ByteArrayInputStream(data), key, max);
            throw new AssertionError("accepted wrong archive");
        } catch (java.io.IOException expected) { }
    }

    private static void checkSnapshot(ShipContact.Snapshot snapshot, ContactSolver reference) {
        int removed = 0;
        for (int side = 0; side < 2; side++) {
            var expected = side == 0 ? reference.grid.left : reference.grid.right;
            if (snapshot.count(side) != expected.length) throw new AssertionError("incomplete stock");
            for (int j = 0; j < expected.length; j++) {
                var value = snapshot.at(side, j);
                var cell = expected[j];
                if (!value.cell().equals(cell.c) || value.remaining() != cell.left
                        || !cell.size.equals(value.width(), value.height(), value.depth())
                        || !cell.shift.equals(value.dx(), value.dy(), value.dz()))
                    throw new AssertionError("different residual " + j);
                if (value.remaining() == 0) removed++;
            }
        }
        if (removed != snapshot.issued()) throw new AssertionError("missing terminal removal");
    }

    private static void withheld(ShipContact pair) {
        try {
            pair.history(0);
            throw new AssertionError("export during active or undelivered contact");
        } catch (IllegalStateException expected) { }
    }

    private static void checkHistory(ShipContact.History history, Manifold.Node[] expected) {
        var target = java.util.Arrays.stream(expected).map(n -> new Manifold.Node(n.c)).toArray(Manifold.Node[]::new);
        history.restore(target);
        for (int i = 0; i < target.length; i++) {
            var n = target[i];
            var e = expected[i];
            if (e.left != n.left || !e.size.equals(n.size) || !e.shift.equals(n.shift))
                throw new AssertionError("lost deformation " + i);
        }
    }

    private static java.util.Map<ContactMaterial.Cell, ShipContact.Residual> shapes(ContactSolver solver) {
        var result = new java.util.HashMap<ContactMaterial.Cell, ShipContact.Residual>();
        for (var side : java.util.List.of(solver.grid.left, solver.grid.right)) {
            for (var n : side) {
                n.expand();
                result.put(n.c, new ShipContact.Residual(n.c, n.left, n.size.x, n.size.y, n.size.z,
                        n.shift.x, n.shift.y, n.shift.z));
            }
        }
        return result;
    }

    private static void advance(ContactSolver reference, Manifold.Body a, Manifold.Body b,
            double dt, long step, ShipContact.Result actual) {
        var before = shapes(reference);
        a.v.y -= .525 * 10 * dt;
        b.v.y -= .525 * 10 * dt;
        var zero = new Vector3d();
        reference.u.drive = new ContactSolver.Pose.Drive(new Vector3d(a.spin), zero, zero, zero);
        reference.v.drive = new ContactSolver.Pose.Drive(new Vector3d(b.spin), zero, zero, zero);
        var expected = reference.step(a, b, dt, 32);
        if (expected == null || expected.receiptEnd() != actual.end()) throw new AssertionError("wrong failures");
        // Replay the entire occupied geometry from only the delivered interval.
        // The first contact has no removals, but still changes surviving boxes.
        var frame = actual.geometry();
        if (frame.step() != step) throw new AssertionError("stale geometry");
        for (int side = 0; side <= 1; side++) {
            var body = side == 0 ? a : b;
            var lattice = side == 0 ? frame.left() : frame.right();
            var centre = new Vector3d(body.origin).sub(lattice.ox(), lattice.oy(), lattice.oz())
                    .rotate(new org.joml.Quaterniond(lattice.qx(), lattice.qy(), lattice.qz(), lattice.qw()))
                    .add(lattice.x(), lattice.y(), lattice.z());
            Replay.check(centre.distance(body.p), 0, 1e-9);
            Replay.check(new org.joml.Quaterniond(lattice.qx(), lattice.qy(), lattice.qz(), lattice.qw())
                    .difference(body.q).angle(), 0, 1e-7);
        }
        int removed = 0;
        var seen = new java.util.HashSet<ContactMaterial.Cell>();
        for (var change : frame.changes()) {
            var prior = before.put(change.cell(), change);
            if (prior == null || prior.equals(change) || !seen.add(change.cell()))
                throw new AssertionError("unknown, unchanged or duplicate cell");
            if (change.remaining() == 0) removed++;
        }
        if (removed != actual.end() - actual.first() || !before.equals(shapes(reference)))
            throw new AssertionError("replica differs from the committed hulls");
        try {
            frame.changes().clear();
            throw new AssertionError("writable geometry");
        } catch (UnsupportedOperationException expectedFailure) { }
        Replay.check(expected.spent(), actual.work(), .001);
        Replay.check(expected.materialWork(), actual.material(), .001);
        a.v.y -= .475 * 10 * dt;
        b.v.y -= .475 * 10 * dt;
    }

    public static void main(String[] args) throws Exception { new PairBridge().run(); }
}
