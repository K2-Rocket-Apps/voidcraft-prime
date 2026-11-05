package dev.voidcraft.domain.transporter;

import dev.voidcraft.model.atmosphere.CompartmentId;
import dev.voidcraft.model.ship.ShipEpoch;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import java.util.Collection;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/**
 * Which rooms of a ship are known to whom (ADR-0155 D3, plan section 10.4). A compartment of a ship is disclosed to an
 * observer ship's side when a crew member of that side stood in it during this incarnation of the ship, when a deep
 * transporter scan held long enough reached it from outside, or when that side placed a recon beacon in it; a room
 * open to space is disclosed to everyone by the boarding rule that reads the topology. What is disclosed is the
 * room's identity, never its blocks.
 *
 * <p>Kept per incarnation: a ship whose epoch changes (rebuilt, restored under a new handle) starts unknown again.
 * Cleared for one ship when she is retired and for all at a match reset. Bounded: at most {@link #MAX_VISITORS}
 * visitors and {@link #MAX_SCANNERS} scanning ships are kept for each room. Server thread only.
 */
public final class InteriorDisclosure {

    /** The most visitors one room remembers. */
    public static final int MAX_VISITORS = 16;
    /** The most observer ships one room remembers having been scanned by. */
    public static final int MAX_SCANNERS = 16;
    /** The most rooms one ship remembers anything of. */
    public static final int MAX_ROOMS = 1_024;

    /** Why a room is known. */
    public enum Cause {
        /** A crew member of the observer's side stood in it. */
        VISITED,
        /** A deep transporter scan held long enough reached it. */
        SCANNED,
        /** The observer's side placed a recon beacon in it. */
        BEACON
    }

    private final TransportCrew crew;
    private final TransportAffiliation affiliation;
    private final Map<ShipKey, Incarnation> ships = new HashMap<>();

    /**
     * @param crew who is crew of which ship
     * @param affiliation who is friendly to whom
     */
    public InteriorDisclosure(TransportCrew crew, TransportAffiliation affiliation) {
        this.crew = Objects.requireNonNull(crew, "crew");
        this.affiliation = Objects.requireNonNull(affiliation, "affiliation");
    }

    /**
     * A person stood in a room of a ship.
     *
     * @param ship the ship, with her epoch
     * @param room the room
     * @param person who stood there
     */
    public void visited(ShipHandle ship, CompartmentId room, UUID person) {
        Objects.requireNonNull(person, "person");
        Room known = room(ship, room);
        if (known != null && known.visitors.size() < MAX_VISITORS) {
            known.visitors.add(person);
        }
    }

    /**
     * A deep scan from an observer ship reached rooms of a ship.
     *
     * @param ship the scanned ship
     * @param observer the scanning ship
     * @param rooms the rooms reached
     */
    public void scanned(ShipHandle ship, ShipKey observer, Collection<CompartmentId> rooms) {
        Objects.requireNonNull(observer, "observer");
        for (CompartmentId id : rooms) {
            Room known = room(ship, id);
            if (known != null && known.scanners.size() < MAX_SCANNERS) {
                known.scanners.add(observer);
            }
        }
    }

    /**
     * An observer ship's side placed a recon beacon in a room.
     *
     * @param ship the ship it stands in
     * @param observer the ship whose side placed it
     * @param room the room
     */
    public void beacon(ShipHandle ship, ShipKey observer, CompartmentId room) {
        Objects.requireNonNull(observer, "observer");
        Room known = room(ship, room);
        if (known != null && known.beacons.size() < MAX_SCANNERS) {
            known.beacons.add(observer);
        }
    }

    /**
     * @param observer the observing ship
     * @param ship the observed ship, with her epoch
     * @param room a room of hers
     * @return why that room is known to the observer's side; empty when it is not
     */
    public Set<Cause> causes(ShipKey observer, ShipHandle ship, CompartmentId room) {
        Objects.requireNonNull(observer, "observer");
        Objects.requireNonNull(room, "room");
        Set<Cause> causes = EnumSet.noneOf(Cause.class);
        Incarnation incarnation = ships.get(ship.ship());
        if (incarnation == null || !incarnation.epoch.equals(ship.epoch())) {
            return causes;
        }
        Room known = incarnation.rooms.get(room);
        if (known == null) {
            return causes;
        }
        for (UUID visitor : known.visitors) {
            if (sideCrew(visitor, observer)) {
                causes.add(Cause.VISITED);
                break;
            }
        }
        for (ShipKey scanner : known.scanners) {
            if (sameSide(observer, scanner)) {
                causes.add(Cause.SCANNED);
                break;
            }
        }
        for (ShipKey placer : known.beacons) {
            if (sameSide(observer, placer)) {
                causes.add(Cause.BEACON);
                break;
            }
        }
        return causes;
    }

    /**
     * @param observer the observing ship
     * @param ship the observed ship
     * @param room a room of hers
     * @return whether that room is known to the observer's side
     */
    public boolean disclosed(ShipKey observer, ShipHandle ship, CompartmentId room) {
        return !causes(observer, ship, room).isEmpty();
    }

    /** @param ship a ship retired: what anyone knew of her is forgotten */
    public void forget(ShipKey ship) {
        ships.remove(ship);
    }

    /** A match reset: every side forgets every interior. */
    public void clear() {
        ships.clear();
    }

    private boolean sameSide(ShipKey observer, ShipKey other) {
        return observer.equals(other) || affiliation.friendly(observer, other) && affiliation.friendly(other, observer);
    }

    /**
     * Whether a person is crew of the observer's side. {@link TransportCrew} already answers by side during a match
     * (a match side's crew are crew of every ship of that side), and by damage claim outside one.
     */
    private boolean sideCrew(UUID person, ShipKey observer) {
        return crew.crew(person, observer);
    }

    private Room room(ShipHandle ship, CompartmentId id) {
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(id, "id");
        Incarnation incarnation = ships.get(ship.ship());
        if (incarnation == null || !incarnation.epoch.equals(ship.epoch())) {
            incarnation = new Incarnation(ship.epoch());
            ships.put(ship.ship(), incarnation);
        }
        Room room = incarnation.rooms.get(id);
        if (room == null) {
            if (incarnation.rooms.size() >= MAX_ROOMS) {
                return null;
            }
            room = new Room();
            incarnation.rooms.put(id, room);
        }
        return room;
    }

    private static final class Incarnation {
        private final ShipEpoch epoch;
        private final Map<CompartmentId, Room> rooms = new LinkedHashMap<>();

        private Incarnation(ShipEpoch epoch) {
            this.epoch = epoch;
        }
    }

    private static final class Room {
        private final Set<UUID> visitors = new LinkedHashSet<>();
        private final Set<ShipKey> scanners = new LinkedHashSet<>();
        private final Set<ShipKey> beacons = new LinkedHashSet<>();
    }
}
