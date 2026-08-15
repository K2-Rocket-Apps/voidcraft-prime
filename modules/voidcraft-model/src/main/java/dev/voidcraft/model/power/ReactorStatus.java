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
        ReactorAlarmCause alarmCause) {

    public ReactorStatus {
        Objects.requireNonNull(node, "node");
        Objects.requireNonNull(state, "state");
        Objects.requireNonNull(alarmLevel, "alarmLevel");
        Objects.requireNonNull(alarmCause, "alarmCause");
        if (declaredCapacityWatts < 0 || utilizedWatts < 0 || requestedWatts < 0) {
            throw new IllegalArgumentException("status watts must not be negative");
        }
        if (heatIn < 0 || heatRemoved < 0 || heatFlushed < 0) {
            throw new IllegalArgumentException("status heat flows must not be negative");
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
}
