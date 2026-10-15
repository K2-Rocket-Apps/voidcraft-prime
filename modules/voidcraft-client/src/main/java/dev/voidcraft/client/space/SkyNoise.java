package dev.voidcraft.client.space;

import dev.voidcraft.model.content.ContentRandom;

/**
 * Smooth, seeded value noise for the sky's procedural pictures (ADR-0126): the galaxy backdrop and
 * the planets' faces.
 *
 * <p>Every lattice corner's value is a hash of its coordinates and a seed, so the same seed gives the
 * same picture on every client and nothing about it has to be sent. Evaluating on the unit sphere (or
 * on the surface of a cube) in three dimensions keeps a picture continuous across seams and faces.
 */
public final class SkyNoise {

    private SkyNoise() {
    }

    /**
     * @param seed which noise
     * @param x position
     * @param y position
     * @param z position
     * @return smooth noise in {@code [0, 1]}
     */
    public static double value(long seed, double x, double y, double z) {
        int x0 = (int) Math.floor(x);
        int y0 = (int) Math.floor(y);
        int z0 = (int) Math.floor(z);
        double fx = fade(x - x0);
        double fy = fade(y - y0);
        double fz = fade(z - z0);
        double c000 = corner(seed, x0, y0, z0);
        double c100 = corner(seed, x0 + 1, y0, z0);
        double c010 = corner(seed, x0, y0 + 1, z0);
        double c110 = corner(seed, x0 + 1, y0 + 1, z0);
        double c001 = corner(seed, x0, y0, z0 + 1);
        double c101 = corner(seed, x0 + 1, y0, z0 + 1);
        double c011 = corner(seed, x0, y0 + 1, z0 + 1);
        double c111 = corner(seed, x0 + 1, y0 + 1, z0 + 1);
        double x00 = lerp(c000, c100, fx);
        double x10 = lerp(c010, c110, fx);
        double x01 = lerp(c001, c101, fx);
        double x11 = lerp(c011, c111, fx);
        return lerp(lerp(x00, x10, fy), lerp(x01, x11, fy), fz);
    }

    /**
     * Fractal noise: {@code octaves} layers, each twice the frequency and half the weight of the last.
     *
     * @param seed which noise
     * @param x position
     * @param y position
     * @param z position
     * @param octaves how many layers, at least one
     * @return noise in {@code [0, 1]}
     */
    public static double fbm(long seed, double x, double y, double z, int octaves) {
        double sum = 0.0;
        double weight = 0.5;
        double total = 0.0;
        double frequency = 1.0;
        for (int octave = 0; octave < octaves; octave++) {
            sum += weight * value(seed + octave * 0x632BE59BD9B4E019L, x * frequency, y * frequency, z * frequency);
            total += weight;
            weight *= 0.5;
            frequency *= 2.03;
        }
        return sum / total;
    }

    private static double corner(long seed, int x, int y, int z) {
        long h = seed ^ (x * 0x9E3779B97F4A7C15L) ^ (y * 0xC2B2AE3D27D4EB4FL) ^ (z * 0x165667B19E3779F9L);
        return ContentRandom.unit(ContentRandom.mix(h));
    }

    private static double fade(double t) {
        return t * t * (3.0 - 2.0 * t);
    }

    private static double lerp(double a, double b, double t) {
        return a + (b - a) * t;
    }
}
