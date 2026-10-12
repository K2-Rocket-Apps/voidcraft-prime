package dev.voidcraft.model.crew;

import dev.voidcraft.model.actor.ActorKey;
import dev.voidcraft.model.ship.ShipKey;
import java.util.Objects;

/**
 * One dispatched action, as the framework remembers it until its outcome arrives (ADR-0112 D5).
 *
 * <p>{@code taskRevision} is the revision of the task the action was planned against. An outcome that arrives
 * after the task changed is answered as {@link CrewReason#STALE_RESULT} rather than credited to work the actor
 * never planned.
 *
 * @param sequence the actor-scoped action sequence, positive and strictly increasing
 * @param actor who acted
 * @param ship the ship
 * @param task the task
 * @param taskRevision the task revision it was planned against
 * @param action what was asked
 * @param issuedTick when
 */
public record CrewAttempt(
        long sequence, ActorKey actor, ShipKey ship, CrewTaskId task, long taskRevision, CrewAction action,
        long issuedTick) {

    public CrewAttempt {
        Objects.requireNonNull(actor, "actor");
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(task, "task");
        Objects.requireNonNull(action, "action");
        if (sequence <= 0L) {
            throw new IllegalArgumentException("attempt sequence must be positive");
        }
        if (taskRevision < 0L || issuedTick < 0L) {
            throw new IllegalArgumentException("revision and tick must not be negative");
        }
    }
}
