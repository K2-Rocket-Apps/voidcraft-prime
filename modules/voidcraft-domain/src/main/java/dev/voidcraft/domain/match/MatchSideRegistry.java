package dev.voidcraft.domain.match;

import dev.voidcraft.model.actor.ActorKey;
import dev.voidcraft.model.ship.ShipKey;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * The server's one {@link MatchSides}: written by the match runtime as it builds its ships and assigns its crew, and
 * emptied by its reset (Issue #314).
 *
 * <p>One writer (the game thread) and many readers: every write publishes a new immutable snapshot, so a reader on
 * another thread never sees half a write (see {@link MatchSides} for what two consecutive reads may see). Bounded by
 * what a match holds: at most {@link #MAX_SHIPS} ships and {@link #MAX_CREW} crew, and a write past either is refused.
 */
public final class MatchSideRegistry implements MatchSides {

    /** ADR-0120 D2 allows four hulls; room for more without letting a defect grow it without bound. */
    public static final int MAX_SHIPS = 16;
    /** ADR-0120 D2 allows 32 seats; room for humans and NPCs both, and for standby crew. */
    public static final int MAX_CREW = 256;

    private record Snapshot(Map<ShipKey, SideId> sides, Map<ActorKey, ShipKey> crew) {
        static final Snapshot EMPTY = new Snapshot(Map.of(), Map.of());
    }

    private volatile Snapshot snapshot = Snapshot.EMPTY;
    private final List<MatchSideListener> listeners = new CopyOnWriteArrayList<>();

    /**
     * Adds a listener told, on the calling thread and after the change, when a ship is sided or sides are cleared.
     *
     * @param listener the listener
     */
    public void addListener(MatchSideListener listener) {
        listeners.add(Objects.requireNonNull(listener, "listener"));
    }

    @Override
    public Optional<SideId> sideOf(ShipKey ship) {
        return Optional.ofNullable(snapshot.sides().get(Objects.requireNonNull(ship, "ship")));
    }

    @Override
    public Optional<ShipKey> crewShipOf(ActorKey actor) {
        return Optional.ofNullable(snapshot.crew().get(Objects.requireNonNull(actor, "actor")));
    }

    /**
     * Puts a ship on a side. A ship's side never changes during a match, so assigning her another one is refused.
     *
     * @param ship the ship the match built
     * @param side her side
     * @throws IllegalStateException when she is already on another side, or the registry is full
     */
    public synchronized void assignShip(ShipKey ship, SideId side) {
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(side, "side");
        Snapshot current = snapshot;
        SideId held = current.sides().get(ship);
        if (side.equals(held)) {
            return;
        }
        if (held != null) {
            throw new IllegalStateException("ship#" + ship.value() + " is already on side " + held);
        }
        if (current.sides().size() >= MAX_SHIPS) {
            throw new IllegalStateException("at most " + MAX_SHIPS + " ships may hold a side");
        }
        Map<ShipKey, SideId> sides = new LinkedHashMap<>(current.sides());
        sides.put(ship, side);
        snapshot = new Snapshot(Map.copyOf(sides), current.crew());
        for (MatchSideListener listener : listeners) {
            listener.onShipSided(ship);
        }
    }

    /**
     * Makes an actor the crew of one match ship, and of no other: assigning them again moves them.
     *
     * @param actor the player or NPC
     * @param ship the match ship they crew
     * @throws IllegalStateException when the ship has no side, or the registry is full
     */
    public synchronized void assignCrew(ActorKey actor, ShipKey ship) {
        Objects.requireNonNull(actor, "actor");
        Objects.requireNonNull(ship, "ship");
        Snapshot current = snapshot;
        if (!current.sides().containsKey(ship)) {
            throw new IllegalStateException("ship#" + ship.value() + " is on no side; crew only a match ship");
        }
        if (ship.equals(current.crew().get(actor))) {
            return;
        }
        if (!current.crew().containsKey(actor) && current.crew().size() >= MAX_CREW) {
            throw new IllegalStateException("at most " + MAX_CREW + " actors may crew match ships");
        }
        Map<ActorKey, ShipKey> crew = new LinkedHashMap<>(current.crew());
        crew.put(actor, ship);
        snapshot = new Snapshot(current.sides(), Map.copyOf(crew));
    }

    /**
     * Takes an actor off whatever ship they crew.
     *
     * @param actor the player or NPC
     * @return whether they crewed one
     */
    public synchronized boolean dismissCrew(ActorKey actor) {
        Objects.requireNonNull(actor, "actor");
        Snapshot current = snapshot;
        if (!current.crew().containsKey(actor)) {
            return false;
        }
        Map<ActorKey, ShipKey> crew = new LinkedHashMap<>(current.crew());
        crew.remove(actor);
        snapshot = new Snapshot(current.sides(), Map.copyOf(crew));
        return true;
    }

    /**
     * Forgets every side and every crew assignment: the match's reset, before its ships are deleted.
     *
     * @return how many ships held a side
     */
    public synchronized int clear() {
        Set<ShipKey> released = Set.copyOf(snapshot.sides().keySet());
        snapshot = Snapshot.EMPTY;
        if (!released.isEmpty()) {
            for (MatchSideListener listener : listeners) {
                listener.onSidesCleared(released);
            }
        }
        return released.size();
    }

    /** @return how many ships hold a side */
    public int ships() {
        return snapshot.sides().size();
    }

    /** @return how many actors crew a match ship */
    public int crew() {
        return snapshot.crew().size();
    }
}
