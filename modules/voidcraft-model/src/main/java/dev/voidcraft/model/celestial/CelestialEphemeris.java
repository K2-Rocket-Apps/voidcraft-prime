package dev.voidcraft.model.celestial;

import java.util.Objects;

/**
 * Where an orbiting body is at a tick — a pure function, evaluated on demand (ADR-0025 D4).
 *
 * <p>Nothing here integrates, accumulates, or stores. Two servers, a save file reloaded a month
 * later, and a client that reconnects mid-orbit all produce the same metre, because the only
 * inputs are the parent's position, the integer elements, and the tick.
 *
 * <p><b>{@link StrictMath}, not {@link Math}.</b> {@code Math.sin} is permitted a 1&nbsp;ulp error
 * and may differ between JVMs and platforms; {@code StrictMath.sin} is defined to produce the
 * same bits everywhere. A one-ulp disagreement at 1e13&nbsp;m is about two millimetres — invisible
 * on its own, and exactly the sort of divergence that turns into "the client and the server put
 * the station in different places" once a checksum or an exact comparison is built on it. The
 * cost is a slower transcendental on a path that runs a bounded number of times per tick.
 */
public final class CelestialEphemeris {

    private static final double MILLIRADIANS_PER_RADIAN = 1000.0;

    private CelestialEphemeris() {
    }

    /**
     * The position of an orbiting body.
     *
     * @param parentPosition where the parent is at the same tick
     * @param orbit the body's elements
     * @param tick the server tick
     * @return the body's registry position
     * @throws IllegalArgumentException when the result would leave {@link CelestialPoint}'s bound;
     *     the registry refuses such an orbit at registration, so this is a backstop
     */
    public static CelestialPoint positionAt(
            CelestialPoint parentPosition, OrbitElements orbit, long tick) {
        Objects.requireNonNull(parentPosition, "parentPosition");
        Objects.requireNonNull(orbit, "orbit");

        long period = orbit.periodTicks();
        // floorMod, not %, so a negative tick — which a test fixture or a rewound world can
        // legitimately produce — lands in [0, period) instead of mirroring the orbit.
        long phase = Math.floorMod(tick + orbit.phaseTicksAtEpoch(), period);
        double angle = 2.0 * StrictMath.PI * ((double) phase / (double) period);

        double radius = (double) orbit.radiusMetres();
        double planarX = radius * StrictMath.cos(angle);
        double planarZ = radius * StrictMath.sin(angle);

        double inclination = orbit.inclinationMilliradians() / MILLIRADIANS_PER_RADIAN;
        double cosI = StrictMath.cos(inclination);
        double sinI = StrictMath.sin(inclination);
        // Tilt about the x axis. The in-plane point has no y component, so the two terms that
        // would carry one drop out rather than being written and multiplied by zero.
        double tiltedY = -planarZ * sinI;
        double tiltedZ = planarZ * cosI;

        double node = orbit.ascendingNodeMilliradians() / MILLIRADIANS_PER_RADIAN;
        double cosN = StrictMath.cos(node);
        double sinN = StrictMath.sin(node);
        double rotatedX = planarX * cosN + tiltedZ * sinN;
        double rotatedZ = -planarX * sinN + tiltedZ * cosN;

        return new CelestialPoint(
                Math.addExact(parentPosition.x(), roundHalfAwayFromZero(rotatedX)),
                Math.addExact(parentPosition.y(), roundHalfAwayFromZero(tiltedY)),
                Math.addExact(parentPosition.z(), roundHalfAwayFromZero(rotatedZ)));
    }

    /**
     * Round to the nearest metre, ties away from zero.
     *
     * <p>{@link Math#round} breaks ties towards positive infinity, which quantises {@code -0.5}
     * and {@code +0.5} to different distances from the origin. An orbit crosses zero on two axes
     * every revolution, so that asymmetry would be visible as a half-metre jitter at the
     * crossings.
     *
     * <p><b>Not {@code (long) (value + 0.5)}.</b> That is the defect {@link Math#round} itself was
     * fixed for in Java 7: {@code 0.49999999999999994 + 0.5} rounds up to exactly {@code 1.0}
     * under round-to-nearest-even, so the largest double below a half rounds to one. This applies
     * {@code Math.round} to the magnitude and restores the sign, which has neither problem. A
     * review found the earlier form; {@code CelestialGeometryTest.roundingIsSymmetric} pins it.
     *
     * @param value the value to round; must be finite
     * @return the nearest long, ties away from zero
     * @throws IllegalArgumentException when the value is not finite
     */
    static long roundHalfAwayFromZero(double value) {
        if (!Double.isFinite(value)) {
            throw new IllegalArgumentException("cannot round a non-finite value: " + value);
        }
        long magnitude = Math.round(Math.abs(value));
        return value < 0 ? -magnitude : magnitude;
    }
}
