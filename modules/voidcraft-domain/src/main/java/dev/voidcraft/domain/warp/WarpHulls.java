package dev.voidcraft.domain.warp;

import dev.voidcraft.domain.warp.WarpCrew.Hull;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.warp.Warp.State;
import java.util.HashMap;
import java.util.Iterator;
import java.util.Map;
import java.util.Optional;

/**
 * The hulls {@link WarpCrew} judges players against, allowing for what the server reads late (ADR-0171 Amendment 7),
 * so that nobody aboard is told they left because a number was a few ticks old:
 *
 * <ul>
 * <li>A client places its player through its own view of her, about four ticks old on the reference run (ADR-0079
 * Amendment 1), so while she flies a crew member is read that far aft of where they stand. Her bubble is that much
 * larger while she flies and for {@link #LAG_TICKS} after she stops: exactly her bubble at rest, and so for the last
 * two and three quarter seconds of a spin-up, which holds her still.
 * <li>Her pose may go unpublished for a tick or two while the engine is busy. The last one stands for
 * {@link #MEMORY_TICKS}; after that she is not there and nobody is aboard her. A ship in transit holds her crew
 * whatever their positions read, so for her {@link #lost} says when that ends.
 * </ul>
 *
 * <p>Not thread safe; the server thread owns it.
 */
public final class WarpHulls {

    /** Ticks behind her that a player's position may be read. */
    public static final int LAG_TICKS = 5;
    /** Ticks a hull is remembered after her pose was last published. */
    public static final int MEMORY_TICKS = 5;

    private static final double TICKS_PER_SECOND = 20;

    /** What was last seen of one hull: her pose, when, and the last slack she flew with, and when. */
    private record Seen(Hull hull, long at, double flying, long flyingAt) { }

    private final Map<ShipKey, Seen> seen = new HashMap<>();
    /** The tick each ship in transit was first not answered for, while she still is not. */
    private final Map<ShipKey, Long> missing = new HashMap<>();

    /**
     * @param ship a ship
     * @param now the server tick
     * @param published her hull as published this tick, if it was
     * @param speed her speed, m/s
     * @return the hull to judge players against, empty when she has not been there for a while
     */
    public Optional<Hull> observe(ShipKey ship, long now, Optional<Hull> published, double speed) {
        Seen before = seen.get(ship);
        if (published.isEmpty()) {
            return before == null || now - before.at() > MEMORY_TICKS ? Optional.empty() : Optional.of(before.hull());
        }
        double lag = speed * LAG_TICKS / TICKS_PER_SECOND;
        double flying = lag;
        long flyingAt = now;
        if (before != null && before.flying() > lag && now - before.flyingAt() < LAG_TICKS) {
            flying = before.flying();
            flyingAt = before.flyingAt();
        }
        Hull hull = new Hull(published.get().frame(), published.get().extent(), flying);
        seen.put(ship, new Seen(hull, now, flying, flyingAt));
        return Optional.of(hull);
    }

    /**
     * Whether a ship in the corridor, or being taken out of it, is not there any more: deleted, or no longer active.
     * Her riders are hers by her roster and not by where they stand, so without this they would be told of her tunnel
     * for as long as they stay online. Asked once a tick; where she is has then to be observed again, as after a crash.
     *
     * @param ship a ship
     * @param now the server tick
     * @param state where her drive is
     * @param answered whether the engine has her pose, or is moving her
     * @return true once she has not been answered for longer than {@link #MEMORY_TICKS}
     */
    public boolean lost(ShipKey ship, long now, State state, boolean answered) {
        if (answered || state != State.TRANSIT && state != State.DROPPING_OUT && state != State.ARRIVING) {
            missing.remove(ship);
            return false;
        }
        return now - missing.computeIfAbsent(ship, ignored -> now) >= MEMORY_TICKS;
    }

    /**
     * The engine is moving her, so where she was says nothing about where she will be.
     *
     * @param ship the ship
     */
    public void forget(ShipKey ship) {
        seen.remove(ship);
    }

    /**
     * Drops the hulls that are no longer observed, so the memory does not grow with every ship there ever was.
     *
     * @param now the server tick
     */
    public void sweep(long now) {
        for (Iterator<Seen> it = seen.values().iterator(); it.hasNext();) {
            if (now - it.next().at() > MEMORY_TICKS) {
                it.remove();
            }
        }
    }
}
