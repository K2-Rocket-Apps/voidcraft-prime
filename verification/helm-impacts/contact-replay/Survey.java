package dev.voidcraft.adapter.vs.contact;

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
        var hull = new ArrayList<ContactMaterial.Cell>();
        try (var input = new BufferedReader(new InputStreamReader(
                new GZIPInputStream(new FileInputStream("edge.txt.gz"))))) {
            double[] a = Arrays.stream(input.readLine().split(" ")).mapToDouble(Double::parseDouble).toArray();
            var ship = new Manifold.Body(at(a, 0), at(a, 9), new Quaterniond(a[12], a[13], a[14], a[15]),
                    at(a, 3), at(a, 6), 6758700, new Matrix3d());
            for (String line; (line = input.readLine()) != null; ) {
                String[] s = line.split(" ");
                hull.add(ReplayMaterials.recorded(0, Integer.parseInt(s[0]), Integer.parseInt(s[1]),
                        Integer.parseInt(s[2]), s[3]));
            }
            if (hull.size() != 2436) throw new AssertionError("incomplete ship");
            hull.add(ReplayMaterials.recorded(1, 0, 0, 0, "Block{minecraft:stone}"));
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
            delayedRelease(m);
            descent(m);
            rotatingDescent(m);
            east(m);
            for (var node : m.grid.left) node.left = 0;
            ship.p.x -= 15;
            if (Envelope.covered(m.grid.left, ship, .45, min, max))
                throw new AssertionError("west face outside survey");
        }
    }

    // Ridge101, last complete step before a descending corner left the
    // survey. Include all hull cells until the host confirms a rebuild.
    private static void rotatingDescent(ContactSolver m) {
        var body = new Manifold.Body(
                new Vector3d(-2178.867857080956,108.6240682426974,-2488.9520854207767),
                new Vector3d(-28669951.479521997,132.40395883525395,12290049.302712657),
                new Quaterniond(-.08153224749669148,-.8650196979441136,.47485123210522273,-.140034717677313),
                new Vector3d(-.4909044144369546,-22.055620951903165,.5316626267813263),
                new Vector3d(.32786926891139595,-.11946877362313255,.004895098504476002),
                6724200, new Matrix3d().scaling(7.476037722750801e8));
        var needed = Envelope.forecast(m.grid.left, body, 1, 10, .79);
        if (needed.minY() >= 86 || needed.minY() % 16 != 0 || needed.maxZ() % 16 != 0)
            throw new AssertionError("missed vertical prefetch");
        var lo = new Vector3d(needed.minX(),needed.minY(),needed.minZ());
        var hi = new Vector3d(needed.maxX(),needed.maxY(),needed.maxZ());
        if (!Envelope.covered(m.grid.left, body, 1., 10., lo, hi))
            throw new AssertionError("rejected the entire preloaded descent");
        if (Envelope.covered(m.grid.left, body, Double.NaN, 10., lo, hi)
                || Envelope.covered(m.grid.left, body, 1., -1., lo, hi))
            throw new AssertionError("invalid motion bound");
        // Bracket the initial hull, including all original cubes. Its
        // bottom will leave this box well before the end of the descent.
        double floor = Double.POSITIVE_INFINITY;
        for (var node : m.grid.left) {
            var c = node.c;
            var centre = new Vector3d(c.x() + .5, c.y() + .5, c.z() + .5)
                    .sub(body.origin).rotate(body.q).add(body.p);
            floor = Math.min(floor, centre.y - 1);
        }
        var shortSurvey = new Vector3d(lo.x, floor, lo.z);
        if (!Envelope.covered(m.grid.left, body, 0., 0., shortSurvey, hi)
                || Envelope.covered(m.grid.left, body, 1., 10., shortSurvey, hi))
            throw new AssertionError("admitted descent through the lower survey boundary");
        for (int i = 0; i <= 60; i++) {
            if (!Envelope.covered(m.grid.left,body,.79,lo,hi)) throw new AssertionError("miss at " + i);
            body.p.fma(1./60,body.v);
            body.p.y -= 5./3600;
            body.v.y -= 10./60;
            body.q.integrate(1./60,body.spin.x,body.spin.y,body.spin.z);
        }
        System.out.println("rotating descent " + needed);
    }

    // Direct55, step 54284, 503 acknowledgments outstanding. Project the
    // last measured pose through the next second of straight coasting.
    private static void delayedRelease(ContactSolver m) {
        var a = new Manifold.Body(
                new Vector3d(-2186.177444336068, 142.88098672842233, -2376.009850055291),
                new Vector3d(-28669951.421672426, 132.37363948548006, 12290049.557563683),
                new Quaterniond(.015648165235638365, -.8547354920182684, -.009925262707535335,
                        .5187329397380055),
                new Vector3d(-15.716107263688174, .21880974552459523, 52.869184775954636),
                new Vector3d(-.010662660397386947, -.0050612551916820415, -.002619124929999217),
                6872400, new Matrix3d());
        var min = new Vector3d(-2304, 98, -2736);
        var previous = new Vector3d(-2128, 178, -2352);
        var extended = new Vector3d(-2128, 178, -2240);
        for (int i = 1; i <= 60; i++) {
            a.p.fma(1. / 60, a.v);
            a.q.integrate(1. / 60, a.spin.x, a.spin.y, a.spin.z);
            if (i == 1 && Envelope.covered(m.grid.left, a, 1.1, min, previous))
                throw new AssertionError("lost direct55 refusal");
            if (!Envelope.covered(m.grid.left, a, 1.1, min, extended))
                throw new AssertionError("uncovered pending handoff at " + i);
        }
    }

    // light62, last fully recorded pose before descending out of coverage.
    // Advance rotation by one step to the measured refusal position.
    private static void descent(ContactSolver m) {
        var a = new Manifold.Body(new Vector3d(-2188.646630308061, 114.31630145884684, -2583.100276237544),
                new Vector3d(-28669951.550917715, 132.4050498398563, 12290049.367033921),
                new Quaterniond(.06271638611182588, -.9150559193132477, .31074057982098385, .2493583996888378),
                new Vector3d(-1.5057080452606897, -3.1200605979620377, -2.3366611674646265),
                new Vector3d(-.016366981475979262, .017384332608566536, .002812157853382403),
                6681400, new Matrix3d());
        a.q.integrate(1. / 60, a.spin.x, a.spin.y, a.spin.z);
        var max = new Vector3d(-2128, 178, -2240);
        double travel = .2523402097959941;
        if (Envelope.covered(m.grid.left, a, travel, new Vector3d(-2304, 98, -2736), max))
            throw new AssertionError("lost light62 descent refusal");
        var min = new Vector3d(-2304, 86, -2736);
        for (int i = 0; i <= 60; i++) {
            if (!Envelope.covered(m.grid.left, a, travel, min, max))
                throw new AssertionError("uncovered descent at " + i);
            a.p.fma(1. / 60, a.v);
            a.v.y -= 10. / 60;
            a.q.integrate(1. / 60, a.spin.x, a.spin.y, a.spin.z);
            travel += 10. / 3600;
        }
    }

    // visit71. Last measured quaternion at 55820, then the centre and
    // velocity published when the old survey boundary failed at 55826.
    private static void east(ContactSolver m) {
        var body = new Manifold.Body(
                new Vector3d(-2154.6439780103424, 129.34661446998774, -2551.8686352524223),
                new Vector3d(-28669951.539983977, 132.39471492108942, 12290049.370647257),
                new Quaterniond(-.09685424198176794, -.8232774050959449, -.059701743615570485, .5561198358968015),
                new Vector3d(8.515608304333, -1.6725447679846184, 7.136079832162069),
                new Vector3d(.004252144167454786, .011442257134334364, -.0006064967704388915),
                6722700, new Matrix3d());
        body.q.integrate(1. / 60, body.spin.x, body.spin.y, body.spin.z);
        var old = new Vector3d(-2128, 178, -2240);
        var min = new Vector3d(-2304, 86, -2736);
        double travel = .3620730284928695;
        if (Envelope.covered(m.grid.left, body, travel, min, old))
            throw new AssertionError("missing east-edge regression");
        var area = new TerrainColumns(-144, -133, -171, -141);
        if (area.count() != 192 * 496 || area.x(0) != -2304 || area.z(0) != -2736
                || area.x(191) != -2113 || area.z(191) != -2736 || area.x(192) != -2304
                || area.z(192) != -2735 || area.z(area.count() - 1) != -2241)
            throw new AssertionError("mismatched column traversal");
        for (int i : new int[]{-1, area.count()}) {
            try {
                area.x(i);
                throw new AssertionError("out of bounds column");
            } catch (IndexOutOfBoundsException expected) { }
        }
        var max = new Vector3d(area.maxX(), 178, area.maxZ());
        for (int i = 0; i <= 60; i++) {
            if (!Envelope.covered(m.grid.left, body, travel, min, max))
                throw new AssertionError("lost coverage during lateral deflection at " + i);
            body.p.fma(1. / 60, body.v);
            body.q.integrate(1. / 60, body.spin.x, body.spin.y, body.spin.z);
        }
    }
}
