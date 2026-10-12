package dev.voidcraft.model.crew;

import dev.voidcraft.model.actor.ActorKey;
import dev.voidcraft.model.ship.ShipKey;
import java.util.Objects;
import java.util.Optional;

/**
 * One entry in a ship's crew decision journal (ADR-0112 D8).
 *
 * @param tick when
 * @param ship the ship
 * @param actor who it concerns, if anyone
 * @param task which task it concerns, if any
 * @param kind what kind of decision
 * @param reason why
 * @param detail a short human-readable elaboration, at most {@link #MAX_DETAIL} characters
 */
public record CrewDecision(
        long tick,
        ShipKey ship,
        Optional<ActorKey> actor,
        Optional<CrewTaskId> task,
        Kind kind,
        CrewReason reason,
        String detail) {

    /** The longest detail kept. */
    public static final int MAX_DETAIL = 160;

    /** The kinds of decision the journal records. */
    public enum Kind {
        /** A task was posted or re-reported. */
        POSTED,
        /** An actor reserved a task. */
        SELECTED,
        /** A candidate was turned down for an actor. */
        REJECTED,
        /** An actor gave up a task for a better one. */
        PREEMPTED,
        /** An action was dispatched. */
        DISPATCHED,
        /** An action outcome arrived. */
        RESULT,
        /** A task is waiting out a backoff. */
        RETRY,
        /** A task completed. */
        COMPLETED,
        /** A task failed. */
        FAILED,
        /** A task was cancelled. */
        CANCELLED,
        /** A held task was handed back to the board. */
        RELEASED,
        /** An actor has nothing to do, and why. */
        IDLE,
        /** An actor changed lifecycle state or assignment. */
        ACTOR,
        /** A task was restored after an unload or restart. */
        RECOVERED
    }

    public CrewDecision {
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(actor, "actor");
        Objects.requireNonNull(task, "task");
        Objects.requireNonNull(kind, "kind");
        Objects.requireNonNull(reason, "reason");
        Objects.requireNonNull(detail, "detail");
        if (detail.length() > MAX_DETAIL) {
            detail = detail.substring(0, MAX_DETAIL);
        }
    }

    @Override
    public String toString() {
        StringBuilder line = new StringBuilder().append('t').append(tick).append(' ').append(kind)
                .append(' ').append(reason);
        actor.ifPresent(held -> line.append(' ').append(held));
        task.ifPresent(held -> line.append(' ').append(held));
        if (!detail.isEmpty()) {
            line.append(": ").append(detail);
        }
        return line.toString();
    }
}
