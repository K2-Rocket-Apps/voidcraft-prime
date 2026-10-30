package dev.voidcraft.model.power;

import java.util.Objects;

/**
 * One reactor's authoritative per-tick status: state stocks plus this tick's derived flows.
 *
 * <p>This is the diagnostic and replication source: it names what the reactor is doing, how far
 * delivered output lags the request, and which intervention would help — without exposing route
 * data. {@code utilizedWatts} is the merit-order share of the network's used generation;
 * {@code requestedWatts} is what the ramp was steering toward, so requested-versus-delivered is
 * visible per reactor (ADR-0017 D1/D2).
 *
 * <p>The status carries the {@link ReactorProfile} the thermal step actually ran, because that
 * profile is decided by the generator's declared capacity <em>and its component class</em>
 * ({@link ReactorTuning#profileFor(int, dev.voidcraft.model.component.ComponentGrade)}). A reader
 * that wants a heat or coolant percentage must divide by this profile's thresholds, never by a
 * capacity-only lookup, which picks the wrong profile for a light or capital core. The derived
 * readings below do that division in one place so no projection has to.
 *
 * @param node the generator node
 * @param state the post-tick reactor state
 * @param declaredCapacityWatts the node's declared capacity
 * @param utilizedWatts watts of this reactor's output the allocation actually used
 * @param requestedWatts the resolved output request this tick ramped toward
 * @param heatIn heat generated this tick
 * @param heatRemoved heat the cooling loop removed this tick
 * @param heatFlushed heat a coolant flush removed this tick
 * @param alarmLevel the severity of the post-tick state
 * @param alarmCause the dominant condition behind the alarm
 * @param profile the tuning profile this tick ran, selected by declared capacity and class
 * @param coolingCapacity the most heat this tick's cooling could have removed, given the coolant
 *     and cooling damage the tick started with ({@link ReactorMath#coolingCapacity})
 */
public record ReactorStatus(
        PowerNodeId node,
        ReactorState state,
        int declaredCapacityWatts,
        int utilizedWatts,
        int requestedWatts,
        int heatIn,
        int heatRemoved,
        int heatFlushed,
        ThermalAlarmLevel alarmLevel,
        ReactorAlarmCause alarmCause,
        ReactorProfile profile,
        int coolingCapacity) {

    private static final long FULL = 1_000L;

    public ReactorStatus {
        Objects.requireNonNull(node, "node");
        Objects.requireNonNull(state, "state");
        Objects.requireNonNull(alarmLevel, "alarmLevel");
        Objects.requireNonNull(alarmCause, "alarmCause");
        Objects.requireNonNull(profile, "profile");
        if (declaredCapacityWatts < 0 || utilizedWatts < 0 || requestedWatts < 0) {
            throw new IllegalArgumentException("status watts must not be negative");
        }
        if (heatIn < 0 || heatRemoved < 0 || heatFlushed < 0) {
            throw new IllegalArgumentException("status heat flows must not be negative");
        }
        if (coolingCapacity < 0) {
            throw new IllegalArgumentException("cooling capacity must not be negative");
        }
    }

    /**
     * Whether the ADR-0017 D3 heat identity holds against the prior tick's state.
     *
     * @param heatBefore the reactor's stored heat at the start of the tick
     * @return true when both sides are equal
     */
    public boolean conservesHeat(int heatBefore) {
        return Math.addExact(heatBefore, heatIn)
                == Math.addExact(state.heat(), Math.addExact(heatRemoved, heatFlushed));
    }

    /**
     * Stored heat against this reactor's own damage threshold, in thousandths.
     *
     * @param cap the largest value to answer, so a display can bound what it draws
     * @return {@code heat * 1000 / damageHeat}, at most {@code cap}
     */
    public int heatPermille(int cap) {
        return profile.damageHeat() > 0
                ? (int) Math.min((long) cap, (long) state.heat() * FULL / profile.damageHeat())
                : 0;
    }

    /**
     * Stored coolant against this reactor's own loop size, in thousandths.
     *
     * @return {@code coolant * 1000 / coolantMax}, at most 1000
     */
    public int coolantPermille() {
        return profile.coolantMax() > 0
                ? (int) Math.min(FULL, (long) state.coolant() * FULL / profile.coolantMax())
                : 0;
    }

    /**
     * Where this reactor's warning alarm sits on the {@link #heatPermille} scale.
     *
     * @return {@code warningHeat * 1000 / damageHeat}
     */
    public int warningHeatPermille() {
        return profile.damageHeat() > 0
                ? (int) ((long) profile.warningHeat() * FULL / profile.damageHeat())
                : 0;
    }

    /**
     * Where this reactor's critical (auto-scram) alarm sits on the {@link #heatPermille} scale.
     *
     * @return {@code criticalHeat * 1000 / damageHeat}
     */
    public int criticalHeatPermille() {
        return profile.damageHeat() > 0
                ? (int) ((long) profile.criticalHeat() * FULL / profile.damageHeat())
                : 0;
    }

    /**
     * Cooling headroom this tick: what cooling could remove less what the reactor made. Positive
     * means the reactor sheds everything it generates and has room to spare; negative means heat is
     * being generated faster than cooling can take it, so stored heat must rise.
     *
     * @return {@code coolingCapacity - heatIn}, which may be negative
     */
    public int coolingHeadroom() {
        return coolingCapacity - heatIn;
    }
}
