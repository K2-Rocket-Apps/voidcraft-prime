package dev.voidcraft.domain.warp;

import dev.voidcraft.domain.warp.WarpCrew.Bubble;
import dev.voidcraft.domain.warp.WarpCrew.Person;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.warp.Warp;
import dev.voidcraft.model.warp.Warp.EventKind;
import dev.voidcraft.model.warp.Warp.Sighting;
import java.util.Collection;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.function.LongSupplier;
import java.util.function.Predicate;

/**
 * Who sees a ship go to warp or come out of it, and what they are told of it (ADR-0171 Amendment 8). The runtime says
 * each tick which ships are about to go or come, and at once when one does; this answers which player is sent which
 * {@link Warp.Event}: everyone in the dimension within {@link #RANGE} metres who is not aboard her, from the moment
 * they can see it, however far on the picture is by then. A ship whose hull is hidden (cloaked or camouflaged) is told
 * to nobody, and one that hides herself while her picture is on takes it away with her.
 *
 * <p>Pure: it decides, and the runtime sends. Not thread safe; the server thread owns it.
 */
public final class WarpOnlookers {

    /** How far off it is told, metres. */
    public static final double RANGE = 16_000;
    /** How often the wait for a shot is told again, ticks: her field fills, and she moves. */
    public static final int RENEW_TICKS = 5;
    /** The most pictures one player is told of at once, the nearest: as many as a client keeps. */
    public static final int MAX_SHOWS = 8;
    /** How long after a shot someone who comes to see it is still told: as long as a client shows it. */
    public static final int DEPART_TICKS = 130;
    public static final int ARRIVE_TICKS = 160;

    /**
     * A ship that is about to go or to come.
     *
     * @param ship the ship
     * @param kind {@link EventKind#FORMING}, {@link EventKind#SPINNING_UP} or {@link EventKind#OPENING}
     * @param seen her hull: where she is, or where she will be
     * @param emergency whether she goes by the emergency override
     * @param moment how far on it is, as {@link Warp.Event} says
     */
    public record Waiting(ShipKey ship, EventKind kind, Sighting seen, boolean emergency, int moment) {
        public Waiting {
            Objects.requireNonNull(ship, "ship");
            Objects.requireNonNull(seen, "seen");
            if (!kind.waiting()) {
                throw new IllegalArgumentException(kind + " is no wait for a shot");
            }
        }
    }

    /** One event to send to one player. */
    public record Message(UUID player, Warp.Event event) { }

    /**
     * @param dimension the dimension ships warp in: nobody in another sees any of it
     * @param numbers where the pictures' numbers come from: they reach players, so they must say nothing
     */
    public WarpOnlookers(DimensionKey dimension, LongSupplier numbers) {
    }

    /**
     * A ship goes or comes, now.
     *
     * @param now the server tick
     * @param ship the ship
     * @param kind {@link EventKind#DEPART}, {@link EventKind#ARRIVE} or {@link EventKind#DROP_OUT}
     * @param seen her hull: as she was when she went, or as she is where she came out
     * @param emergency whether she goes by the emergency override, or was thrown out
     * @param hidden whether her hull is hidden: nobody is ever told of this shot then
     */
    public void shot(long now, ShipKey ship, EventKind kind, Sighting seen, boolean emergency, boolean hidden) {
    }

    /**
     * One round of events.
     *
     * @param now the server tick
     * @param people every player on the server
     * @param bubbles every ship a player might be aboard
     * @param waiting the ships about to go or to come now, all of them
     * @param hidden whether a ship's hull is hidden from whoever is not aboard her
     * @return the events to send, in order
     */
    public List<Message> tick(long now, Collection<Person> people, Collection<Bubble> bubbles,
            Collection<Waiting> waiting, Predicate<ShipKey> hidden) {
        return List.of();
    }

    /** A message could not be sent (the player's client is still joining): they have been told nothing. */
    public void unsent(Message message) {
    }
}
