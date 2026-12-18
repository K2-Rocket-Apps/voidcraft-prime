package dev.voidcraft.verification.contact;

import static dev.voidcraft.verification.contact.Replay.*;

import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.zip.GZIPInputStream;

/** Flight 35, before first underside load. Coast with fixed mass properties. */
final class Underside {
    public static void main(String[] arguments) throws Exception {
        var poses = Files.readAllLines(Path.of("below.txt"));
        var a = body(poses.get(0));
        var b = body(poses.get(1));
        var cells = new ArrayList<ReplayMaterials.Cell>();
        try (var input = new BufferedReader(new InputStreamReader(
                new GZIPInputStream(Files.newInputStream(Path.of("below.cells.gz")))))) {
            for (String line : input.lines().toList()) {
                var s = line.split(" ");
                cells.add(new ReplayMaterials.Cell(Integer.parseInt(s[0]), Integer.parseInt(s[1]),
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
                if (step - released == 10) return;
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
