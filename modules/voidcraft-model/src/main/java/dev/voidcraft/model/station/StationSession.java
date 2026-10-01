package dev.voidcraft.model.station;

import dev.voidcraft.model.actor.ActorKey;
import dev.voidcraft.model.ship.ShipKey;
import java.util.Objects;

/**
 * One operator seated at one station.
 *
 * <p>The actor is the resolved identity, never a wire claim: {@link ActorKey}'s own contract is
 * that "the envelope carries a claim, and the authenticated session is what resolves it". A
 * command envelope names a {@link SessionKey}; this record is what the server looks up to learn
 * who that is, which ship they crew, and what role they are seated in.
 *
 * <p>Sessions carry no actor kind. Automation, NPC crew, and enemy command logic open a session
 * exactly like a player and are validated on identical terms; the only permitted differences are
 * transport, authentication, and rate policy, none of which live here.
 *
 * @param key the session and incarnation
 * @param actor the resolved actor
 * @param ship the ship crewed
 * @param station the seat
 * @param role the seat's role, copied at open so a rebind cannot silently widen a live session
 * @param access how the operator reaches the station
 * @param state the session lifecycle
 * @param openedTick when the incarnation opened
 * @param lastActiveTick the last tick the session was seen or submitted
 */
public record StationSession(
        SessionKey key,
        ActorKey actor,
        ShipKey ship,
        StationId station,
        StationRole role,
        StationAccessMode access,
        SessionState state,
        long openedTick,
        long lastActiveTick) {

    public StationSession {
        Objects.requireNonNull(key, "key");
        Objects.requireNonNull(actor, "actor");
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(station, "station");
        Objects.requireNonNull(role, "role");
        Objects.requireNonNull(access, "access");
        Objects.requireNonNull(state, "state");
        if (openedTick < 0L) {
            throw new IllegalArgumentException("opened tick must not be negative, got " + openedTick);
        }
        if (lastActiveTick < openedTick) {
            throw new IllegalArgumentException(
                    "last active tick " + lastActiveTick + " precedes open tick " + openedTick);
        }
    }

    /**
     * Whether the server itself holds this seat ({@link StationAccessMode#SERVER}): ENGAGE ALL's crew, a
     * course kept for a pilot who left, a scripted scenario crew, a developer command. Such a seat has no
     * body and no screen, so no per-seat channel delivers what it knows or is answered to a player, even one
     * who shares its actor (task #53).
     *
     * @return true for a server seat
     */
    public boolean serverSeat() {
        return access == StationAccessMode.SERVER;
    }

    /**
     * This session at a later tick.
     *
     * @param tick the observing tick
     * @return the refreshed session
     */
    public StationSession seenAt(long tick) {
        return tick <= lastActiveTick
                ? this
                : new StationSession(
                        key, actor, ship, station, role, access, state, openedTick, tick);
    }

    /**
     * This session in another lifecycle state.
     *
     * @param next the new state
     * @param tick the transition tick
     * @return the transitioned session
     */
    public StationSession in(SessionState next, long tick) {
        Objects.requireNonNull(next, "next");
        return new StationSession(
                key,
                actor,
                ship,
                station,
                role,
                access,
                next,
                openedTick,
                Math.max(tick, lastActiveTick));
    }
}
