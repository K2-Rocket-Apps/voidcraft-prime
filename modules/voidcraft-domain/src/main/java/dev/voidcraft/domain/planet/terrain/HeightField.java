package dev.voidcraft.domain.planet.terrain;

import dev.voidcraft.model.planet.CubeFace;

/**
 * Real heights on a body's six faces (ADR-0176 D3): metres above the body's reference surface, sampled at
 * normalised chart coordinates. Implementations are immutable and safe to read from several threads.
 */
public interface HeightField {

    /** @return the samples along one face edge */
    int faceSamples();

    /** @return the stored height (metres) at an integer sample; indices are clamped to the face */
    int sample(CubeFace face, int column, int row);

    /** @return the material class at an integer sample; indices are clamped to the face */
    int material(CubeFace face, int column, int row);

    /** A field that knows nothing: every height is the reference surface and every material the default. */
    HeightField FLAT = new HeightField() {
        @Override
        public int faceSamples() {
            return 1;
        }

        @Override
        public int sample(CubeFace face, int column, int row) {
            return 0;
        }

        @Override
        public int material(CubeFace face, int column, int row) {
            return 0;
        }
    };

    /**
     * Bicubic (Catmull-Rom) height at a chart point, in metres. Sample centres sit at {@code (k + 0.5) / N}, as the
     * tool writes them. Across a face edge the neighbouring samples are clamped to this face: the tool samples both
     * faces from the same source, so their edge values agree to within one source pixel.
     */
    default double heightAt(CubeFace face, double s, double t) {
        int n = faceSamples();
        double fx = (s + 1) * 0.5 * n - 0.5;
        double fy = (t + 1) * 0.5 * n - 0.5;
        int x1 = (int) Math.floor(fx);
        int y1 = (int) Math.floor(fy);
        double ax = fx - x1;
        double ay = fy - y1;
        double[] rows = new double[4];
        for (int j = 0; j < 4; j++) {
            int y = y1 - 1 + j;
            rows[j] = cubic(sample(face, x1 - 1, y), sample(face, x1, y), sample(face, x1 + 1, y),
                    sample(face, x1 + 2, y), ax);
        }
        return cubic(rows[0], rows[1], rows[2], rows[3], ay);
    }

    /** @return the material class of the nearest sample */
    default int materialAt(CubeFace face, double s, double t) {
        int n = faceSamples();
        return material(face, (int) Math.floor((s + 1) * 0.5 * n), (int) Math.floor((t + 1) * 0.5 * n));
    }

    private static double cubic(double p0, double p1, double p2, double p3, double x) {
        return p1 + 0.5 * x * (p2 - p0 + x * (2 * p0 - 5 * p1 + 4 * p2 - p3 + x * (3 * (p1 - p2) + p3 - p0)));
    }
}
