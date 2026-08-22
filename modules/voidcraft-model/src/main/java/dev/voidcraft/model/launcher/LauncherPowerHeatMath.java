package dev.voidcraft.model.launcher;

import dev.voidcraft.model.power.ThermalAlarmLevel;
import java.util.Objects;

/** Pure heat/cooldown/launch math for one launcher mount. No I/O, no component access. */
public final class LauncherPowerHeatMath {

    private LauncherPowerHeatMath() {
    }

    /**
     * Watts this launcher wants to draw this tick.
     *
     * <p><b>Design choice:</b> unlike a capacitor weapon, {@link LauncherState} carries no stored
     * energy field to top up gradually — there is nothing analogous to {@code
     * WeaponState.capacitorCharge()} to track between ticks. The plan leaves open two honest
     * models for what "the launcher wants power while charging up to fire" means: (a) demand
     * power only for a {@code chargeUpTicks}-long window before the launcher becomes ready, or
     * (b) demand the launcher's full {@link LauncherTuning#launchPowerWatts()} every tick it is
     * off cooldown and not overheated, ready to receive a launch command that same tick. Model
     * (a) needs an extra per-tick progress counter — how far into the charge-up window the
     * launcher currently is — that {@link LauncherState} does not have; adding one would mean
     * either overloading {@code cooldownRemainingTicks} to mean two different things at different
     * times or adding a new field the plan does not ask for. Model (b) needs nothing beyond the
     * fields already on {@link LauncherState}, so this method implements (b): it is the simpler
     * of the two, and it establishes a contract Task 8's {@code LauncherSystem} can use exactly
     * as-is when it decides to actually spend a launch.
     *
     * @param state the launcher's current state
     * @param tuning the launcher's tuning
     * @return non-negative watts
     */
    public static int demand(LauncherState state, LauncherTuning tuning) {
        Objects.requireNonNull(state, "state");
        Objects.requireNonNull(tuning, "tuning");
        boolean overheated = state.alarmLevel() == ThermalAlarmLevel.CRITICAL
                || state.alarmLevel() == ThermalAlarmLevel.DAMAGING;
        return state.cooldownRemainingTicks() == 0 && !overheated ? tuning.launchPowerWatts() : 0;
    }

    /**
     * Advances one tick: cools passively and decrements cooldown. Launching itself is
     * {@link #launch}, called separately when a launch commits.
     *
     * @param before the state entering this tick
     * @param tuning the launcher's tuning
     * @param delivered watts actually served this tick, non-negative
     * @return the next state and derived signals
     */
    public static LauncherTickResult chargeTick(LauncherState before, LauncherTuning tuning, int delivered) {
        Objects.requireNonNull(before, "before");
        Objects.requireNonNull(tuning, "tuning");
        if (delivered < 0) {
            throw new IllegalArgumentException("delivered must not be negative, got " + delivered);
        }
        int nextHeat = Math.max(0, before.heat() - tuning.passiveCoolingPerTick());
        int nextCooldown = Math.max(0, before.cooldownRemainingTicks() - 1);
        ThermalAlarmLevel alarm = alarmFor(nextHeat, tuning);
        LauncherState next = new LauncherState(nextHeat, nextCooldown, alarm);
        boolean damagingTick = nextHeat >= tuning.damagingHeat();
        return new LauncherTickResult(next, demand(before, tuning), delivered, damagingTick);
    }

    /**
     * Commits one launch: adds launch heat and starts cooldown. Refuses without mutating anything
     * when cooldown or heat does not allow it. Unlike {@code WeaponPowerHeatMath.fire}, there is
     * no stored-energy check here — magazine ammo is checked separately by {@code
     * LauncherSystem} (Task 8) against {@link MagazineState}, not a capacitor pool this type
     * would track.
     *
     * @param before the state entering the launch attempt
     * @param tuning the launcher's tuning
     * @return the post-launch state, or a named fault
     */
    public static LauncherResult<LauncherState> launch(LauncherState before, LauncherTuning tuning) {
        Objects.requireNonNull(before, "before");
        Objects.requireNonNull(tuning, "tuning");
        if (before.cooldownRemainingTicks() > 0) {
            return LauncherResult.unavailable(new LauncherFault(
                    LauncherFaultCode.ON_COOLDOWN, before.cooldownRemainingTicks() + " ticks remaining"));
        }
        if (before.alarmLevel() == ThermalAlarmLevel.CRITICAL || before.alarmLevel() == ThermalAlarmLevel.DAMAGING) {
            return LauncherResult.unavailable(new LauncherFault(
                    LauncherFaultCode.OVERHEATED, "heat " + before.heat() + " at or above tripping threshold"));
        }
        int nextHeat = before.heat() + tuning.heatPerLaunch();
        LauncherState next = new LauncherState(nextHeat, tuning.cooldownTicks(), alarmFor(nextHeat, tuning));
        return LauncherResult.available(next);
    }

    private static ThermalAlarmLevel alarmFor(int heat, LauncherTuning tuning) {
        if (heat >= tuning.damagingHeat()) {
            return ThermalAlarmLevel.DAMAGING;
        }
        if (heat >= tuning.trippingHeat()) {
            return ThermalAlarmLevel.CRITICAL;
        }
        if (heat >= tuning.warningHeat()) {
            return ThermalAlarmLevel.WARNING;
        }
        return ThermalAlarmLevel.NOMINAL;
    }
}
