package dev.voidcraft.model.atmosphere;

import java.util.Objects;

/**
 * ADR-0034 D3's life-support behaviour: a bounded source and a bounded sink, never a setter.
 *
 * <p>Each species is driven toward its own target independently, and every direction is capped by a
 * per-tick capacity scaled by the fraction of demanded watts the power graph actually delivered.
 * Two consequences are the whole point of the design:
 *
 * <ul>
 *   <li>A unit with no delivered power moves nothing. Not "less"; nothing. That is what makes
 *       cutting a life-support conduit a real attack rather than a slower one.
 *   <li>A compartment venting faster than a unit's capacity keeps losing pressure with life support
 *       running flat out, because capacity is a rate and a breach is a rate, and this model does not
 *       let the machine win by construction.
 * </ul>
 *
 * <p>There is no oxygen sink. A room can be scrubbed of inert gas but not of oxygen, because
 * nothing in scope produces excess oxygen and a sink with no source is a mechanism that can only be
 * wrong. If a later issue adds one — a leaking tank, an oxygen candle — this is where it belongs.
 */
public final class LifeSupportMath {

    private LifeSupportMath() {
    }

    /**
     * What one compartment's units do this step.
     *
     * @param state the compartment and its contents
     * @param units operational units serving the compartment, positive
     * @param servedFraction the share of demanded watts actually delivered, in {@code [0, 1]}
     * @param stepTicks the step length in server ticks, finite and positive
     * @param tuning the capacity and target policy
     * @return the bounded source and sink amounts
     */
    public static LifeSupportEffect effect(
            CompartmentGasState state,
            int units,
            double servedFraction,
            double stepTicks,
            AtmosphereTuning tuning) {
        Objects.requireNonNull(state, "state");
        Objects.requireNonNull(tuning, "tuning");
        if (units <= 0) {
            throw new IllegalArgumentException("unit count must be positive, got " + units);
        }
        if (!Double.isFinite(servedFraction) || servedFraction < 0.0 || servedFraction > 1.0) {
            throw new IllegalArgumentException(
                    "served fraction must be in [0, 1], got " + servedFraction);
        }
        if (!Double.isFinite(stepTicks) || stepTicks <= 0.0) {
            throw new IllegalArgumentException("step must be finite and positive, got " + stepTicks);
        }
        if (servedFraction == 0.0) {
            return LifeSupportEffect.IDLE;
        }
        double capacity = units * servedFraction * stepTicks;
        Targets targets = Targets.of(state, tuning);
        CompartmentAtmosphere gas = state.gas();

        double oxygenAdded = Math.min(
                Math.max(0.0, targets.oxygen() - gas.oxygenMoles()),
                capacity * tuning.lifeSupportOxygenRate());
        double inertDeficit = targets.inert() - gas.inertMoles();
        double inertAdded = inertDeficit <= 0.0
                ? 0.0
                : Math.min(inertDeficit, capacity * tuning.lifeSupportInertRate());
        double inertScrubbed = inertDeficit >= 0.0
                ? 0.0
                : Math.min(-inertDeficit, capacity * tuning.lifeSupportScrubRate());
        return new LifeSupportEffect(oxygenAdded, inertAdded, inertScrubbed);
    }

    /**
     * Whether a unit serving this compartment would move any gas at all.
     *
     * <p>This is the demand gate: a compartment already at target gives its units nothing to do, so
     * they reserve no watts and an idle ship's life support is not a load on its reactor. It answers
     * the question at full capacity deliberately — whether there is work, not whether this tick's
     * allocation can pay for it.
     *
     * @param state the compartment and its contents
     * @param tuning the target policy
     * @return true when some species is away from its target
     */
    public static boolean wouldAct(CompartmentGasState state, AtmosphereTuning tuning) {
        Objects.requireNonNull(state, "state");
        Objects.requireNonNull(tuning, "tuning");
        Targets targets = Targets.of(state, tuning);
        return state.gas().oxygenMoles() < targets.oxygen()
                || state.gas().inertMoles() != targets.inert();
    }

    /** The nominal amount of each species this compartment's volume calls for. */
    private record Targets(double oxygen, double inert) {

        private static Targets of(CompartmentGasState state, AtmosphereTuning tuning) {
            double total = tuning.nominalMolesPerCell() * state.volumeCells();
            double oxygen = total * tuning.nominalOxygenFraction();
            return new Targets(oxygen, total - oxygen);
        }
    }
}
