package dev.voidcraft.domain.atmosphere;

import dev.voidcraft.model.atmosphere.CompartmentConnection;
import dev.voidcraft.model.atmosphere.CompartmentId;
import dev.voidcraft.model.atmosphere.PressureInterlock;
import java.util.Objects;
import java.util.function.ToDoubleFunction;

/**
 * The one place an aperture's pressure differential is turned into a decision.
 *
 * <p>Two systems ask this question — the door path, which refuses to open, and the airlock cycle,
 * which equalises until the answer changes — and they have to agree exactly, because a cycle that
 * stopped pumping one pascal before the door would accept it is a lock that never opens. Sharing
 * the evaluation rather than the threshold is what makes that true by construction instead of by
 * two matching literals.
 *
 * <p>The exterior counts as one side at zero pascals. That is not an approximation of space, it is
 * what {@link dev.voidcraft.model.atmosphere.CompartmentAtmosphere#VACUUM} already means to the
 * flow solver, and using the same value here keeps "the interlock refused" and "gas would have
 * flowed" the same statement about the same aperture.
 */
public final class DoorInterlock {

    private DoorInterlock() {
    }

    /**
     * Decide whether one aperture may open, given a pressure for each of its endpoints.
     *
     * @param connection the aperture; its {@code vacuum} flag adds the exterior as a side at zero
     * @param pressureOf the pressure of one endpoint compartment, in pascals; a compartment the
     *     caller cannot price answers zero rather than throwing, which is the same answer a room
     *     that has been emptied gives
     * @param thresholdPascals the door rating
     * @param override whether a manual override is forcing this door
     * @return the decision, carrying the numbers that reached it
     */
    public static PressureInterlock evaluate(
            CompartmentConnection connection,
            ToDoubleFunction<CompartmentId> pressureOf,
            double thresholdPascals,
            boolean override) {
        return evaluate(connection, pressureOf, 0.0, thresholdPascals, override);
    }

    /**
     * As {@link #evaluate(CompartmentConnection, ToDoubleFunction, double, boolean)}, with the
     * exterior side at a given pressure instead of vacuum, for a ship landed in open air.
     *
     * @param exteriorPascals the pressure of the exterior side, used only when the aperture is
     *     vacuum-facing; zero is space
     */
    public static PressureInterlock evaluate(
            CompartmentConnection connection,
            ToDoubleFunction<CompartmentId> pressureOf,
            double exteriorPascals,
            double thresholdPascals,
            boolean override) {
        Objects.requireNonNull(connection, "connection");
        Objects.requireNonNull(pressureOf, "pressureOf");
        double exterior = Double.isFinite(exteriorPascals) && exteriorPascals > 0.0
                ? exteriorPascals
                : 0.0;
        double highest = connection.vacuum() ? exterior : Double.NEGATIVE_INFINITY;
        double lowest = connection.vacuum() ? exterior : Double.POSITIVE_INFINITY;
        for (CompartmentId endpoint : connection.endpoints()) {
            double pressure = pressureOf.applyAsDouble(endpoint);
            if (!Double.isFinite(pressure) || pressure < 0.0) {
                pressure = 0.0;
            }
            highest = Math.max(highest, pressure);
            lowest = Math.min(lowest, pressure);
        }
        if (!Double.isFinite(highest) || !Double.isFinite(lowest)) {
            // A published connection always has at least two sides, so this is unreachable through
            // the topology; it is here because this is a public boundary and a caller that hands in
            // a hand-built connection must get a report rather than an infinity.
            return PressureInterlock.notEvaluated();
        }
        return PressureInterlock.decide(highest, lowest, thresholdPascals, override);
    }
}
