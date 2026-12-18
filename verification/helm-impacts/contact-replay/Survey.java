package dev.voidcraft.verification.contact;

import java.io.*;
import java.util.*;
import java.util.zip.GZIPInputStream;
import org.joml.Matrix3d;
import org.joml.Quaterniond;
import org.joml.Vector3d;

final class Survey {
    private static Vector3d at(double[] a, int i) {
        return new Vector3d(a[i], a[i + 1], a[i + 2]);
    }

    public static void main(String[] args) throws IOException {
        var hull = new ArrayList<ReplayMaterials.Cell>();
        try (var input = new BufferedReader(new InputStreamReader(
                new GZIPInputStream(new FileInputStream("edge.txt.gz"))))) {
            double[] a = Arrays.stream(input.readLine().split(" ")).mapToDouble(Double::parseDouble).toArray();
            var ship = new Manifold.Body(at(a, 0), at(a, 9), new Quaterniond(a[12], a[13], a[14], a[15]),
                    at(a, 3), at(a, 6), 6758700, new Matrix3d());
            for (String line; (line = input.readLine()) != null; ) {
                String[] s = line.split(" ");
                hull.add(new ReplayMaterials.Cell(0, Integer.parseInt(s[0]), Integer.parseInt(s[1]),
                        Integer.parseInt(s[2]), s[3]));
            }
            if (hull.size() != 2436) throw new AssertionError("incomplete ship");
            hull.add(new ReplayMaterials.Cell(1, 0, 0, 0, "Block{minecraft:stone}"));
            var m = new ContactSolver(hull);
            var min = new Vector3d(-2216, 86, -2736);
            var max = new Vector3d(-2128, 178, -2352);
            // Move one physics step west to reproduce the sphere refusal on the next callback.
            ship.p.fma(1. / 60, ship.v);
            if (!Envelope.covered(m.grid.left, ship, .45, min, max))
                throw new AssertionError("false refusal at west survey edge");
            if (Envelope.covered(m.grid.left, ship, 15, min, max))
                throw new AssertionError("lost travel margin");
            if (Envelope.covered(m.grid.left, ship, Double.NaN, min, max)
                    || Envelope.covered(m.grid.left, ship, -1, min, max))
                throw new AssertionError("invalid travel");
            for (var node : m.grid.left) node.left = 0;
            ship.p.x -= 15;
            if (Envelope.covered(m.grid.left, ship, .45, min, max))
                throw new AssertionError("west face outside survey");
        }
    }
}
