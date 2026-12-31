package dev.voidcraft.bootstrap.gravity;

import dev.voidcraft.domain.gravity.CrewFooting;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Players whose connection has closed, by what held them (ADR-0079 Amendment 8): they are saved after everything else
 * about them is forgotten.
 *
 * <p>The connection closes on a network thread, so a player may be noted here at any point of a server tick.
 *
 * @param <P> a player, as the object the server has for this visit: whoever returns is another one
 */
final class LeavingCrew<P> {

    private record Visit(Optional<CrewFooting> hold, boolean closed) {
    }

    private final Map<P, Visit> visits = new ConcurrentHashMap<>();

    /** Publish the latest server-thread footing unless the connection already closed. */
    void remember(P player, Optional<CrewFooting> hold) {
        visits.compute(player, (key, old) -> old != null && old.closed() ? old : new Visit(hold, false));
    }

    /** Called by the network thread. No ship lookup or player ledger may be read here. */
    void closed(P player) {
        visits.compute(player, (key, old) -> new Visit(old == null ? Optional.empty() : old.hold(), true));
    }

    boolean gone(P player) {
        Visit visit = visits.get(player);
        return visit != null && visit.closed();
    }

    /**
     * A player's connection has closed.
     *
     * @param player the player
     * @param hold what held them, empty when nothing did
     */
    void left(P player, Optional<CrewFooting> hold) {
        visits.compute(player, (key, old) -> old != null && old.closed() ? old : new Visit(hold, true));
    }

    /**
     * @param player a player
     * @return what held them when they left, empty when nothing did or they have not left
     */
    Optional<CrewFooting> of(P player) {
        Visit visit = visits.get(player);
        return visit != null && visit.closed() ? visit.hold() : Optional.empty();
    }

    /**
     * A server tick begins. Whoever left stays on the server's list until it has saved them, a tick later when their
     * connection closed after it had looked at its connections: until then what held them is kept. They are not judged
     * again meanwhile, or whoever logs in under their name in the tick that takes them off the list would inherit a
     * hold no client was told of.
     *
     * @param online the players the server lists
     * @return the players there are to judge: those who have not left
     */
    List<P> here(List<P> online) {
        visits.keySet().retainAll(online);
        return online.stream().filter(player -> !gone(player)).toList();
    }
}
