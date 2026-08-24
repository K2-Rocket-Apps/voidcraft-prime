package dev.voidcraft.model.atmosphere;

import java.util.Objects;

/**
 * One compartment as the flow solver sees it: how much space it encloses and what is in it.
 *
 * <p>Volume comes from {@link CompartmentAggregates#volumeCells()}, which the topology engines
 * maintain, so a flow step reads compartments and connections and never iterates members — the
 * whole point of ADR-0032 D6.
 *
 * @param volumeCells the compartment's volume in cells, positive; one cell is one cubic metre
 * @param gas what the compartment currently holds
 */
public record CompartmentGasState(int volumeCells, CompartmentAtmosphere gas) {

    public CompartmentGasState {
        Objects.requireNonNull(gas, "gas");
        if (volumeCells <= 0) {
            throw new IllegalArgumentException("volume must be positive, got " + volumeCells);
        }
    }

    /**
     * This compartment's pressure.
     *
     * @param tuning the gas constant and temperature
     * @return pressure in pascals
     */
    public double pressurePascals(AtmosphereTuning tuning) {
        return gas.pressurePascals(volumeCells, tuning);
    }

    /**
     * This compartment holding different gas.
     *
     * @param next the new contents
     * @return the updated state
     */
    public CompartmentGasState withGas(CompartmentAtmosphere next) {
        return gas.equals(Objects.requireNonNull(next, "next"))
                ? this
                : new CompartmentGasState(volumeCells, next);
    }
}
