package dev.voidcraft.replication.station;

import dev.voidcraft.model.actor.ActorKey;
import java.util.Optional;

/**
 * Turns a resolved actor into something a console may display.
 *
 * <p>A port rather than a field on the session, because the name of a player belongs to the
 * platform and the name of an NPC belongs to whatever spawned it, and neither belongs in the
 * authoritative protocol. An actor with no name projects as an empty label, which is what an
 * unnamed automation routine should look like on a bridge display.
 */
@FunctionalInterface
public interface CrewNames {

    /**
     * A display label for one actor.
     *
     * @param actor the resolved actor
     * @return the label, or empty when the actor has none
     */
    Optional<String> nameOf(ActorKey actor);
}
