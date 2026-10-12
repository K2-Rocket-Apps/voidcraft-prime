package dev.voidcraft.model.crew;

import dev.voidcraft.model.actor.ActorKey;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.station.StationDescriptor;
import java.util.List;
import java.util.Objects;

/**
 * Everything a crew actor is allowed to know when it plans an action (ADR-0112 D7).
 *
 * <p>Assembled per actor from bounded, entitled reads: the ship's consoles of the roles the actor holds (what a
 * crew member could walk up to), and the contacts its own seats were told. When the ship is not loaded the
 * view is empty and {@code loaded} is false: nothing about an unloaded ship is offered as current.
 *
 * @param actor who is looking
 * @param ship their ship
 * @param loaded whether the ship is loaded and active
 * @param stations the consoles of the actor's roles, in station order
 * @param contacts what the actor's own seats were told, at most {@link #MAX_CONTACTS}
 * @param tick when the view was taken
 */
public record CrewView(
        ActorKey actor, ShipKey ship, boolean loaded, List<StationDescriptor> stations, List<CrewContact> contacts,
        long tick) {

    /** The most contacts a view carries. */
    public static final int MAX_CONTACTS = 32;

    public CrewView {
        Objects.requireNonNull(actor, "actor");
        Objects.requireNonNull(ship, "ship");
        stations = List.copyOf(Objects.requireNonNull(stations, "stations"));
        contacts = List.copyOf(Objects.requireNonNull(contacts, "contacts"));
        if (contacts.size() > MAX_CONTACTS) {
            throw new IllegalArgumentException("a crew view carries at most " + MAX_CONTACTS + " contacts");
        }
        if (!loaded && (!stations.isEmpty() || !contacts.isEmpty())) {
            throw new IllegalArgumentException("an unloaded ship's view is empty");
        }
    }

    /**
     * The view of a ship that is not loaded.
     *
     * @param actor who is looking
     * @param ship their ship
     * @param tick when
     * @return an empty view
     */
    public static CrewView unloaded(ActorKey actor, ShipKey ship, long tick) {
        return new CrewView(actor, ship, false, List.of(), List.of(), tick);
    }
}
