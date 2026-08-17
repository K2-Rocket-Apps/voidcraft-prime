package dev.voidcraft.model.celestial;

import java.util.Objects;

/**
 * A circular orbit expressed entirely in integers (ADR-0025 D4).
 *
 * <p><b>Why circular, and why integers.</b> A body's position must be a pure function of the tick
 * so that no celestial simulation runs, nothing accumulates, a reconnecting client agrees with
 * the server without being told, and a save file needs no state beyond the elements. Integer
 * elements make the function's inputs exact; {@link CelestialEphemeris} makes its arithmetic
 * reproducible. Eccentric orbits would still be a pure function, and a later record may add them
 * — the reason to start circular is that it needs no root-finding, so one evaluation is a fixed
 * handful of operations.
 *
 * <p>Angles are milliradians because degrees do not divide the circle exactly in binary either,
 * and a milliradian is finer than any angular size a projection resolves.
 *
 * @param parent the body this one orbits; must be in the same system
 * @param radiusMetres the orbital radius in metres; positive and at most {@link #MAX_RADIUS_METRES}
 * @param periodTicks how many server ticks one revolution takes; positive
 * @param phaseTicksAtEpoch where in the period tick zero sits; in {@code [0, periodTicks)}
 * @param inclinationMilliradians tilt of the orbital plane from the registry plane, in
 *     {@code [0, 3142]} — zero to pi
 * @param ascendingNodeMilliradians rotation of the tilted plane about the registry y axis, in
 *     {@code [0, 6283]} — zero to two pi
 */
public record OrbitElements(
        CelestialKey parent,
        long radiusMetres,
        long periodTicks,
        long phaseTicksAtEpoch,
        int inclinationMilliradians,
        int ascendingNodeMilliradians) {

    /**
     * The largest orbital radius, in metres — about 1.06 light-years.
     *
     * <p>Bounded so that a parent inside {@link CelestialPoint#MAX_METRES} plus a radius still
     * has room, and so that no orbit can silently become interstellar.
     */
    public static final long MAX_RADIUS_METRES = 10_000_000_000_000_000L;

    /** Half a turn in milliradians, rounded down. Inclination's upper bound. */
    public static final int HALF_TURN_MILLIRADIANS = 3142;

    /** A full turn in milliradians, rounded down. The ascending node's upper bound. */
    public static final int FULL_TURN_MILLIRADIANS = 6283;

    public OrbitElements {
        Objects.requireNonNull(parent, "parent");
        if (radiusMetres <= 0 || radiusMetres > MAX_RADIUS_METRES) {
            throw new IllegalArgumentException(
                    "radiusMetres must be in [1, " + MAX_RADIUS_METRES + "], got " + radiusMetres);
        }
        if (periodTicks <= 0) {
            throw new IllegalArgumentException(
                    "periodTicks must be positive, got " + periodTicks);
        }
        if (phaseTicksAtEpoch < 0 || phaseTicksAtEpoch >= periodTicks) {
            throw new IllegalArgumentException(
                    "phaseTicksAtEpoch must be in [0, " + periodTicks + "), got "
                            + phaseTicksAtEpoch);
        }
        if (inclinationMilliradians < 0 || inclinationMilliradians > HALF_TURN_MILLIRADIANS) {
            throw new IllegalArgumentException(
                    "inclinationMilliradians must be in [0, " + HALF_TURN_MILLIRADIANS + "], got "
                            + inclinationMilliradians);
        }
        if (ascendingNodeMilliradians < 0
                || ascendingNodeMilliradians > FULL_TURN_MILLIRADIANS) {
            throw new IllegalArgumentException(
                    "ascendingNodeMilliradians must be in [0, " + FULL_TURN_MILLIRADIANS
                            + "], got " + ascendingNodeMilliradians);
        }
    }

    /**
     * A flat, un-rotated orbit — the common case for a first system.
     *
     * @param parent the body being orbited
     * @param radiusMetres the orbital radius in metres
     * @param periodTicks the revolution period in ticks
     * @param phaseTicksAtEpoch the phase at tick zero
     * @return the elements
     */
    public static OrbitElements flat(
            CelestialKey parent, long radiusMetres, long periodTicks, long phaseTicksAtEpoch) {
        return new OrbitElements(parent, radiusMetres, periodTicks, phaseTicksAtEpoch, 0, 0);
    }
}
