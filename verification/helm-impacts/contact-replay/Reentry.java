package dev.voidcraft.verification.contact;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.zip.GZIPInputStream;
import org.joml.Matrix3d;
import org.joml.Quaterniond;
import org.joml.Vector3d;

/** Post-tow trajectory of the upper ship. Include all 145 removed cubes in the native clearance test. */
final class Reentry {
    public static void main(String[] args) throws Exception {
        var cells = new ArrayList<ReplayMaterials.Cell>();
        try (var in = new BufferedReader(new InputStreamReader(
                new GZIPInputStream(Files.newInputStream(Path.of("descent.cells.gz")))))) {
            for (var line : in.lines().toList()) {
                var c = line.split(" ");
                cells.add(new ReplayMaterials.Cell(0, Integer.parseInt(c[0]), Integer.parseInt(c[1]),
                        Integer.parseInt(c[2]), c[3]));
            }
        }
        if (cells.size() != 768) throw new AssertionError("incomplete pre-impact geometry");
        var hull = cells.stream().map(Manifold.Node::new).toArray(Manifold.Node[]::new);
        var origin = new Vector3d(-28669951.271531396, 132.00771208226485, 12290038.728148973);
        int expected = 31304, first = 0;
        for (var line : Files.readAllLines(Path.of("descent.txt"))) {
            double[] d = Arrays.stream(line.split(" ")).mapToDouble(Double::parseDouble).toArray();
            if (d[0] != expected || d[5] <= 0) throw new AssertionError("missing upward sample");
            var a = new Manifold.Body(Replay.triple(d, 1), origin, new Quaterniond(d[10], d[11], d[12], d[13]),
                    Replay.triple(d, 4), Replay.triple(d, 7), 622400, new Matrix3d().scale(3.853773153405022E7));
            boolean approaching = Envelope.floorWindow(hull, a, -60, .05, 20);
            if (expected <= 31406 && approaching) throw new AssertionError("blocked clean withdrawal");
            if (approaching && first == 0) first = expected;
            if (expected == 31520) {
                if (!approaching) throw new AssertionError("rotating wreck missed while rising");
                a.spin.zero();
                if (Envelope.floorWindow(hull, a, -60, .05, 20))
                    throw new AssertionError("invented rotation");
            }
            if (expected == 31532 && !Envelope.floorWindow(hull, a, -60, 0, 0))
                throw new AssertionError("missed crossing");
            expected += 6;
        }
        if (expected != 31538 || first == 0 || first > 31520) throw new AssertionError("late interception");
        System.out.println("rotating return advisory " + first + " before full-cube crossing 31532");
    }
}
