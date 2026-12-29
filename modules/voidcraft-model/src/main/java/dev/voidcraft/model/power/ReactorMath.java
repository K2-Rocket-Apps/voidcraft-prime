package dev.voidcraft.model.power;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Pure Issue #17 reactor math: bounded ramping, the exact heat identity, coolant dynamics,
 * protective transitions, and the deterministic merit-order fill.
 *
 * <p>Every function is a total deterministic map from explicit inputs; the same inputs always
 * produce the same outputs, no randomness and no wall clock. Thresholds and rates come from a
 * {@link ReactorProfile}, never a literal, so balance and architecture stay separate
 * (ADR-0017 D3).
 */
public final class ReactorMath {

    private ReactorMath() {
    }

    /**
     * Advances one reactor by one tick.
     *
     * @param state the state at the start of the tick
     * @param profile the reactor's tuning profile
     * @param declaredCapacityWatts the node's declared capacity
     * @param utilizedWatts watts of this reactor's output the allocation actually used
     * @param flushRequested whether an admitted coolant-flush command targets this tick
     * @return the successor state and every derived flow
     */
    public static ReactorTick tick(
            ReactorState state,
            ReactorProfile profile,
            int declaredCapacityWatts,
            int utilizedWatts,
            boolean flushRequested) {
        return tick(state, profile, declaredCapacityWatts, utilizedWatts, flushRequested, 0);
    }

    /**
     * Advances one reactor by one tick, adding heat that arrived from outside the reactor.
     *
     * <p>The external term is part of {@code heatIn}, so the conservation identity still holds
     * and the existing cooling loop, coolant boil, and auto-scram reject it. Zero is the
     * five-argument path.
     *
     * @param state the state at the start of the tick
     * @param profile the reactor's tuning profile
     * @param declaredCapacityWatts the node's declared capacity
     * @param utilizedWatts watts of this reactor's output the allocation actually used
     * @param flushRequested whether an admitted coolant-flush command targets this tick
     * @param ambientHeat heat the hull delivered this tick; not negative
     * @return the successor state and every derived flow
     */
    public static ReactorTick tick(
            ReactorState state,
            ReactorProfile profile,
            int declaredCapacityWatts,
            int utilizedWatts,
            boolean flushRequested,
            int ambientHeat) {
        Objects.requireNonNull(state, "state");
        Objects.requireNonNull(profile, "profile");
        if (declaredCapacityWatts < 0) {
            throw new IllegalArgumentException(
                    "declared capacity must not be negative, got " + declaredCapacityWatts);
        }
        if (utilizedWatts < 0) {
            throw new IllegalArgumentException(
                    "utilized watts must not be negative, got " + utilizedWatts);
        }
        if (ambientHeat < 0) {
            throw new IllegalArgumentException("ambient heat must not be negative, got " + ambientHeat);
        }

        int requested = requestedWatts(state, profile, declaredCapacityWatts, utilizedWatts);
        ReactorMode mode = state.mode();
        int ceiling = state.ceilingWatts();
        int restartRemaining = state.restartTicksRemaining();
        if (mode == ReactorMode.RUNNING || mode == ReactorMode.SHUTTING_DOWN) {
            ceiling = rampToward(ceiling, requested, profile);
        } else {
            ceiling = 0;
        }
        if (mode == ReactorMode.SHUTTING_DOWN && ceiling == 0) {
            mode = ReactorMode.SHUTDOWN;
        }
        if (mode == ReactorMode.RESTARTING) {
            restartRemaining--;
            if (restartRemaining <= 0) {
                restartRemaining = 0;
                mode = ReactorMode.RUNNING;
            }
        }

        // Long products: a silent int wrap would corrupt the heat stock while the identity
        // still "held" against the corrupted term. toIntExact keeps the addExact posture.
        int heatIn = Math.toIntExact(
                (long) utilizedWatts * profile.heatPerHundredWatts() / 100);
        if (state.mode() == ReactorMode.RUNNING || state.mode() == ReactorMode.SHUTTING_DOWN) {
            heatIn = Math.addExact(heatIn, profile.idleHeatPerTick());
        }
        heatIn = Math.addExact(heatIn, state.decayHeatPerTick());
        heatIn = Math.addExact(heatIn, ambientHeat);
        int removalCapacity = removalCapacity(state, profile);
        int pool = Math.addExact(state.heat(), heatIn);
        int removed = Math.min(pool, removalCapacity);
        boolean flushApplied = flushRequested && state.coolant() >= profile.flushCoolantCost();
        int flushed = flushApplied
                ? Math.min(pool - removed, profile.flushHeatRemoval())
                : 0;
        int nextHeat = pool - removed - flushed;

        int coolant = state.coolant();
        if (flushApplied) {
            coolant -= profile.flushCoolantCost();
        }
        if (nextHeat >= profile.warningHeat()) {
            coolant -= profile.coolantBoilPerTickAboveWarning();
        }
        coolant += profile.coolantRegenPerTick();
        coolant = Math.max(0, Math.min(coolant, profile.coolantMax()));

        int decay = Math.max(0, state.decayHeatPerTick() - profile.decayHeatDeclinePerTick());
        boolean autoScrammed = false;
        if (profile.autoScramEnabled()
                && nextHeat >= profile.criticalHeat()
                && (mode == ReactorMode.RUNNING || mode == ReactorMode.SHUTTING_DOWN)) {
            autoScrammed = true;
            decay = Math.max(decay, bankedDecayHeat(ceiling, profile));
            mode = ReactorMode.SCRAMMED;
            ceiling = 0;
            restartRemaining = 0;
        }

        ReactorState next = new ReactorState(
                mode, ceiling, state.targetWatts(), nextHeat, coolant,
                state.coolingDamagePermille(), decay, restartRemaining);
        ThermalAlarmLevel level = alarmLevel(nextHeat, profile);
        return new ReactorTick(
                next, requested, heatIn, removed, flushed, flushApplied, autoScrammed,
                level, alarmCause(next, level, profile));
    }

