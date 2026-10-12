package dev.voidcraft.domain.crew;

import dev.voidcraft.model.crew.CrewActor;
import dev.voidcraft.model.crew.CrewTask;
import dev.voidcraft.model.crew.CrewView;
import dev.voidcraft.model.station.StationRole;

/**
 * How one role turns a task into an action: the extension point for Engineering, Damage Control, Helm,
 * Tactical, Science and enemy command (ADR-0112 D6).
 *
 * <p>A policy sees only the task and the actor's {@link CrewView}. It returns a request — a command at a console,
 * or a repair with a tool — and the scheduler sends that through {@link CrewActionPort}. It has no handle on
 * ship state to change, so a richer policy later (an Engineering hand that reroutes power, an enemy captain)
 * cannot do anything a player at the same console could not.
 *
 * <p>Must be deterministic: the same actor, task and view give the same plan.
 */
public interface CrewRolePolicy {

    /** @return the role this policy plans for */
    StationRole role();

    /**
     * @param actor who would act
     * @param task what they would act on
     * @param view what they may know
     * @return the action, or why there is none
     */
    CrewPlan plan(CrewActor actor, CrewTask task, CrewView view);

    /**
     * Whether this policy has an action for a task at all, whoever holds it and whatever they know. A task it has
     * none for is parked on the board rather than offered (ADR-0112 D9), and {@link #plan} still names why.
     *
     * <p>A function of the task alone: the board asks it when the task is indexed and again when it is unindexed.
     *
     * @param task the task
     * @return true unless no actor could ever be planned an action for it
     */
    default boolean acts(CrewTask task) {
        return true;
    }
}
