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
import java.util.Objects;
import java.util.Optional;

/**
 * Which air a player breathes (ADR-0107 D2).
 *
 * <p>Aboard a ship, it is the air of the compartment their <i>head</i> is in — ADR-0034's
 * pressure and oxygen, judged by {@link Breathability}. Outside every compartment, on an open
 * deck or in open space, it is the dimension's own air: breathable in a dimension with a sky,
 * none in {@code voidcraft:space}.
 *
 * <p>Two cases are answered "breathable" deliberately: a hull whose rooms are not published yet,
 * and a published room with no status yet. Both are the server's bookkeeping catching up with a
 * ship that has just assembled or loaded, a few ticks at most, and killing a crew for that window
 * would make the server's latency their cause of death.
 */
public final class CrewAir {

    /** The atmosphere systems' answers this needs, so it does not hold the systems themselves. */
    public interface Rooms {

        /**
         * @param ship a ship
         * @return its published compartment lookup, or empty when none is published yet
         */
        Optional<CompartmentLookup> lookup(ShipKey ship);

        /**
         * @param ship the ship
         * @param compartment one of its compartments
         * @return the compartment's current atmosphere, or empty when it has none yet
         */
        Optional<CompartmentAtmosphereStatus> status(ShipKey ship, CompartmentId compartment);
    }

    private final ShipStatePort frames;
    private final Rooms rooms;

    /**
     * @param frames where each ship is, to take a head into its frame
     * @param rooms the published compartments and their atmospheres
     */
    public CrewAir(ShipStatePort frames, Rooms rooms) {
        this.frames = Objects.requireNonNull(frames, "frames");
        this.rooms = Objects.requireNonNull(rooms, "rooms");
    }

    /**
     * @param aboard the ship carrying the player, if any
     * @param eye the player's eye, in world coordinates, as the server holds it
     * @param openAirIsVacuum whether the dimension's own air is vacuum: true in voidcraft:space
     * @return whether the player can breathe without a sealed suit
     */
    public boolean breathable(Optional<ShipHandle> aboard, WorldPoint eye, boolean openAirIsVacuum) {
        Objects.requireNonNull(aboard, "aboard");
        Objects.requireNonNull(eye, "eye");
        if (aboard.isEmpty()) {
            return !openAirIsVacuum;
        }
        ShipKey ship = aboard.get().ship();
        Optional<CompartmentLookup> lookup = rooms.lookup(ship);
        ShipResult<ShipFrame> frame = frames.frameOf(aboard.get());
        if (lookup.isEmpty() || !frame.isAvailable()) {
            return true;
        }
        Optional<CompartmentId> room =
                lookup.get().compartmentAt(frame.orElseThrow().toModel(eye).containingCell());
        if (room.isEmpty()) {
            return !openAirIsVacuum;
        }
        return rooms.status(ship, room.get())
                .map(status -> Breathability.isBreathable(status.pressurePascals(), status.oxygenFraction()))
                .orElse(true);
    }
}
