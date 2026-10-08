package dev.voidcraft.model.crew;

import dev.voidcraft.model.ship.ShipKey;
import java.util.List;
import java.util.Objects;

/**
 * One ship's durable crew state (ADR-0112 D10).
 *
 * <p>Actors and every live task. Reservations, seats and in-flight actions are deliberately absent: a seat's
 * session and lease do not survive a restart, so a task that was held is restored open and planned again
 * rather than restored as though an action were still running. Ticks are stored as they were and rebased onto
 * the installing tick by {@code savedTick}, because the simulation tick restarts with the server.
 *
 * @param ship the ship
 * @param revision how many times this ship's crew state had been written, this write included
 * @param savedTick the tick it was taken at
 * @param actors the enlisted actors
 * @param tasks the live tasks
 */
public record CrewShipSnapshot(ShipKey ship, long revision, long savedTick, List<CrewActor> actors,
        List<CrewTask> tasks) {

    public CrewShipSnapshot {
        Objects.requireNonNull(ship, "ship");
        actors = List.copyOf(Objects.requireNonNull(actors, "actors"));
        tasks = List.copyOf(Objects.requireNonNull(tasks, "tasks"));
        if (revision < 0L || savedTick < 0L) {
            throw new IllegalArgumentException("revision and tick must not be negative");
        }
        for (CrewActor actor : actors) {
            if (!actor.ship().equals(ship)) {
                throw new IllegalArgumentException(actor.actor() + " does not crew " + ship);
            }
        }
        for (CrewTask task : tasks) {
            if (!task.ship().equals(ship) || task.state().terminal()) {
                throw new IllegalArgumentException(task.id() + " is not a live task of " + ship);
            }
        }
    }

    /** @return true when there is nothing to keep */
    public boolean isEmpty() {
        return actors.isEmpty() && tasks.isEmpty();
    }
}
