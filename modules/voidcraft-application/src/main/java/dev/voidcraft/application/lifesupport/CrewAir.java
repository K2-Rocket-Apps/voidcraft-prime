package dev.voidcraft.application.lifesupport;

import dev.voidcraft.domain.ship.ShipStatePort;
import dev.voidcraft.model.atmosphere.CompartmentAtmosphereStatus;
import dev.voidcraft.model.atmosphere.CompartmentId;
import dev.voidcraft.model.atmosphere.CompartmentLookup;
import dev.voidcraft.model.fault.ShipResult;
import dev.voidcraft.model.lifesupport.Breathability;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.ShipFrame;
import dev.voidcraft.model.space.WorldPoint;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * Which air a player breathes (ADR-0107 D2).
 *
 * <p><b>Only voidcraft:space has no air.</b> Anywhere else every player breathes, whatever the gas
 * model says about a compartment: ADR-0034 treats a hull's exterior as vacuum in every dimension, so
 * a room sealed on a ship parked in the overworld starts empty, and a review found that would
 * suffocate the builder. The owner ruled vacuum kills only in space.
 *
 * <p>In space, aboard a ship, a player breathes from <b>any cell their body overlaps</b> that is a
 * compartment with breathable air ({@link Breathability}); the caller passes those cells' points.
 * A single eye cell was not enough: a review found an eye in a pressure door — a connector, in no
 * compartment — read as vacuum between two pressurised rooms. Outside every compartment, and not
 * aboard anything, it is vacuum.
 *
 * <p>{@link Air#UNKNOWN} is answered while a hull's rooms or their gas are not known yet — a ship
 * that has just assembled, loaded or come back after a restart. The caller decides how long to
 * extend the benefit of the doubt, so that a ship that never classifies is not free air forever.
 */
public final class CrewAir {

    /** What a player breathes this tick. */
    public enum Air {
        /** Breathable air: no harm. */
        BREATHABLE,
        /** No breathable air. */
        VACUUM,
        /** The server does not know yet. */
        UNKNOWN
    }

    /** The atmosphere systems' answers this needs, so it does not hold the systems themselves. */
    public interface Rooms {

        /**
         * @param ship a ship
         * @return its compartment lookup, or empty while its rooms or their gas are not yet known
         */
        Optional<CompartmentLookup> lookup(ShipKey ship);

        /**
         * @param ship the ship
         * @param compartment one of its compartments
         * @return the compartment's current atmosphere, or empty when it has none yet
         */
        Optional<CompartmentAtmosphereStatus> status(ShipKey ship, CompartmentId compartment);
    }

    /**
     * What a player breathes, and where from.
     *
     * @param air breathable, vacuum, or not known yet
     * @param ship the ship whose compartment they breathe from, when {@code room} is present
     * @param room the compartment whose air they breathe, present only when it is breathable
     */
    public record Reading(Air air, Optional<ShipKey> ship, Optional<CompartmentId> room) {

        static final Reading OPEN_AIR = new Reading(Air.BREATHABLE, Optional.empty(), Optional.empty());
        static final Reading NONE = new Reading(Air.VACUUM, Optional.empty(), Optional.empty());
        static final Reading NOT_KNOWN = new Reading(Air.UNKNOWN, Optional.empty(), Optional.empty());

        public Reading {
            Objects.requireNonNull(air, "air");
            Objects.requireNonNull(ship, "ship");
            Objects.requireNonNull(room, "room");
        }
    }

    private final ShipStatePort frames;
    private final Rooms rooms;

    /**
     * @param frames where each ship is, to take a body into its frame
     * @param rooms the published compartments and their atmospheres
     */
    public CrewAir(ShipStatePort frames, Rooms rooms) {
        this.frames = Objects.requireNonNull(frames, "frames");
        this.rooms = Objects.requireNonNull(rooms, "rooms");
    }

    /**
     * @param aboard the ship carrying the player, if any
     * @param body points inside the player's body, in world coordinates, as the server holds them —
     *     the eye and the corners of their box
     * @param inSpace whether open air is unbreathable here: voidcraft:space, or an airless planet surface (ADR-0176)
     * @return what they breathe
     */
    public Air air(Optional<ShipHandle> aboard, List<WorldPoint> body, boolean inSpace) {
        return breathe(aboard, body, inSpace).air();
    }

    /**
     * As {@link #air}, and which compartment the air comes from, so the caller can charge that
     * compartment for the oxygen breathed (ADR-0107 D5).
     *
     * @param aboard the ship carrying the player, if any
     * @param body points inside the player's body, in world coordinates
     * @param inSpace whether open air is unbreathable here: voidcraft:space, or an airless planet surface (ADR-0176)
     * @return what they breathe, and from where
     */
    public Reading breathe(Optional<ShipHandle> aboard, List<WorldPoint> body, boolean inSpace) {
        Objects.requireNonNull(aboard, "aboard");
        Objects.requireNonNull(body, "body");
        if (!inSpace) {
            return Reading.OPEN_AIR;
        }
        if (aboard.isEmpty()) {
            return Reading.NONE;
        }
        ShipKey ship = aboard.get().ship();
        Optional<CompartmentLookup> lookup = rooms.lookup(ship);
        ShipResult<ShipFrame> frame = frames.frameOf(aboard.get());
        if (lookup.isEmpty() || !frame.isAvailable()) {
            return Reading.NOT_KNOWN;
        }
        boolean unknown = false;
        for (WorldPoint point : body) {
            Optional<CompartmentId> room =
                    lookup.get().compartmentAt(frame.orElseThrow().toModel(point).containingCell());
            if (room.isEmpty()) {
                continue;
            }
            Optional<CompartmentAtmosphereStatus> status = rooms.status(ship, room.get());
            if (status.isEmpty()) {
                unknown = true;
            } else if (Breathability.isBreathable(status.get().pressurePascals(), status.get().oxygenFraction())) {
                return new Reading(Air.BREATHABLE, Optional.of(ship), room);
            }
        }
        return unknown ? Reading.NOT_KNOWN : Reading.NONE;
    }
}
