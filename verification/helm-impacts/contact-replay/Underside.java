package dev.voidcraft.adapter.vs.contact;

import static dev.voidcraft.adapter.vs.contact.Replay.*;

import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.zip.GZIPInputStream;

/** Flight 35, before first underside load. Coast with fixed mass properties. */
final class Underside {
    // Rebuild from the saved survivors in a different order, as happens after
    // the upper ship separates and falls onto a different collision partner.
    private static ContactSolver resume(ContactSolver previous, List<ContactMaterial.Cell> cells) {
        return ContactSolver.resume(previous.grid.left, cells, false, (cell, state) -> cell.state().equals(state));
    }

    // Both damaged ships can meet again. The surveying side and order
    // can reverse. Transferring only the first hull silently repairs the other.
    private static void recontact(ContactSolver old) {
        var cells = new ArrayList<ContactMaterial.Cell>();
        var shapes = new HashMap<ContactMaterial.Cell, MaterialState>();
        double[] debt = new double[2];
        for (var item : old.all) {
            if (item.q.left == 0) continue;
            var c = item.q.c;
            var swapped = new ContactMaterial.Cell(1 - c.side(), c.x(), c.y(), c.z(), c.state(), c.resistance());
            cells.add(swapped);
            debt[swapped.side()] += item.q.price - item.q.left;
            shapes.put(swapped, new MaterialState(item));
        }
        Collections.reverse(cells);
        if (Math.min(debt[0], debt[1]) <= 0) throw new AssertionError("both hulls need prior deformation");
        var next = ContactSolver.resumePair(old.grid.right, old.grid.left, cells,
                (cell, state) -> cell.state().equals(state));
        check(next.receipts(), debt[0] + debt[1], .01);
        if (next.failureCount != 0 || next.receiptCount() != 0) throw new AssertionError("double charge");
        for (var item : next.all)
            if (!new MaterialState(item).equals(shapes.remove(item.q.c)))
                throw new AssertionError("wrong hull after side reversal");
        if (!shapes.isEmpty()) throw new AssertionError("missing survivor");
        var original = old.receipts();
        cells.removeIf(c -> c.equals(next.r[0].q.c));
        try {
            ContactSolver.resumePair(old.grid.right, old.grid.left, cells, (cell, state) -> true);
            throw new AssertionError("accepted incomplete second hull");
        } catch (IllegalArgumentException expected) {
            check(old.receipts(), original, 0);
        }
        next.r[0].q.size.zero();
        next.l[0].q.size.zero();
        for (var item : old.all)
            if (item.q.left > 0 && item.q.size.lengthSquared() == 0)
                throw new AssertionError("shared mutable shape across impacts");
    }

    private static void checkTransfer(ContactSolver previous) {
        var cells = new ArrayList<ContactMaterial.Cell>();
        var expected = new HashMap<ContactMaterial.Cell, MaterialState>();
        double carried = 0;
        for (var cell : previous.l) {
            if (cell.q.left == 0) continue;
            expected.put(cell.q.c, new MaterialState(cell));
            cells.add(cell.q.c);
            carried += cell.q.price - cell.q.left;
        }
        if (carried <= 0) throw new AssertionError("no partial work to resume");
        Collections.reverse(cells);
        cells.add(Replay.recordedCell(1, 0, -61, 0, "Block{minecraft:bedrock}"));
        var next = resume(previous, cells);
        check(carried, next.receipts(), .01);
        if (next.failureCount != 0) throw new AssertionError("duplicated first impact");
        for (var cell : next.l) {
            if (!new MaterialState(cell).equals(expected.remove(cell.q.c)))
                throw new AssertionError("lost prior shape or resistance");
        }
        if (!expected.isEmpty()) throw new AssertionError("missing hull");
        // A prior wound must not be replaced by an invented price,
        // invalid thickness or a shard outside the surveyed material.
        var wound = Arrays.stream(previous.grid.left)
                .filter(n -> n.left > 0 && n.left < n.price).findFirst().orElseThrow();
        double remaining = wound.left;
        for (double value : new double[]{Double.NaN, -1, wound.price + 1}) {
            wound.left = value;
            reject(previous, cells);
        }
        wound.left = remaining;
        double width = wound.size.x, offset = wound.shift.x;
        for (double value : new double[]{Double.NaN, 0, -1, 2}) {
            wound.size.x = value;
            reject(previous, cells);
        }
        wound.size.x = width;
        for (double value : new double[]{Double.NaN, -1, 1}) {
            wound.shift.x = value;
            reject(previous, cells);
        }
        wound.shift.x = offset;
        var first = cells.remove(0);
        reject(previous, cells);
        cells.add(cells.get(0));
        reject(previous, cells);
        // Same appearance and crush energy do not imply the same tangential response.
        cells.set(cells.size() - 1, new ContactMaterial.Cell(first.side(), first.x(), first.y(),
                first.z(), first.state(), new ContactMaterial.Resistance(first.cost(), 0)));
        reject(previous, cells);
        cells.set(cells.size() - 1, Replay.recordedCell(
                0, first.x(), first.y(), first.z(), "Block{minecraft:gold_block}"));
        reject(previous, cells);
    }

