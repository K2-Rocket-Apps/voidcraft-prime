package dev.voidcraft.verification.contact;

import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.zip.GZIPInputStream;
import org.joml.Vector3d;

/** Predict first, then reveal the following measurement. Never use it to change the current load. */
final class ForecastCheck {
    static double p95(double[] values) {
        Arrays.sort(values);
        return values[(int) Math.ceil(.95 * values.length) - 1];
    }

    public static void main(String[] args) throws IOException {
        var test = new LoadHistory();
        var previous = new Vector3d(8, 1, 3);
        if (test.forecast(previous) || previous.x != 8) throw new AssertionError("missing fallback");
        test.observe(previous);
        test.observe(new Vector3d(9, 2, 3));
        test.observe(new Vector3d(13, 1, 5));
        if (!test.forecast(previous) || !previous.equals(new Vector3d(14, 1, 5)))
            throw new AssertionError("unbounded extrapolation");
        test.observe(new Vector3d(Double.NaN));
        if (test.forecast(previous)) throw new AssertionError("stale force after discontinuity");
        List<String> samples;
        try (var in = new BufferedReader(new InputStreamReader(
                new GZIPInputStream(Files.newInputStream(Path.of("keel-forces.txt.gz")))))) {
            samples = in.lines().toList();
        }
        if (samples.size() != 260) throw new AssertionError("truncated force recording");
        var force = new LoadHistory[]{new LoadHistory(), new LoadHistory()};
        var torque = new LoadHistory[]{new LoadHistory(), new LoadHistory()};
        var linear = new double[samples.size()];
        var angular = new double[samples.size()];
        for (int i = 0; i < samples.size(); i++) {
            double[] row = Arrays.stream(samples.get(i).split(" ")).mapToDouble(Double::parseDouble).toArray();
            if (row[1] != i % 2 || row[0] != 25622 + 6 * (i / 2)) throw new AssertionError("gap");
            var air = Replay.triple(row, 4);
            var v = new Vector3d(air);
            var w = new Vector3d();
            var f = force[i % 2];
            var t = torque[i % 2];
            if (f.forecast(v)) v.div(row[2]);
            if (t.forecast(w)) w.div(row[3]);
            var actual = air.add(Replay.triple(row, 7), new Vector3d());
            var spin = Replay.triple(row, 10);
            linear[i] = actual.distance(v);
            angular[i] = spin.distance(w);
            f.observe(actual.mul(row[2]));
            t.observe(spin.mul(row[3]));
        }
        System.out.println("residual forecast p95 velocity " + p95(linear) + " spin " + p95(angular));
        if (p95(linear) >= .02 || p95(angular) >= .002)
            throw new AssertionError("stale force or missing torque on the underside approach");
    }
}