    /**
     * Emergency shutdown: output to zero at once, decay heat banked from the lost ceiling.
     *
     * @param state the state to scram
     * @param profile the reactor's tuning profile
     * @return the scrammed state
     */
    public static ReactorState scram(ReactorState state, ReactorProfile profile) {
        Objects.requireNonNull(state, "state");
        Objects.requireNonNull(profile, "profile");
        int decay = Math.max(
                state.decayHeatPerTick(),
                bankedDecayHeat(state.ceilingWatts(), profile));
        return new ReactorState(
                ReactorMode.SCRAMMED, 0, state.targetWatts(), state.heat(), state.coolant(),
                state.coolingDamagePermille(), decay, 0);
    }

    /**
     * Orderly shutdown: the ceiling ramps to zero before the reactor parks.
     *
     * @param state the running state
     * @return the state ramping down, or the input when it is not running
     */
    public static ReactorState shutdown(ReactorState state) {
        Objects.requireNonNull(state, "state");
        if (state.mode() != ReactorMode.RUNNING) {
            return state;
        }
        return state.withMode(ReactorMode.SHUTTING_DOWN);
    }

    /**
     * Whether a restart command must be refused for thermal or mode reasons.
     *
     * @param state the state to restart
     * @param profile the reactor's tuning profile
     * @return true when the reactor is not parked or is still at or above warning heat
     */
    public static boolean restartBlocked(ReactorState state, ReactorProfile profile) {
        Objects.requireNonNull(state, "state");
        Objects.requireNonNull(profile, "profile");
        if (state.mode() != ReactorMode.SHUTDOWN && state.mode() != ReactorMode.SCRAMMED) {
            return true;
        }
        return state.heat() >= profile.warningHeat();
    }

    /**
     * Begins the restart sequence. Callers check {@link #restartBlocked} first.
     *
     * @param state a parked, cool state
     * @param profile the reactor's tuning profile
     * @return the restarting state
     */
    public static ReactorState restart(ReactorState state, ReactorProfile profile) {
        Objects.requireNonNull(state, "state");
        Objects.requireNonNull(profile, "profile");
        if (restartBlocked(state, profile)) {
            throw new IllegalStateException("restart is blocked for " + state);
        }
        return new ReactorState(
                ReactorMode.RESTARTING, 0, state.targetWatts(), state.heat(), state.coolant(),
                state.coolingDamagePermille(), state.decayHeatPerTick(), profile.restartTicks());
    }

