package dev.voidcraft.model.lock;

import java.util.EnumMap;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * The lock state machine: which causes move a lock from which state to which.
 *
 * <p>The table is total and deterministic, on the same pattern as {@code ContactLifecycle}. A cause
 * that is not legal from a state returns empty rather than being applied leniently, so nothing can
 * quietly hand a weapon a lock it did not earn.
 *
 * <p>Three shapes in the table are deliberate and carry the issue's acceptance criteria.
 *
 * <p>{@link LockCause#ACQUIRED} is legal only from {@link LockState#ACQUIRING}, so
 * {@link LockState#LOCKED} is unreachable without passing through an acquisition. That is what
 * makes "a lock takes time" a property of the table rather than of whichever caller remembered to
 * check a timer.
 *
 * <p>{@link LockCause#INTERFERENCE} degrades a lock and stalls an acquisition; it never breaks one
 * outright. Electronic warfare that could sever a lock in one tick would make a jammer a binary
 * switch, and the grace clock — {@link LockCause#GRACE_EXPIRED} — is what turns sustained jamming
 * into a lost lock instead. A signal that actually collapses is {@link LockCause#SIGNAL_LOST} and
 * does break immediately, because there is nothing left to hold. {@link LockCause#UNDESIGNATED}
 * breaks a retained lock the same way and from the same states, for the seat that let go rather
 * than the signal that failed — a fact a crew can tell apart from {@code SIGNAL_LOST} instead of
 * inferring it (Issue #182).
 *
 * <p>{@link LockState#BROKEN} is retained rather than terminal, so a momentary interruption costs
 * an acquisition's remaining progress and not the whole acquisition. {@link LockState#RELEASED} is
 * terminal and nothing resurrects it: a seat that let go, a target that left, and a session that
 * ended all produce a new lock next time, never a revived one.
 */
public final class LockLifecycle {

    private static final Map<LockState, Map<LockCause, LockState>> TABLE = table();

    private LockLifecycle() {
    }

    /**
     * The state a lock moves to.
     *
     * @param from the current state
     * @param cause why it is changing
     * @return the next state, or empty when the cause is not legal from {@code from}
     */
    public static Optional<LockState> next(LockState from, LockCause cause) {
        Objects.requireNonNull(from, "from");
        Objects.requireNonNull(cause, "cause");
        return Optional.ofNullable(TABLE.get(from).get(cause));
    }

    /**
     * The causes that are legal from a state.
     *
     * @param from the state
     * @return the legal causes and where each leads
     */
    public static Map<LockCause, LockState> transitionsFrom(LockState from) {
        Objects.requireNonNull(from, "from");
        return Map.copyOf(TABLE.get(from));
    }

    private static Map<LockState, Map<LockCause, LockState>> table() {
        EnumMap<LockState, Map<LockCause, LockState>> table = new EnumMap<>(LockState.class);

        table.put(LockState.UNLOCKED, transitions(
                entry(LockCause.DESIGNATED, LockState.ACQUIRING)));

        table.put(LockState.ACQUIRING, withRelease(transitions(
                entry(LockCause.PROGRESS, LockState.ACQUIRING),
                entry(LockCause.ACQUIRED, LockState.LOCKED),
                entry(LockCause.INTERFERENCE, LockState.ACQUIRING),
                entry(LockCause.SIGNAL_LOST, LockState.BROKEN),
                entry(LockCause.UNDESIGNATED, LockState.BROKEN),
                entry(LockCause.KNOWLEDGE_LOST, LockState.BROKEN))));

        table.put(LockState.LOCKED, withRelease(transitions(
                entry(LockCause.SUSTAINED, LockState.LOCKED),
                entry(LockCause.QUALITY_FELL, LockState.DEGRADED),
                entry(LockCause.INTERFERENCE, LockState.DEGRADED),
                entry(LockCause.SIGNAL_LOST, LockState.BROKEN),
                entry(LockCause.UNDESIGNATED, LockState.BROKEN),
                entry(LockCause.KNOWLEDGE_LOST, LockState.BROKEN))));

        table.put(LockState.DEGRADED, withRelease(transitions(
                entry(LockCause.QUALITY_RECOVERED, LockState.LOCKED),
                entry(LockCause.QUALITY_FELL, LockState.DEGRADED),
                entry(LockCause.INTERFERENCE, LockState.DEGRADED),
                entry(LockCause.GRACE_EXPIRED, LockState.BROKEN),
                entry(LockCause.SIGNAL_LOST, LockState.BROKEN),
                entry(LockCause.UNDESIGNATED, LockState.BROKEN),
                entry(LockCause.KNOWLEDGE_LOST, LockState.BROKEN))));

        table.put(LockState.BROKEN, withRelease(transitions(
                entry(LockCause.RETAINED, LockState.BROKEN),
                entry(LockCause.REACQUIRED, LockState.ACQUIRING),
                entry(LockCause.EXPIRED, LockState.RELEASED))));

        table.put(LockState.RELEASED, new EnumMap<>(LockCause.class));
        return table;
    }

    /**
     * Adds the endings every retained lock shares: the target went, the crew let go, or the seat
     * that held it stopped existing.
     */
    private static EnumMap<LockCause, LockState> withRelease(
            EnumMap<LockCause, LockState> transitions) {
        transitions.put(LockCause.TARGET_GONE, LockState.RELEASED);
        transitions.put(LockCause.RELEASED_BY_CREW, LockState.RELEASED);
        transitions.put(LockCause.OBSERVER_RETIRED, LockState.RELEASED);
        return transitions;
    }

    @SafeVarargs
    private static EnumMap<LockCause, LockState> transitions(
            Map.Entry<LockCause, LockState>... entries) {
        EnumMap<LockCause, LockState> map = new EnumMap<>(LockCause.class);
        for (Map.Entry<LockCause, LockState> entry : entries) {
            map.put(entry.getKey(), entry.getValue());
        }
        return map;
    }

    private static Map.Entry<LockCause, LockState> entry(LockCause cause, LockState state) {
        return Map.entry(cause, state);
    }
}
