package dev.voidcraft.bootstrap.gravity;

import dev.voidcraft.adapter.vs.VsHeldCrew;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Players whose connection has closed, by what held them (ADR-0079 Amendment 6): they are saved after everything else
 * about them is forgotten.
 *
 * <p>The connection closes on a network thread, so a player may be noted here at any point of a server tick.
 *
 * @param <P> a player, as the object the server has for this visit: whoever returns is another one
 */
final class LeavingCrew<P> {

    private final Map<P, Optional<VsHeldCrew.Hold>> left = new ConcurrentHashMap<>();

    /**
     * A player's connection has closed.
     *
     * @param player the player
     * @param hold what held them, empty when nothing did
     */
    void left(P player, Optional<VsHeldCrew.Hold> hold) {
        left.put(player, hold);
    }

    /**
     * @param player a player
     * @return what held them when they left, empty when nothing did or they have not left
     */
    Optional<VsHeldCrew.Hold> of(P player) {
        return left.getOrDefault(player, Optional.empty());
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
        left.keySet().retainAll(online);
        return online.stream().filter(player -> !left.containsKey(player)).toList();
    }
}
