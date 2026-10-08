package dev.voidcraft.domain.crew;

import dev.voidcraft.model.actor.ActorKey;
import dev.voidcraft.model.crew.CrewAttempt;
import dev.voidcraft.model.crew.CrewOutcome;
import dev.voidcraft.model.time.TickStamp;

/**
 * Where a crew actor's action goes (ADR-0112 D5).
 *
 * <p>The crew framework decides <em>what to ask</em>; it never decides what happens. The production binding
 * seats the actor at a console through the station protocol and submits the command into the same pipeline a
 * player's console uses, or starts the repair work order through the same access and material gate a player's
 * tool goes through. Whatever that pipeline or gate answers is reported back with
 * {@link CrewSystem#report}; nothing an implementation does may change ship state any other way.
 */
public interface CrewActionPort {

    /**
     * Dispatches one action.
     *
     * @param attempt the action and who is taking it
     * @param tick the tick
     * @return the immediate answer: {@code IN_PROGRESS} when it was accepted and its outcome will be
     *     reported later, otherwise the refusal or the final outcome
     */
    CrewOutcome dispatch(CrewAttempt attempt, TickStamp tick);

    /**
     * The actor holds no task any more: give up whatever it was holding to act, such as a console seat.
     *
     * @param actor the actor
     * @param tick the tick
     */
    void standDown(ActorKey actor, TickStamp tick);

    /** Dispatches nothing; for a framework composed without a ship. */
    CrewActionPort NONE = new CrewActionPort() {
        @Override
        public CrewOutcome dispatch(CrewAttempt attempt, TickStamp tick) {
            return CrewOutcome.refused("NOT_COMPOSED", false, tick.tick());
        }

        @Override
        public void standDown(ActorKey actor, TickStamp tick) {
        }
    };
}
