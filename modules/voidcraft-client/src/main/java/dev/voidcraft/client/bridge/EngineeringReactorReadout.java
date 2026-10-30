package dev.voidcraft.client.bridge;

import dev.voidcraft.model.power.ReactorAlarmCause;
import dev.voidcraft.model.power.ReactorMode;

/**
 * What Engineering's console reads about the one reactor it has selected, and what that means,
 * decided with no game running.
 *
 * <p>A reactor makes heat and cools it in the same tick, so a stored-heat gauge at zero does not
 * say a reactor is idle: a healthy light or capital core can deliver every watt it declares, make
 * hundreds or thousands of heat a tick, and shed all of it the moment it is made. This record keeps
 * the quantities apart so the screen can say which is which — what is <em>drawn</em>
 * ({@link #utilizedWatts}) against what it is <em>permitted</em> ({@link #ceilingWatts}) against what
 * it <em>declares</em>; heat <em>made</em> ({@link #heatIn}) against heat <em>removed</em>
 * ({@link #heatRemoved}) against heat cooling <em>could</em> remove ({@link #coolingCapacity}); and
 * the heat actually <em>stored</em> ({@link #heatPermille}).
 *
 * <p>Every field is a figure the server computed from the reactor's own authoritative state and the
 * profile its class selects; nothing here estimates, smooths or invents a value, and
 * {@link #heatBalance()} only compares two of them.
 *
 * @param modeOrdinal the {@link ReactorMode} ordinal
 * @param utilizedWatts watts the allocation actually drew from this reactor
 * @param ceilingWatts watts it is currently permitted to deliver
 * @param declaredWatts its declared capacity
 * @param targetWatts its commanded target, negative for automatic
 * @param heatPermille stored heat against its damage threshold, in thousandths
 * @param coolantPermille stored coolant against its loop size, in thousandths
 * @param heatIn heat generated this tick
 * @param heatRemoved heat removed this tick
 * @param coolingCapacity the most heat cooling could have removed this tick
 * @param coolingDamagePermille cooling-path damage, 0 intact through 1000 severed
 * @param heatWarningPermille where the warning alarm sits on the {@code heatPermille} scale
 * @param heatCriticalPermille where the critical (auto-scram) alarm sits on that scale
 * @param alarmLevel the {@code ThermalAlarmLevel} ordinal: 0 nominal, 1 warning, 2 critical, 3 damaging
 * @param alarmCauseOrdinal the {@link ReactorAlarmCause} ordinal
 */
