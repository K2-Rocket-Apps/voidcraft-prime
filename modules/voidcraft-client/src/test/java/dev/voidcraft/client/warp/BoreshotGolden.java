package dev.voidcraft.client.warp;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * One frame of the Boreshot prototype as its own JavaScript computed it. The files are written by
 * {@code node verification/warp-visuals/boreshot/golden.mjs}; an output that is zero is not in them.
 */
record BoreshotGolden(String name, String[] in, Map<String, double[]> out) {

    static List<BoreshotGolden> read(String file) throws IOException {
        Path at = Path.of("").toAbsolutePath();
        while (at != null && !Files.exists(at.resolve("settings.gradle"))) {
            at = at.getParent();
        }
        assertTrue(at != null, "the repository root is above the working directory");
        List<BoreshotGolden> frames = new ArrayList<>();
        for (String line : Files.readAllLines(at.resolve("verification/warp-visuals/boreshot").resolve(file))) {
            if (!line.startsWith("in ")) {
                continue;
            }
            int bar = line.indexOf(" | ");
            Map<String, double[]> out = new HashMap<>();
            for (String pair : line.substring(bar + 3).split(" ")) {
                int equals = pair.indexOf('=');
                String[] parts = pair.substring(equals + 1).split(",");
                double[] values = new double[parts.length];
                for (int i = 0; i < parts.length; i++) {
                    values[i] = Double.parseDouble(parts[i]);
                }
                out.put(pair.substring(0, equals), values);
            }
            frames.add(new BoreshotGolden(line.substring(3, bar), line.substring(3, bar).split(" "), out));
        }
        return frames;
    }

    double number(int input) {
        return Double.parseDouble(in[input]);
    }

    boolean flag(int input) {
        return in[input].equals("1");
    }

    /** The port's values for one output against the JavaScript's, to a part in a hundred thousand. */
    void check(String key, double... actual) {
        double[] expected = out.getOrDefault(key, new double[actual.length]);
        assertEquals(expected.length, actual.length, name + ": how many numbers " + key + " has");
        for (int i = 0; i < actual.length; i++) {
            double tolerance = 1e-6 + 1e-5 * Math.abs(expected[i]);
            assertEquals(expected[i], actual[i], tolerance, name + ": " + key + "[" + i + "]");
        }
    }

    void check(String key, float[] actual) {
        double[] wide = new double[actual.length];
        for (int i = 0; i < actual.length; i++) {
            wide[i] = actual[i];
        }
        check(key, wide);
    }
}