    private static void reject(ContactSolver previous, List<ContactMaterial.Cell> cells) {
        try {
            resume(previous, cells);
            throw new AssertionError("accepted missing, duplicate or replaced material");
        } catch (IllegalArgumentException expected) {
            // A new survey is required.
        }
    }
    public static void main(String[] arguments) throws Exception {
        var poses = Files.readAllLines(Path.of("below.txt"));
        var a = body(poses.get(0));
        var b = body(poses.get(1));
        var cells = new ArrayList<ContactMaterial.Cell>();
        try (var input = new BufferedReader(new InputStreamReader(
                new GZIPInputStream(Files.newInputStream(Path.of("below.cells.gz")))))) {
            for (String line : input.lines().toList()) {
                var s = line.split(" ");
                cells.add(Replay.recordedCell(Integer.parseInt(s[0]), Integer.parseInt(s[1]),
                        Integer.parseInt(s[2]), Integer.parseInt(s[3]), s[4]));
            }
        }
        var m = new ContactSolver(cells);
        double gap = Envelope.clearance(m, a, b);
        if (m.l.length != 2436 || m.r.length != 2436 || !(gap > 0))
            throw new AssertionError("unclear approach " + gap);
        var p = momentum(a).add(momentum(b));
        var h = angular(a).add(angular(b));
        double energy = a.energy() + b.energy();
        double work = 0;
        int released = -1;
        int loaded = 0;
        long priorTop = 0;
        boolean crossed = false;
        double receiptAtRelease = 0;
        for (int step = 0; step < 120; step++) {
            var result = m.step(a, b, 1. / 60, 32);
            if (result == null) throw new AssertionError("rejected step " + step);
            work += result.spent();
            check(energy - a.energy() - b.energy(), work, .01);
            check(m.receipts(), work, .01);
            check(p.distance(momentum(a).add(momentum(b))), 0, .001);
            check(h.distance(angular(a).add(angular(b))), 0, .01);
            int overlap = m.localOverlaps(a, b);
            if (overlap != 0) throw new AssertionError("overlap at " + step + " count " + overlap);
            long top = Arrays.stream(m.l).filter(c -> c.q.left == 0).count();
            long bottom = m.failureCount - top;
            if (step == 0 && !(top > 0 && b.v.y > a.v.y))
                throw new AssertionError("no underside failure on the first advancing step");
            if (top > priorTop) loaded++;
            priorTop = top;
            if (b.p.y > a.p.y) crossed = true;
            if (step < 3 || step % 10 == 0) System.out.println(step + " " + work + " " + top + " " + bottom + " " + a.v.y
                    + " " + b.v.y + " " + a.spin.length());
            if (released >= 0) {
                if (result.spent() != 0 || m.receipts() != receiptAtRelease
                        || m.j.lengthSquared() != 0 || m.torqueA.lengthSquared() != 0
                        || m.torqueB.lengthSquared() != 0 || m.nativeOverlaps(a, b) > 0)
                    throw new AssertionError("contact persisted beyond clearance");
                if (step - released == 10) {
                    checkTransfer(m);
                    recontact(m);
                    return;
                }
            } else if (crossed && b.v.y > a.v.y && Envelope.clearance(m, a, b) > 0) {
                if (top == 0 || bottom == 0 || loaded < 2 || a.spin.length() == 0)
                    throw new AssertionError("crossed without progressive damage and rotation");
                released = step;
                receiptAtRelease = m.receipts();
                System.out.println("original cubes clear at " + step);
            }
        }
        throw new AssertionError("no verified exit above the upper ship");
    }
}
