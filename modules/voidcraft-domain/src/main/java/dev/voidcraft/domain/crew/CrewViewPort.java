package dev.voidcraft.domain.crew;

import dev.voidcraft.model.crew.CrewActor;
import dev.voidcraft.model.crew.CrewView;
import dev.voidcraft.model.time.TickStamp;

/**
 * What a crew actor is allowed to know when it plans (ADR-0112 D7).
 *
 * <p>The production binding builds the view from the actor's own seats' disclosed contacts and the consoles of
 * the roles it holds, and returns {@link CrewView#unloaded} for a ship that is not loaded. It is asked once per
 * planned actor per tick, so its cost is bounded by the planning budget rather than by the crew's size.
 */
@FunctionalInterface
public interface CrewViewPort {

    /**
     * @param actor who is looking
     * @param tick when
     * @return what they may know
     */
    CrewView viewOf(CrewActor actor, TickStamp tick);
}
