package dev.voidcraft.adapter.vs.contact;

import java.io.*;
import java.util.*;
import java.util.zip.GZIPInputStream;
import org.joml.*;

final class RebuiltInertia {
    static Manifold.Body measured(String data) {
        var s = Arrays.stream(data.split(" ")).mapToDouble(Double::parseDouble).toArray();
        return new Manifold.Body(new Vector3d(), new Vector3d(s[2],s[3],s[4]), new Quaterniond(),
                new Vector3d(1,2,3), new Vector3d(.2,-.3,.1), s[0], new Matrix3d().scaling(s[1]));
    }

    public static void main(String[] args) throws IOException {
        var kg = new LinkedHashMap<ContactMaterial.Cell,Double>();
        try (var in = new BufferedReader(new InputStreamReader(
                new GZIPInputStream(new FileInputStream("rebuilt.txt.gz"))))) {
            String initial = in.readLine();
            for (int k = 0; k < 2436; k++) {
                String[] s = in.readLine().split(" ");
                kg.put(ReplayMaterials.recorded(0, Integer.parseInt(s[0]), Integer.parseInt(s[1]),
                        Integer.parseInt(s[2]), "Block{minecraft:stone}"), Double.valueOf(s[3]));
            }
            var stock = new ArrayList<>(kg.keySet());
            stock.add(ReplayMaterials.recorded(1, 1, 1, 1, "Block{minecraft:stone}"));
            for (int j = 0; j < 3; j++) {
                var end = in.readLine().split(" ",2);
                var expected = measured(end[1]);
                int[] removed = Arrays.stream(in.readLine().split(" ")).mapToInt(Integer::parseInt).toArray();
                for (int batch : new int[]{1,removed.length}) {
                    var ledger = ShedMass.classic(0, kg, measured(initial));
                    var solver = new ContactSolver(stock) {
                        int count;
                        int receiptCount() { return count; }
                        ContactMaterial.Cell failure(int id) { return stock.get(removed[id]); }
                    };
                    var body = measured(initial);
                    double energy = body.energy();
                    while (solver.count < removed.length) {
                        solver.count += batch;
                        body = ledger.update(body, solver);
                    }
                    Replay.check(body.mass, expected.mass, 0);
                    Replay.check(body.origin.distance(expected.origin), 0, 2e-6);
                    Replay.check(body.energy()+ledger.energy, energy, .01);
                    System.out.println(end[0]+" batch "+batch+" inertia error "+(body.I.m00()-expected.I.m00()));
                    Replay.check(body.I.m00(), expected.I.m00(), 2);
                }
            }
        }
    }
}