    /**
     * The alarm level of a heat stock against a profile's thresholds.
     *
     * @param heat the stored heat
     * @param profile the reactor's tuning profile
     * @return the severity
     */
    public static ThermalAlarmLevel alarmLevel(int heat, ReactorProfile profile) {
        Objects.requireNonNull(profile, "profile");
        if (heat >= profile.damageHeat()) {
            return ThermalAlarmLevel.DAMAGING;
        }
        if (heat >= profile.criticalHeat()) {
            return ThermalAlarmLevel.CRITICAL;
        }
        if (heat >= profile.warningHeat()) {
            return ThermalAlarmLevel.WARNING;
        }
        return ThermalAlarmLevel.NOMINAL;
    }

    /**
     * The dominant alarm cause, first match in {@link ReactorAlarmCause} precedence order.
     *
     * @param state the state to describe
     * @param level the state's alarm level
     * @param profile the reactor's tuning profile
     * @return the cause
     */
    public static ReactorAlarmCause alarmCause(
            ReactorState state, ThermalAlarmLevel level, ReactorProfile profile) {
        Objects.requireNonNull(state, "state");
        Objects.requireNonNull(level, "level");
        Objects.requireNonNull(profile, "profile");
        if (level == ThermalAlarmLevel.DAMAGING) {
            return ReactorAlarmCause.THERMAL_DAMAGE;
        }
        if (level == ThermalAlarmLevel.CRITICAL) {
            return ReactorAlarmCause.THERMAL_CRITICAL;
        }
        if (level == ThermalAlarmLevel.WARNING) {
            return ReactorAlarmCause.THERMAL_WARNING;
        }
        if (state.mode() == ReactorMode.SCRAMMED) {
            return ReactorAlarmCause.SCRAMMED;
        }
        if (state.mode() == ReactorMode.RESTARTING) {
            return ReactorAlarmCause.RESTARTING;
        }
        if (state.coolant() == 0) {
            return ReactorAlarmCause.COOLANT_EXHAUSTED;
        }
        if (state.coolingDamagePermille() > 0) {
            return ReactorAlarmCause.COOLING_DEGRADED;
        }
        return ReactorAlarmCause.NONE;
    }

    /**
     * Deterministic merit-order fill: generators take utilized watts in node-id order, each up
     * to its effective ceiling, until the network's utilized total is covered (ADR-0017 D2).
     *
     * @param effectiveCeilings per-generator {@code min(declared, ceiling)} watts
     * @param utilizedTotal the network's {@code generation - unused}
     * @return utilized watts per generator, in node-id order
     */
    public static Map<PowerNodeId, Integer> meritOrderUtilized(
            Map<PowerNodeId, Integer> effectiveCeilings, int utilizedTotal) {
        Objects.requireNonNull(effectiveCeilings, "effectiveCeilings");
        if (utilizedTotal < 0) {
            throw new IllegalArgumentException(
                    "utilized total must not be negative, got " + utilizedTotal);
        }
        List<PowerNodeId> order = new ArrayList<>(effectiveCeilings.keySet());
        order.sort(Comparator.comparingLong(PowerNodeId::value));
        Map<PowerNodeId, Integer> fill = new LinkedHashMap<>();
        int remaining = utilizedTotal;
        for (PowerNodeId node : order) {
            int take = Math.min(Math.max(0, effectiveCeilings.get(node)), remaining);
            fill.put(node, take);
            remaining -= take;
        }
        return fill;
    }

    /**
     * The merit-order fill in two passes (ADR-0017 D2, Amendment 1): in node-id order every generator first takes
     * load up to its coolable line, and only what none can take within its line is filled above, again in node-id
     * order. A plant whose load its cores can carry without heat is not run hot on one core while the rest idle.
     *
     * @param effectiveCeilings per-generator {@code min(declared, ceiling)} watts
     * @param coolableWatts per-generator coolable line; a missing entry means no line below the ceiling
     * @param utilizedTotal the network's {@code generation - unused}
     * @return utilized watts per generator, in node-id order
     */
    public static Map<PowerNodeId, Integer> meritOrderUtilized(
            Map<PowerNodeId, Integer> effectiveCeilings, Map<PowerNodeId, Integer> coolableWatts, int utilizedTotal) {
        Objects.requireNonNull(effectiveCeilings, "effectiveCeilings");
        Objects.requireNonNull(coolableWatts, "coolableWatts");
        if (utilizedTotal < 0) {
            throw new IllegalArgumentException("utilized total must not be negative, got " + utilizedTotal);
        }
        List<PowerNodeId> order = new ArrayList<>(effectiveCeilings.keySet());
        order.sort(Comparator.comparingLong(PowerNodeId::value));
        Map<PowerNodeId, Integer> fill = new LinkedHashMap<>();
        int remaining = utilizedTotal;
        for (PowerNodeId node : order) {
            int ceiling = Math.max(0, effectiveCeilings.get(node));
            int line = Math.min(ceiling, Math.max(0, coolableWatts.getOrDefault(node, Integer.MAX_VALUE)));
            int take = Math.min(line, remaining);
            fill.put(node, take);
            remaining -= take;
        }
        for (PowerNodeId node : order) {
            if (remaining == 0) {
                break;
            }
            int room = Math.max(0, effectiveCeilings.get(node)) - fill.get(node);
            int take = Math.min(room, remaining);
            fill.put(node, fill.get(node) + take);
            remaining -= take;
        }
        return fill;
    }

