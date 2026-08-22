package dev.voidcraft.model.sensor;

import java.util.EnumMap;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * The contact state machine: which causes move a contact from which state to which.
 *
 * <p>The table is total and deterministic. A cause that is not legal from a state returns empty
 * rather than being applied leniently, so a ledger cannot quietly resurrect a dropped contact or
 * promote a stale one straight back to a track without the observation that earns it.
 *
 * <p>Two shapes in the table are deliberate. A refresh after degradation is a
 * {@link ContactCause#REACQUISITION} rather than a {@link ContactCause#REFRESH}, which keeps
 * "the track never lapsed" distinguishable from "the track lapsed and came back". And a stale
 * contact reacquires into {@link ContactState#ACQUIRING} rather than straight into
 * {@link ContactState#TRACKED}: depth that decayed away has to be re-earned, not restored by one
 * return.
 */
public final class ContactLifecycle {

    private static final Map<ContactState, Map<ContactCause, ContactState>> TABLE = table();

    private ContactLifecycle() {
    }

    /**
     * The state a contact moves to.
     *
     * @param from the current state
     * @param cause why it is changing
     * @return the next state, or empty when the cause is not legal from {@code from}
     */
    public static Optional<ContactState> next(ContactState from, ContactCause cause) {
        Objects.requireNonNull(from, "from");
        Objects.requireNonNull(cause, "cause");
        return Optional.ofNullable(TABLE.get(from).get(cause));
    }

    /**
     * The causes that are legal from a state.
     *
     * @param from the state
     * @return the legal causes
     */
    public static Map<ContactCause, ContactState> transitionsFrom(ContactState from) {
        Objects.requireNonNull(from, "from");
        return Map.copyOf(TABLE.get(from));
    }

    private static Map<ContactState, Map<ContactCause, ContactState>> table() {
        EnumMap<ContactState, Map<ContactCause, ContactState>> table =
                new EnumMap<>(ContactState.class);

        table.put(ContactState.UNDETECTED, transitions(
                entry(ContactCause.DETECTION, ContactState.ACQUIRING),
                entry(ContactCause.SHARED, ContactState.ACQUIRING)));

        table.put(ContactState.ACQUIRING, withTermination(transitions(
                entry(ContactCause.REFRESH, ContactState.TRACKED),
                entry(ContactCause.SHARED, ContactState.ACQUIRING),
                entry(ContactCause.DECAY, ContactState.DEGRADED),
                entry(ContactCause.OCCLUSION, ContactState.DEGRADED),
                entry(ContactCause.RANGE_LOSS, ContactState.LOST))));

        table.put(ContactState.TRACKED, withTermination(transitions(
                entry(ContactCause.REFRESH, ContactState.TRACKED),
                entry(ContactCause.SHARED, ContactState.TRACKED),
                entry(ContactCause.DECAY, ContactState.DEGRADED),
                entry(ContactCause.OCCLUSION, ContactState.DEGRADED),
                entry(ContactCause.RANGE_LOSS, ContactState.LOST))));

        table.put(ContactState.DEGRADED, withTermination(transitions(
                entry(ContactCause.REACQUISITION, ContactState.TRACKED),
                entry(ContactCause.SHARED, ContactState.TRACKED),
                entry(ContactCause.DECAY, ContactState.STALE),
                entry(ContactCause.OCCLUSION, ContactState.STALE),
                entry(ContactCause.RANGE_LOSS, ContactState.LOST))));

        table.put(ContactState.STALE, withTermination(transitions(
                entry(ContactCause.REACQUISITION, ContactState.ACQUIRING),
                entry(ContactCause.SHARED, ContactState.ACQUIRING),
                entry(ContactCause.DECAY, ContactState.LOST),
                entry(ContactCause.RANGE_LOSS, ContactState.LOST))));

        EnumMap<ContactCause, ContactState> lost = transitions(
                entry(ContactCause.REACQUISITION, ContactState.ACQUIRING),
                entry(ContactCause.SHARED, ContactState.ACQUIRING),
                entry(ContactCause.EXPIRED, ContactState.DROPPED));
        lost.put(ContactCause.EVICTED, ContactState.DROPPED);
        lost.put(ContactCause.OBSERVER_TRANSFER, ContactState.DROPPED);
        lost.put(ContactCause.PERMISSION_CHANGE, ContactState.DROPPED);
        table.put(ContactState.LOST, lost);

        table.put(ContactState.DROPPED, new EnumMap<>(ContactCause.class));
        return table;
    }

    /**
     * Adds the endings every held contact shares: the target went away, or the observer's right to
     * hold it did.
     */
    private static EnumMap<ContactCause, ContactState> withTermination(
            EnumMap<ContactCause, ContactState> transitions) {
        transitions.put(ContactCause.TARGET_UNLOADED, ContactState.LOST);
        transitions.put(ContactCause.TARGET_DESTROYED, ContactState.LOST);
        transitions.put(ContactCause.EVICTED, ContactState.DROPPED);
        transitions.put(ContactCause.OBSERVER_TRANSFER, ContactState.DROPPED);
        transitions.put(ContactCause.PERMISSION_CHANGE, ContactState.DROPPED);
        return transitions;
    }

    @SafeVarargs
    private static EnumMap<ContactCause, ContactState> transitions(
            Map.Entry<ContactCause, ContactState>... entries) {
        EnumMap<ContactCause, ContactState> map = new EnumMap<>(ContactCause.class);
        for (Map.Entry<ContactCause, ContactState> entry : entries) {
            map.put(entry.getKey(), entry.getValue());
        }
        return map;
    }

    private static Map.Entry<ContactCause, ContactState> entry(
            ContactCause cause, ContactState state) {
        return Map.entry(cause, state);
    }
}
