package dev.voidcraft.contract.atmosphere;

/**
 * One compartment's atmosphere as an entitled observer sees it.
 *
 * <p>Deliberately not the authoritative record. It carries pressure and oxygen as the numbers a
 * readout displays rather than the moles the solver conserves, because a client has no use for an
 * extensive quantity and every use for "is this room breathable". Nothing here names a cell, an
 * anchor, or a connection, so the projection cannot be assembled into a map of the interior.
 *
 * @param compartmentId the compartment's session identity
 * @param volumeCells its volume in cells
 * @param pressurePascals its pressure
 * @param oxygenFraction its breathable share, in {@code [0, 1]}
 * @param breached whether an open connection reaches vacuum
 * @param lifeSupportUnits operational life-support units serving it
 * @param lifeSupportStarved whether those units are getting less than they asked for
 */
public record CompartmentAtmosphereProjection(
        long compartmentId,
        int volumeCells,
        double pressurePascals,
        double oxygenFraction,
        boolean breached,
        int lifeSupportUnits,
        boolean lifeSupportStarved) {

    public CompartmentAtmosphereProjection {
        if (compartmentId <= 0L) {
            throw new IllegalArgumentException(
                    "compartment id must be positive, got " + compartmentId);
        }
        if (volumeCells <= 0) {
            throw new IllegalArgumentException("volume must be positive, got " + volumeCells);
        }
        if (!Double.isFinite(pressurePascals) || pressurePascals < 0.0) {
            throw new IllegalArgumentException(
                    "pressure must be finite and not negative, got " + pressurePascals);
        }
        if (!Double.isFinite(oxygenFraction) || oxygenFraction < 0.0 || oxygenFraction > 1.0) {
            throw new IllegalArgumentException(
                    "oxygen fraction must be in [0, 1], got " + oxygenFraction);
        }
        if (lifeSupportUnits < 0) {
            throw new IllegalArgumentException(
                    "unit count must not be negative, got " + lifeSupportUnits);
        }
    }
}
