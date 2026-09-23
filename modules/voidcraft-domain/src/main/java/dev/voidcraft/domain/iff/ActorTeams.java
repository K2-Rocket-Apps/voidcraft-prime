package dev.voidcraft.domain.iff;

import dev.voidcraft.model.actor.ActorKey;
import dev.voidcraft.model.thread.CalledOn;
import dev.voidcraft.model.thread.ThreadRole;
import java.util.Map;

/**
 * Which team each actor who could be crewing a seat is on: the one allegiance the game already has.
 *
 * <p>Issue #224 does not invent factions. A Minecraft server already lets an operator put players on
 * scoreboard teams, and a crew on the same team as the observer's crew is the one "friendly" the
 * server can state without inventing a system to state it. The adapter reads the scoreboard; this
 * port keeps that engine type out of the domain.
 *
 * <p>Read once per {@link IffAssessor#refresh}, so an implementation may walk the online players.
 */
@FunctionalInterface
@CalledOn(ThreadRole.GAME)
public interface ActorTeams {

    /** Nobody is on a team: nothing reads as friendly by allegiance. */
    ActorTeams NONE = Map::of;

    /**
     * The team of every actor that has one.
     *
     * @return actor to team name; an actor on no team is absent
     */
    Map<ActorKey, String> teams();
}
