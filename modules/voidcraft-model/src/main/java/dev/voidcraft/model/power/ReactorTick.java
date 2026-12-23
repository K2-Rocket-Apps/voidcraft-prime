package dev.voidcraft.model.power;

import java.util.Objects;

/**
 * One reactor's advance by one tick: the successor state plus every derived flow a caller or a
 * conservation test needs.
 *
 * <p>The heat identity is checkable against the prior state:
 * {@code before.heat() + heatIn == next.heat() + heatRemoved + heatFlushed}, exact integers.
 *
 * @param next the successor state
 * @param requestedWatts the resolved output request this tick ramped toward
 * @param heatIn heat generated this tick: utilized, idle, decay, and external ambient terms
 * @param heatRemoved heat the cooling loop removed this tick
 * @param heatFlushed heat a coolant flush removed this tick
 * @param flushApplied whether a requested flush was actually performed
 * @param autoScrammed whether protection scrammed the reactor this tick
 * @param alarmLevel the severity of the successor state
 * @param alarmCause the dominant condition behind the alarm
 */
public record ReactorTick(
        ReactorState next,
        int requestedWatts,
        int heatIn,
        int heatRemoved,
        int heatFlushed,
        boolean flushApplied,
        boolean autoScrammed,
        ThermalAlarmLevel alarmLevel,
        ReactorAlarmCause alarmCause) {

    public ReactorTick {
        Objects.requireNonNull(next, "next");
        Objects.requireNonNull(alarmLevel, "alarmLevel");
        Objects.requireNonNull(alarmCause, "alarmCause");
        if (requestedWatts < 0 || heatIn < 0 || heatRemoved < 0 || heatFlushed < 0) {
            throw new IllegalArgumentException("tick flows must not be negative");
        }
    }

    /**
     * Whether ADR-0017 D3's heat identity holds against the state this tick advanced.
     *
     * @param before the state passed to {@link ReactorMath#tick}
     * @return true when both sides are equal
     */
    public boolean conservesHeat(ReactorState before) {
        Objects.requireNonNull(before, "before");
        return Math.addExact(before.heat(), heatIn)
                == Math.addExact(next.heat(), Math.addExact(heatRemoved, heatFlushed));
    }
}