    /**
     * The coolable line one reactor's cooling holds this tick (ADR-0017 D2, Amendment 1): the most it can make without
     * gaining heat, given what {@link #tick} will remove from it ({@link #coolingCapacity}, so damaged cooling or
     * exhausted coolant lowers it) and the heat it gains besides its output (idle heat while it runs, decay heat).
     * Equal to {@link ReactorProfile#coolableWatts()} for a running core with intact cooling, coolant and no decay.
     *
     * @param state the reactor's state at the start of the tick
     * @param profile the reactor's tuning profile
     * @return watts, never negative; {@link Integer#MAX_VALUE} when its output makes no heat
     */
    public static int coolableWatts(ReactorState state, ReactorProfile profile) {
        Objects.requireNonNull(state, "state");
        Objects.requireNonNull(profile, "profile");
        if (profile.heatPerHundredWatts() <= 0) {
            return Integer.MAX_VALUE;
        }
        long besides = state.decayHeatPerTick();
        if (state.mode() == ReactorMode.RUNNING || state.mode() == ReactorMode.SHUTTING_DOWN) {
            besides += profile.idleHeatPerTick();
        }
        long sheddable = Math.max(0L, removalCapacity(state, profile) - besides);
        return (int) Math.min(Integer.MAX_VALUE, sheddable * 100L / profile.heatPerHundredWatts());
    }

    private static int requestedWatts(
            ReactorState state, ReactorProfile profile, int declared, int utilized) {
        if (state.mode() != ReactorMode.RUNNING) {
            return 0;
        }
        if (state.targetWatts() == ReactorState.TARGET_AUTO) {
            return Math.min(declared, Math.addExact(utilized, profile.autoHeadroomWatts()));
        }
        return Math.min(declared, state.targetWatts());
    }

    private static int rampToward(int ceiling, int requested, ReactorProfile profile) {
        if (requested > ceiling) {
            return Math.min(requested, Math.addExact(ceiling, profile.rampUpWattsPerTick()));
        }
        return Math.max(requested, ceiling - profile.rampDownWattsPerTick());
    }

    /**
     * The most heat one tick's cooling can remove from a reactor in {@code state}: the profile's
     * active cooling scaled down by cooling-path damage while coolant remains, never less than the
     * passive floor.
     *
     * <p>This is the very term {@link #tick} takes {@code removed} against, exposed so a console
     * can set what cooling <em>could</em> remove beside what it <em>did</em> remove
     * ({@link ReactorTick#heatRemoved()} is capped by the heat actually present). It changes no
     * rate; it only names the existing one.
     *
     * @param state the reactor's state at the start of a tick
     * @param profile the reactor's tuning profile
     * @return the effective cooling capacity for that tick, in heat units
     */
    public static int coolingCapacity(ReactorState state, ReactorProfile profile) {
        Objects.requireNonNull(state, "state");
        Objects.requireNonNull(profile, "profile");
        return removalCapacity(state, profile);
    }

    private static int removalCapacity(ReactorState state, ReactorProfile profile) {
        int active = state.coolant() > 0
                ? Math.toIntExact((long) profile.coolingRemovalPerTick()
                        * (1000 - state.coolingDamagePermille()) / 1000)
                : 0;
        return Math.max(profile.passiveRemovalPerTick(), active);
    }

    /** Decay heat banked when a ceiling is lost to a scram; a per-mille of it, never negative. */
    private static int bankedDecayHeat(int ceilingWatts, ReactorProfile profile) {
        return Math.toIntExact((long) ceilingWatts * profile.decayHeatPermille() / 1000);
    }
}
