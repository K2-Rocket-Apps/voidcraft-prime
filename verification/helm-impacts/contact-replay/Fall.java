package dev.voidcraft.verification.contact;

import static dev.voidcraft.verification.contact.Replay.*;

import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.zip.GZIPInputStream;
import org.joml.Matrix3d;
import org.joml.Quaterniond;
import org.joml.Vector3d;

/** Upper ship after the belly4 underside strike, with the floor protected against excavation. */
final class Fall {
    public static void main(String[] args) throws Exception {
        check(replay("grass_block", false), replay("bedrock", true), .01);
        check(replay("pointed_dripstone", false), replay("pointed_dripstone", true), .01);
    }

    private static double replay(String floor, boolean excavate) throws Exception {
        var a = body(Files.readString(Path.of("fall.txt")).trim());
        var zero = new Vector3d();
        var b = new Manifold.Body(zero, zero, new Quaterniond(), zero, zero, Double.POSITIVE_INFINITY,
                new Matrix3d());
        b.inverse.zero();
        var cells = new ArrayList<ReplayMaterials.Cell>();
        try (var input = new BufferedReader(new InputStreamReader(
                new GZIPInputStream(Files.newInputStream(Path.of("fall.cells.gz")))))) {
            for (String line : input.lines().toList()) {
                var s = line.split(" ");
                cells.add(Replay.recordedCell(0, Integer.parseInt(s[0]), Integer.parseInt(s[1]),
                        Integer.parseInt(s[2]), s[3]));
            }
        }
        if (cells.size() != 1062 || a.v.y > -38) throw new AssertionError("wrong falling hull");
        for (int x = -48; x < 48; x++)
            for (int z = 32; z < 128; z++)
                if (floor.equals("pointed_dripstone")) {
                    // react65 edit 17011, a cave tip excluded by Fabric's fluid guard.
                    var state = "Block{minecraft:pointed_dripstone}[thickness=tip_merge,"
                            + "vertical_direction=down,waterlogged=true]";
                    cells.add(new ReplayMaterials.Cell(1, x, -61, z, state,
                            new ReplayMaterials.Resistance(253000, .3395256916996047), true));
                } else {
                    cells.add(Replay.recordedCell(1, x, -61, z, "Block{minecraft:" + floor + "}"));
                }
        var m = new ContactSolver(cells, excavate);
        if (Envelope.clearance(m, a, b) <= 0) throw new AssertionError("initial overlap");
        int loaded = 0;
        double total = 0;
        for (int i = 0; i < 90 && loaded < 10; i++) {
            a.v.y -= 10. / 60;
            var p = momentum(a);
            var h = angular(a);
            double before = a.energy();
            var result = m.step(a, b, 1. / 60, 32);
            if (result == null) throw new AssertionError("rejected at " + i);
            if (result.spent() > 0) loaded++;
            total += result.spent();
            check(before - a.energy(), result.spent(), .01);
            if (m.sweptMass != 0 || m.debrisEnergy != 0 || m.inelastic != 0)
                throw new AssertionError("protected ground consumed excavation work");
            check(total, m.receipts(), .01);
            check(p.sub(momentum(a)).distance(m.groundMomentum), 0, .001);
            check(h.sub(angular(a)).distance(m.groundMoment), 0, .01);
        }
        for (var rock : m.r)
            if (rock.q.left != rock.q.price) throw new AssertionError("protected terrain changed");
        if (loaded < 10 || m.failureCount == 0 || total <= 0 || a.v.y <= -38)
            throw new AssertionError("no progressive hull braking");
        System.out.println("fall on " + floor + ": " + loaded + " loads, " + total + " J, " + m.failureCount
                + " additional failures, vertical speed " + a.v.y);
        return total;
    }
}
