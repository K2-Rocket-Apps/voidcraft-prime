package dev.voidcraft.model.atmosphere;

import java.util.Objects;

/**
 * One compartment's atmosphere as everything downstream of the solver reads it.
 *
 * <p>Pressure and oxygen fraction are derived here once, rather than being recomputed by every
 * inspector, projector, and readout from moles and a volume. The life-support figures are watts
 * because that is the unit the question "is this room being kept alive, and by what" is actually
 * asked in: a compartment with units that demanded and were served nothing is a room whose
 * machinery is present and starved, which reads very differently from a room with no machinery.
 *
 * @param id the compartment
 * @param volumeCells its volume in cells
 * @param pressurePascals its pressure
 * @param oxygenFraction its breathable share, in {@code [0, 1]}
 * @param breached whether an open connection reaches vacuum
 * @param lifeSupportUnits operational life-support units serving it
 * @param lifeSupportDemandWatts what those units asked for this tick
 * @param lifeSupportServedWatts what the power graph actually delivered
 */
public record CompartmentAtmosphereStatus(
        CompartmentId id,
        int volumeCells,
        double pressurePascals,
        double oxygenFraction,
        boolean breached,
        int lifeSupportUnits,
        int lifeSupportDemandWatts,
        int lifeSupportServedWatts) {

    public CompartmentAtmosphereStatus {
        Objects.requireNonNull(id, "id");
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
        if (lifeSupportDemandWatts < 0 || lifeSupportServedWatts < 0) {
            throw new IllegalArgumentException("watts must not be negative");
        }
        if (lifeSupportServedWatts > lifeSupportDemandWatts) {
            throw new IllegalArgumentException(
                    "served " + lifeSupportServedWatts + " exceeds demand "
                            + lifeSupportDemandWatts);
        }
    }

    /**
     * Build a status from a compartment's contents.
     *
     * @param id the compartment
     * @param state its volume and contents
     * @param breached whether an open connection reaches vacuum
     * @param units operational life-support units serving it
     * @param demandWatts what those units asked for
     * @param servedWatts what was delivered
     * @param tuning the gas policy pressure is derived with
     * @return the status
     */
    public static CompartmentAtmosphereStatus of(
            CompartmentId id,
            CompartmentGasState state,
            boolean breached,
            int units,
            int demandWatts,
            int servedWatts,
            AtmosphereTuning tuning) {
        Objects.requireNonNull(state, "state");
        return new CompartmentAtmosphereStatus(
                id,
                state.volumeCells(),
                state.pressurePascals(tuning),
                state.gas().oxygenFraction(),
                breached,
                units,
                demandWatts,
                servedWatts);
    }

    /** Whether life support is present but getting less than it asked for. */
    public boolean lifeSupportStarved() {
        return lifeSupportDemandWatts > 0 && lifeSupportServedWatts < lifeSupportDemandWatts;
    }
}
