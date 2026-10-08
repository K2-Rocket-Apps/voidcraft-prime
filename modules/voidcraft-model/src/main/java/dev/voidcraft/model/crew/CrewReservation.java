package dev.voidcraft.model.crew;

import dev.voidcraft.model.actor.ActorKey;
import java.util.Objects;

/**
 * One actor's exclusive claim on one task (ADR-0112 D4).
 *
 * <p>A task is held by at most one actor and an actor holds at most one task, so two crew members never walk
 * to the same fire and one never juggles two. The claim lapses at {@code expiresTick} unless the actor makes
 * progress, so a crew member who wanders off does not sit on work forever.
 *
 * @param task the task
 * @param actor the holder
 * @param sinceTick when it was taken
 * @param expiresTick when it lapses without progress
 */
public record CrewReservation(CrewTaskId task, ActorKey actor, long sinceTick, long expiresTick) {

    public CrewReservation {
        Objects.requireNonNull(task, "task");
        Objects.requireNonNull(actor, "actor");
        if (sinceTick < 0L || expiresTick < sinceTick) {
            throw new IllegalArgumentException("a reservation runs forwards from a non-negative tick");
        }
    }

    /**
     * @param tick the progress tick
     * @param ticks how long the claim lasts from it
     * @return this claim renewed
     */
    public CrewReservation renewed(long tick, int ticks) {
        return new CrewReservation(task, actor, sinceTick, Math.max(expiresTick, tick + ticks));
    }
}
