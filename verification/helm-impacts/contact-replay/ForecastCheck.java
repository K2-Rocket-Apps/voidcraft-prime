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
        ridge();
        // Air-off diagnostic, ground steps 30854 to 30860. No helm load.
        var start = new Vector3d(-1.7548096595277316, -0.14189134085434105, 1.306694501421452);
        var recorded = new Vector3d(-1.0804449663881373, -0.12824894146790322, 1.3327295197825493);
        var moment = new Vector3d(-6.432376108253367E7, -1301203.5708539162, -2484186.558331104);
        var transfer = moment.mul(-1.0 / 9.538555501858972E7);
        if (start.add(transfer, new Vector3d()).distance(recorded) < 1e-5)
            throw new AssertionError("lost the measured spin discrepancy");
        var zero = new Vector3d();
        var drive = new ContactSolver.Pose.Drive(start, zero, zero, zero);
        var predicted = ContactSolver.Pose.endSpin(drive, transfer, 1. / 60, new org.joml.Quaterniond());
        if (!(predicted.distance(recorded) < 1e-8))
            throw new AssertionError("normalization attributed to outside torque");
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

    // The air reading is from the server tick. Reveal the residual of
    // each integrated interval only after making the prediction.
    private static void ridge() throws IOException {
        var predictor = new GroundPrediction();
        var fallback = new Vector3d(2, 1, -3);
        var v = new Vector3d(1, 2, 3);
        if (!predictor.start(1, v, fallback).equals(fallback)) throw new AssertionError("initial air");
        predictor.end(1, 60, v, 1. / 60);
        if (!predictor.start(7, v, fallback).equals(new Vector3d())) throw new AssertionError("zero residual");
        predictor.end(7, 60, v, 1. / 60);
        if (!predictor.start(19, v, fallback).equals(fallback)) throw new AssertionError("gap");
        predictor.end(19, 60, v, 1. / 60);
        predictor.reset();
        if (!predictor.start(25, v, fallback).equals(fallback)) throw new AssertionError("new claim");
        predictor.reset();
        var errors = new double[779];
        var raw = new double[errors.length];
        int n = 0;
        try (var in = new BufferedReader(new InputStreamReader(
                new GZIPInputStream(new FileInputStream("ridge-load.txt.gz"))))) {
            for (String line; (line = in.readLine()) != null; ) {
                double[] r = Arrays.stream(line.split(" ")).mapToDouble(Double::parseDouble).toArray();
                if (r[0] != 50798 + n * 6 || r.length != 14) throw new AssertionError("gap");
                var reported = Replay.triple(r, 5);
                var velocity = Replay.triple(r, 2);
                var prediction = predictor.start((long) r[0], velocity, reported);
                var measured = Replay.triple(r, 8);
                raw[n] = measured.distance(reported) / (60 * r[1]);
                errors[n++] = measured.distance(prediction) / (60 * r[1]);
                var expected = Replay.triple(r, 11);
                predictor.end((long) r[0], r[1], expected, 1. / 60);
                expected.zero();
            }
        }
        if (n != errors.length || !(p95(errors) < .0003 && p95(errors) < .25 * p95(raw)))
            throw new AssertionError("stale ridge forecast " + p95(errors));
        System.out.println("ridge forecast p95 " + p95(errors) + " versus " + p95(raw));
    }
}
