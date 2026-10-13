package dev.voidcraft.domain.match;

import dev.voidcraft.model.actor.ActorKey;
import dev.voidcraft.model.ship.ShipKey;
import java.util.Objects;
import java.util.Optional;

/**
 * Which side each match ship is on, and which ship each match crew member crews (Issue #314, ADR-0120 D5): the one
 * allegiance IFF, damage protection, station access and ENGAGE ALL derive from while a match owns a ship.
 *
 * <p><b>Sides belong to ships.</b> A ship is on a side because the match built her for it; a player or an NPC is on a
 * side only because they crew one of that side's ships. A server seat ({@code StationAccessMode.SERVER}) sitting at a
 * ship's console acts for that ship, so it is on her side without being listed here.
 *
 * <p><b>Outside a match nothing here answers.</b> A ship no match owns has no side, and every reader falls back to
 * exactly what it did before #314: IFF to conduct and scoreboard teams, protection to the claim file, stations to the
 * descriptor, residency and proximity checks.
 *
 * <p>Server state only. Every query is a hash lookup on an immutable snapshot, so no single query sees half a write.
 * A verdict that asks two questions (the victim's side, then the shooter's) may read two snapshots if a write lands
 * between them; every write today is on the game thread, where verdicts are made too, and a clear landing between
 * them can only turn an answer into a refusal ({@code NOT_IN_MATCH}), never into an allow.
 */
public interface MatchSides {

    /** No match: no ship has a side and nobody crews one. */
    MatchSides NONE = new MatchSides() {
        @Override
        public Optional<SideId> sideOf(ShipKey ship) {
            return Optional.empty();
        }

        @Override
        public Optional<ShipKey> crewShipOf(ActorKey actor) {
            return Optional.empty();
        }
    };

    /**
     * @param ship a ship
     * @return her side, while a match owns her
     */
    Optional<SideId> sideOf(ShipKey ship);

    /**
     * @param actor a player or NPC
     * @return the match ship they crew, while they are assigned to one
     */
    Optional<ShipKey> crewShipOf(ActorKey actor);

    /**
     * @param ship a ship
     * @return whether a match owns her
     */
    default boolean owns(ShipKey ship) {
        return sideOf(ship).isPresent();
    }

    /**
     * @param actor a player or NPC
     * @return the side of the ship they crew, while they crew one
     */
    default Optional<SideId> sideOfCrew(ActorKey actor) {
        return crewShipOf(actor).flatMap(this::sideOf);
    }

    /**
     * Whether two ships are on the same side of a match. A ship no match owns is on no side, so this is false for any
     * pair with such a ship in it.
     *
     * @param a one ship
     * @param b another
     * @return true only when a match owns both and assigned them one side
     */
    default boolean sameSide(ShipKey a, ShipKey b) {
        Objects.requireNonNull(b, "b");
        Optional<SideId> side = sideOf(a);
        return side.isPresent() && side.equals(sideOf(b));
    }

    /**
     * Whether an actor is the crew of a ship (ADR-0120 D5: a console is offered only to the crew of its own ship).
     * Answers true for every ship no match owns, because outside a match there is no crew list to check.
     *
     * @param ship the ship whose console is asked for
     * @param actor who asks
     * @return true when the ship is not a match ship, or the actor crews her
     */
    default boolean admits(ShipKey ship, ActorKey actor) {
        Objects.requireNonNull(actor, "actor");
        return !owns(ship) || crewShipOf(actor).filter(ship::equals).isPresent();
    }
}