public record EngineeringReactorReadout(
        int modeOrdinal,
        int utilizedWatts,
        int ceilingWatts,
        int declaredWatts,
        int targetWatts,
        int heatPermille,
        int coolantPermille,
        int heatIn,
        int heatRemoved,
        int coolingCapacity,
        int coolingDamagePermille,
        int heatWarningPermille,
        int heatCriticalPermille,
        int alarmLevel,
        int alarmCauseOrdinal) {

    /** How the reactor's heat made and heat removed compare, which is not the same as stored heat. */
    public enum HeatBalance {
        /** Nothing is being generated and nothing is stored: parked, or idling with no load. */
        NO_HEAT,
        /** Heat is made and all of it removed at once, so nothing is stored: healthy, not idle. */
        COOLED_AS_MADE,
        /** More is made than removed, so stored heat is rising. */
        STORING,
        /** More is removed than made, so stored heat is falling. */
        DRAINING,
        /** Made and removed are equal while heat is held in store. */
        HOLDING
    }

    /**
     * Compares heat made with heat removed and what is stored.
     *
     * @return the balance this tick
     */
    public HeatBalance heatBalance() {
        if (heatIn == 0 && heatRemoved == 0 && heatPermille == 0) {
            return HeatBalance.NO_HEAT;
        }
        if (heatIn > heatRemoved) {
            return HeatBalance.STORING;
        }
        if (heatIn < heatRemoved) {
            return HeatBalance.DRAINING;
        }
        return heatPermille == 0 ? HeatBalance.COOLED_AS_MADE : HeatBalance.HOLDING;
    }

    /**
     * What cooling could remove less what the reactor made. Positive means it sheds everything it
     * generates with room to spare; negative means heat is made faster than cooling can take it.
     *
     * @return the margin in heat per tick, which may be negative
     */
    public int coolingMargin() {
        return coolingCapacity - heatIn;
    }

    /**
     * Whether cooling cannot keep up with the heat being made, so stored heat must rise.
     *
     * @return true when the margin is negative
     */
    public boolean coolingDeficit() {
        return coolingMargin() < 0;
    }

    /**
     * Whether the cooling path itself is impaired, as opposed to merely loaded.
     *
     * @return true with cooling damage, or with the loop empty
     */
    public boolean coolingImpaired() {
        return coolingDamagePermille > 0 || coolantPermille == 0;
    }

    /**
     * Watts the reactor is permitted to deliver beyond what is being drawn.
     *
     * @return {@code ceilingWatts - utilizedWatts}, never negative
     */
    public int spareWatts() {
        return Math.max(0, ceilingWatts - utilizedWatts);
    }

    /**
     * Whether the reactor is delivering power while the stored-heat gauge reads empty — the case
     * the console exists to explain.
     *
     * @return true when watts are drawn and nothing is stored
     */
    public boolean producingWithNoStoredHeat() {
        return utilizedWatts > 0 && heatPermille == 0;
    }

    /**
     * Whether the reactor is parked or counting down, so its zero output is a state and not a fault.
     *
     * @return true for shutdown, scrammed and restarting
     */
    public boolean offline() {
        return modeOrdinal == ReactorMode.SHUTDOWN.ordinal()
                || modeOrdinal == ReactorMode.SCRAMMED.ordinal()
                || modeOrdinal == ReactorMode.RESTARTING.ordinal();
    }

    /**
     * The stored-heat gauge's severity, banded where this reactor's own alarms sit.
     *
     * <p>Falls back to the server's alarm level when the thresholds did not arrive, rather than
     * banding against a threshold of zero, which would paint a cold reactor critical.
     *
     * @return normal, warning or critical
     */
    public ConsoleState heatState() {
        if (heatCriticalPermille <= 0) {
            return alarmState();
        }
        return ConsoleBar.stateFor(heatPermille, heatWarningPermille, heatCriticalPermille);
    }

    /**
     * The alarm level as a console state.
     *
     * @return normal for nominal, warning for warning, critical for critical and damaging
     */
    public ConsoleState alarmState() {
        return alarmLevel >= 2 ? ConsoleState.CRITICAL
                : alarmLevel == 1 ? ConsoleState.WARNING
                : ConsoleState.NORMAL;
    }

    /**
     * How worrying the heat balance is: heat being made faster than cooling can take it, or heat
     * accumulating, is a warning; heat made and cooled, or draining, is normal.
     *
     * @return the state the balance line is drawn in
     */
    public ConsoleState balanceState() {
        if (coolingDeficit() && heatIn > 0) {
            return ConsoleState.WARNING;
        }
        return heatBalance() == HeatBalance.STORING ? ConsoleState.WARNING : ConsoleState.NORMAL;
    }

    /**
     * The state of the cooling-margin line: a deficit warns, and so does impaired cooling while
     * heat is being made.
     *
     * @return normal or warning
     */
    public ConsoleState marginState() {
        return coolingDeficit() || (coolingImpaired() && heatIn > 0)
                ? ConsoleState.WARNING
                : ConsoleState.NORMAL;
    }

    /**
     * Whether the alarm names a condition worth printing beside its level.
     *
     * @return true unless the cause is none
     */
    public boolean hasAlarmCause() {
        return alarmCauseOrdinal != ReactorAlarmCause.NONE.ordinal();
    }
}
