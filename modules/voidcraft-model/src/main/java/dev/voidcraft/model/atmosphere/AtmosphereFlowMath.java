package dev.voidcraft.model.atmosphere;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * ADR-0034 D2's bounded flow step: one explicit update whose damping makes it unconditionally
 * stable, non-negative, and free of overshoot at any aperture, any volume, and any step size.
 *
 * <p>The step is pure and Jacobi-style — every transfer is computed from the state at the start of
 * the step and applied at the end — and connections are applied in canonical id order. Both halves
 * are needed for an authoritative simulation to be reproducible across hosts: Jacobi ordering
 * removes the dependence on which compartment is visited first, and the sort removes the dependence
 * on the caller's iteration order, which is not the same thing and was the one that actually bit.
 *
 * <h2>Why the damping factor is there</h2>
 *
 * <p>An undamped explicit step {@code q = C · dt · ΔP} is only stable while the exchange it applies
 * is small relative to what the compartment holds. Give a one-cubic-metre room a large enough
 * aperture, or step it far enough, and it overshoots equilibrium, then overshoots back further, and
 * the pressure oscillates away to infinity — and on the first half-swing it has already gone
 * negative, which in this model means a room with less than no air in it.
 *
 * <p>So each compartment's total per-step exchange share is bounded:
 *
 * <pre>
 *   S_k = (R · T · dt / V_k) · Σ_j C_kj          scale_k = min(1, θ / S_k)
 * </pre>
 *
 * <p>and each connection is damped by the smaller {@code scale} of the sides it joins, which can
 * only lower every row's sum. With {@code S_k ≤ θ ≤ 1} the update reads
 * {@code P_k' = (1 − S_k) · P_k + S_k · P̄}: a convex combination of the compartment's own pressure
 * and the conductance-weighted mean of its neighbours'. A convex combination cannot leave the
 * interval its inputs span, so no pressure ever exceeds the largest in the system or falls below
 * the smallest — and the smallest is bounded below by vacuum's zero. Non-negativity, the absence of
 * oscillation, and the bound on gross outflow are all that one statement.
 *
 * <p>{@code S_k} is summed over exactly the connections the caller hands in, which for a live ship
 * is the awake subset rather than all of a compartment's apertures. The proof needs the sum over
 * the connections <em>actually applied</em>, and those are the ones here, so the subset makes the
 * bound tight rather than conservative. It also means a compartment's damping factor depends on
 * which of its connections are awake, and that dependence is observable only where damping actually
 * engages ΓÇö which {@code scale_k} does only once {@code ╬ú C > ╬╕┬╖V/(R┬╖T┬╖dt)}. A compartment cannot
 * have more aperture cells than boundary faces, and faces grow as the square while volume grows as
 * the cube, so at the default tuning the <em>only</em> room that reaches it is a one-cubic-metre
 * closet with an open door on all six faces. Everything larger runs undamped, and
 * {@code AtmosphereFlowMathTest} pins the boundary in both directions so that a later conductance
 * rebalance which moves it fails there rather than quietly changing what this rule means.
 *
 * <p>An earlier draft of ADR-0034 D2 claimed the sum covered every conducting connection; the
 * implementation is the better of the two and the record was corrected to match it.
 *
 * <h2>Why sides rather than pairs</h2>
 *
 * <p>A connector cluster may touch more than two compartments — a vent shaft between three rooms is
 * one cluster — so an {@code m}-sided connection is decomposed into its {@code m(m−1)/2} side pairs,
 * each carrying {@code C/(m−1)}. Every side still sees a total conductance of {@code C}, the
 * two-sided case is arithmetically unchanged, and because each pair is applied symmetrically the
 * decomposition cannot leak. A star through a virtual junction was rejected: it only conserves when
 * every side's damping is equal, which is exactly what this scheme does not guarantee.
 */
public final class AtmosphereFlowMath {

    private AtmosphereFlowMath() {
    }

    /**
     * Advance one ship's compartments by one bounded step.
     *
     * @param compartments the compartments to solve, by id
     * @param connections the ship's published connections; closed ones and ones naming a
     *     compartment the caller did not supply conduct nothing
     * @param stepTicks the step length in server ticks, finite and positive
     * @param tuning the gas and conductance policy
     * @return the changed compartments, the vacuum loss, and the step's work metrics
     */
    public static AtmosphereFlowResult step(
            Map<CompartmentId, CompartmentGasState> compartments,
            Collection<CompartmentConnection> connections,
            double stepTicks,
            AtmosphereTuning tuning) {
        return step(compartments, connections, stepTicks, tuning, 0.0);
    }

    /**
     * As {@link #step(Map, Collection, double, AtmosphereTuning)}, with the exterior at a given
     * pressure instead of vacuum, for a ship landed in open air.
     *
     * <p>A room above the exterior vents down toward it and the excess is the step's {@code
     * vacuumLoss}, so the conservation ledger is unchanged. Nothing flows <em>in</em>: that would
     * create gas the ledger has no term for, and a room below ambient is refilled by the ship's own
     * life support and airlock pumps rather than by the sky. A room at or under ambient is
     * therefore left alone, which is what stops an open door in breathable air draining the ship.
     *
     * @param exteriorPascals the exterior pressure; zero (or not finite, or negative) is vacuum
     */
    public static AtmosphereFlowResult step(
            Map<CompartmentId, CompartmentGasState> compartments,
            Collection<CompartmentConnection> connections,
            double stepTicks,
            AtmosphereTuning tuning,
            double exteriorPascals) {
        Objects.requireNonNull(compartments, "compartments");
        Objects.requireNonNull(connections, "connections");
        Objects.requireNonNull(tuning, "tuning");
        if (!Double.isFinite(stepTicks) || stepTicks <= 0.0) {
            throw new IllegalArgumentException(
                    "step must be finite and positive, got " + stepTicks);
        }
        if (compartments.isEmpty() || connections.isEmpty()) {
            return AtmosphereFlowResult.idle();
        }

        Map<CompartmentId, Double> pressure = new HashMap<>(compartments.size() * 2);
        for (Map.Entry<CompartmentId, CompartmentGasState> entry : compartments.entrySet()) {
            pressure.put(entry.getKey(), entry.getValue().pressurePascals(tuning));
        }

        List<Conducting> conducting = new ArrayList<>();
        for (CompartmentConnection connection : connections) {
            Conducting resolved = resolve(connection, compartments, tuning);
            if (resolved != null) {
                conducting.add(resolved);
            }
        }
        if (conducting.isEmpty()) {
            return AtmosphereFlowResult.idle();
        }
        // Canonical order, so every subsequent floating-point accumulation ΓÇö the conductance row
        // sums below as much as the transfers themselves ΓÇö is a function of WHICH connections are
        // conducting and never of the order the caller happened to iterate them in. Addition is not
        // associative, so without this two servers that reached the same state by different routes,
        // and therefore hold their awake sets in different insertion orders, diverge by an ulp per
        // tick and then compound. An independent reviewer measured a worst-case per-compartment
        // gap of 5.8e-11 Pa over 20,000 ticks before this sort existed.
        conducting.sort(Comparator.comparingLong(entry -> entry.id().value()));

        Map<CompartmentId, Double> conductanceSum = new HashMap<>(compartments.size() * 2);
        for (Conducting resolved : conducting) {
            for (CompartmentId side : resolved.sides()) {
                conductanceSum.merge(side, resolved.conductance(), Double::sum);
            }
        }

        Map<CompartmentId, Double> damping = new HashMap<>(conductanceSum.size() * 2);
        double molarPressure = tuning.molarPressurePerCubicMetre();
        for (Map.Entry<CompartmentId, Double> entry : conductanceSum.entrySet()) {
            double exchangeShare = molarPressure * stepTicks * entry.getValue()
                    / compartments.get(entry.getKey()).volumeCells();
            damping.put(
                    entry.getKey(),
                    exchangeShare <= tuning.stabilityFactor()
                            ? 1.0
                            : tuning.stabilityFactor() / exchangeShare);
        }

        double exterior = Double.isFinite(exteriorPascals) && exteriorPascals > 0.0
                ? exteriorPascals
                : 0.0;
        Transfers transfers = new Transfers(compartments, exterior);
        int active = 0;
        for (Conducting connection : conducting) {
            if (transfers.apply(connection, pressure, damping, stepTicks, tuning)) {
                active++;
            }
        }
        return transfers.toResult(compartments, tuning, active);
    }

    /**
     * Reduce one published connection to the sides that can actually conduct.
     *
     * @return the conducting form, or {@code null} when this connection moves nothing
     */
    private static Conducting resolve(
            CompartmentConnection connection,
            Map<CompartmentId, CompartmentGasState> compartments,
            AtmosphereTuning tuning) {
        Objects.requireNonNull(connection, "connection");
        if (!connection.open()) {
            return null;
        }
        double conductance = tuning.conductancePerCell(connection.kind()) * connection.areaCells();
        if (conductance <= 0.0) {
            return null;
        }
        List<CompartmentId> sides = new ArrayList<>(connection.endpoints().size());
        for (CompartmentId endpoint : connection.endpoints()) {
            // An endpoint the caller did not supply is a compartment this solve knows nothing
            // about — a ship whose topology moved on, or a caller solving a subset. Dropping it is
            // the honest reading: gas cannot flow into a room whose volume and contents are
            // unknown, and inventing one would be worse than conducting nothing.
            if (compartments.containsKey(endpoint)) {
                sides.add(endpoint);
            }
        }
        int sideCount = sides.size() + (connection.vacuum() ? 1 : 0);
        if (sideCount < 2) {
            return null;
        }
        return new Conducting(
                connection.id(), sides, connection.vacuum(), conductance, sideCount);
    }

    /** One connection reduced to the sides this solve can actually move gas between. */
    private record Conducting(
            ConnectionId id,
            List<CompartmentId> sides,
            boolean vacuum,
            double conductance,
            int sideCount) {

        /** The conductance of one side pair: every side still totals {@link #conductance()}. */
        double pairConductance() {
            return conductance / (sideCount - 1);
        }
    }

    /** Per-species deltas accumulated across every pair before anything is applied. */
    private static final class Transfers {

        private final Map<CompartmentId, CompartmentGasState> startingState;
        private final Map<CompartmentId, double[]> deltas;
        private final Map<CompartmentId, Double> outflow = new HashMap<>();
        private final double exterior;
        private double vacuumOxygen;
        private double vacuumInert;

        private Transfers(Map<CompartmentId, CompartmentGasState> compartments, double exterior) {
            this.exterior = exterior;
            this.startingState = compartments;
            deltas = new LinkedHashMap<>(compartments.size() * 2);
            for (CompartmentId id : compartments.keySet()) {
                deltas.put(id, new double[2]);
            }
        }

        /**
         * Apply every side pair of one connection.
         *
         * @return true when at least one pair was awake and moved gas
         */
        private boolean apply(
                Conducting connection,
                Map<CompartmentId, Double> pressure,
                Map<CompartmentId, Double> damping,
                double stepTicks,
                AtmosphereTuning tuning) {
            double pairConductance = connection.pairConductance();
            boolean moved = false;
            List<CompartmentId> sides = connection.sides();
            for (int i = 0; i < sides.size(); i++) {
                for (int j = i + 1; j < sides.size(); j++) {
                    moved |= transfer(
                            sides.get(i), sides.get(j), pairConductance, pressure, damping,
                            stepTicks, tuning);
                }
                if (connection.vacuum()) {
                    moved |= vent(
                            sides.get(i), pairConductance, pressure, damping, stepTicks, tuning);
                }
            }
            return moved;
        }

        private boolean transfer(
                CompartmentId left,
                CompartmentId right,
                double pairConductance,
                Map<CompartmentId, Double> pressure,
                Map<CompartmentId, Double> damping,
                double stepTicks,
                AtmosphereTuning tuning) {
            double difference = pressure.get(left) - pressure.get(right);
            if (Math.abs(difference) <= tuning.equilibriumPressurePascals()) {
                return false;
            }
            CompartmentId from = difference > 0.0 ? left : right;
            CompartmentId to = difference > 0.0 ? right : left;
            double damped = Math.min(damping.get(left), damping.get(right));
            double moles = damped * pairConductance * stepTicks * Math.abs(difference);
            double[] moved = take(from, moles);
            if (moved == null) {
                return false;
            }
            double[] target = deltas.get(to);
            target[0] += moved[0];
            target[1] += moved[1];
            return true;
        }

        private boolean vent(
                CompartmentId room,
                double pairConductance,
                Map<CompartmentId, Double> pressure,
                Map<CompartmentId, Double> damping,
                double stepTicks,
                AtmosphereTuning tuning) {
            // The exterior is vacuum unless the caller gave it a pressure, so the difference is the
            // room's pressure above that and it can never be negative: nothing ever flows in.
            double difference = pressure.get(room) - exterior;
            if (difference <= tuning.equilibriumPressurePascals()) {
                return false;
            }
            double moles = damping.get(room) * pairConductance * stepTicks * difference;
            double[] moved = take(room, moles);
            if (moved == null) {
                return false;
            }
            vacuumOxygen += moved[0];
            vacuumInert += moved[1];
            return true;
        }

        /**
         * Remove an amount at a compartment's start-of-step composition.
         *
         * <p>The running outflow clamp is defensive rather than load-bearing: ADR-0034 D2's bound
         * already puts a compartment's gross outflow at no more than {@code θ · n}. It is here so
         * that a future tuning mistake — a stability factor above one, a conductance table edited
         * without re-reading the proof — degrades into gas that stops moving rather than into a
         * negative amount that every downstream conservation assertion then has to catch.
         *
         * @return the oxygen and inert amounts actually removed, or {@code null} when there was
         *     nothing left to move
         */
        private double[] take(CompartmentId from, double moles) {
            CompartmentAtmosphere gas = startingState.get(from).gas();
            double available = gas.totalMoles() - outflow.getOrDefault(from, 0.0);
            double taken = Math.min(moles, available);
            if (taken <= 0.0) {
                return null;
            }
            outflow.merge(from, taken, Double::sum);
            double oxygen = taken * gas.oxygenFraction();
            double inert = taken - oxygen;
            double[] source = deltas.get(from);
            source[0] -= oxygen;
            source[1] -= inert;
            return new double[] {oxygen, inert};
        }

        private AtmosphereFlowResult toResult(
                Map<CompartmentId, CompartmentGasState> compartments,
                AtmosphereTuning tuning,
                int activeConnections) {
            Map<CompartmentId, CompartmentAtmosphere> next = new LinkedHashMap<>();
            double maxChange = 0.0;
            for (Map.Entry<CompartmentId, double[]> entry : deltas.entrySet()) {
                double[] delta = entry.getValue();
                if (delta[0] == 0.0 && delta[1] == 0.0) {
                    continue;
                }
                CompartmentGasState state = compartments.get(entry.getKey());
                CompartmentAtmosphere before = state.gas();
                // Rounding can leave an amount at a few ulps below zero even though the analytic
                // bound says it cannot; clamping there is the difference between "no gas" and a
                // constructor refusal on a value of -1e-18.
                CompartmentAtmosphere after = new CompartmentAtmosphere(
                        Math.max(0.0, before.oxygenMoles() + delta[0]),
                        Math.max(0.0, before.inertMoles() + delta[1]));
                if (after.equals(before)) {
                    continue;
                }
                next.put(entry.getKey(), after);
                maxChange = Math.max(
                        maxChange,
                        Math.abs(after.pressurePascals(state.volumeCells(), tuning)
                                - before.pressurePascals(state.volumeCells(), tuning)));
            }
            return new AtmosphereFlowResult(
                    next,
                    new CompartmentAtmosphere(vacuumOxygen, vacuumInert),
                    maxChange,
                    activeConnections);
        }
    }
}
