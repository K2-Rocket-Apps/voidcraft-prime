package dev.voidcraft.domain.content.structure;

import dev.voidcraft.model.content.ContentRandom;

/**
 * Hash-lattice value noise, the same on every JVM: it uses {@link ContentRandom}'s finaliser and plain
 * {@code double} arithmetic only.
 */
final class Noise {

    private static final long X = 0x9E3779B97F4A7C15L;
    private static final long Y = 0xC2B2AE3D27D4EB4FL;
    private static final long Z = 0x165667B19E3779F9L;

    private Noise() {
    }

    /** One draw for one cell, in {@code [0, 1)}. */
    static double cell(long seed, int x, int y, int z) {
        return ContentRandom.unit(ContentRandom.mix(seed + x * X + y * Y + z * Z));
    }

    /**
     * Smooth noise in {@code [-1, 1]} at a point, interpolated between hashed lattice values.
     *
     * @param seed which noise
     * @param x the point's {@code x}, in lattice units
     * @param y the point's {@code y}
     * @param z the point's {@code z}
     * @return the value
     */
    static double value(long seed, double x, double y, double z) {
        int x0 = (int) Math.floor(x);
        int y0 = (int) Math.floor(y);
        int z0 = (int) Math.floor(z);
        double fx = smooth(x - x0);
        double fy = smooth(y - y0);
        double fz = smooth(z - z0);
        double c00 = lerp(lattice(seed, x0, y0, z0), lattice(seed, x0 + 1, y0, z0), fx);
        double c10 = lerp(lattice(seed, x0, y0 + 1, z0), lattice(seed, x0 + 1, y0 + 1, z0), fx);
        double c01 = lerp(lattice(seed, x0, y0, z0 + 1), lattice(seed, x0 + 1, y0, z0 + 1), fx);
        double c11 = lerp(lattice(seed, x0, y0 + 1, z0 + 1), lattice(seed, x0 + 1, y0 + 1, z0 + 1), fx);
        return lerp(lerp(c00, c10, fy), lerp(c01, c11, fy), fz);
    }

    private static double lattice(long seed, int x, int y, int z) {
        return cell(seed, x, y, z) * 2.0 - 1.0;
    }

    private static double smooth(double t) {
        return t * t * (3.0 - 2.0 * t);
    }

    private static double lerp(double a, double b, double t) {
        return a + (b - a) * t;
    }
}
