package dev.voidcraft.domain.vessel;

import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockRegion;
import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.thread.CalledOn;
import dev.voidcraft.model.thread.ThreadRole;
import java.util.Optional;

/**
 * The engine-specific half of building a ship from content (ADR-0111 D4): putting a ship into the world, naming it,
 * finding it again by that name, and taking it out.
 *
 * <p>It sits beside the Ship API and not in it. ADR-0006 left {@code createShip} out of the Ship API because no adapter
 * could implement it; one now can, by driving the engine's assembler item, but that is engine knowledge and stays in
 * one adapter class. Everything the spawner does to a ship after it exists goes through the Ship API by
 * {@link ShipKey}, never through this port.
 *
 * <p>Nothing here names an engine type, and nothing loads a chunk.
 */
@CalledOn(ThreadRole.GAME)
public interface ShipConstructionPort {

    /**
     * Whether a hull's volume is fit to build into. Never loads a chunk: a chunk that is not resident answers
     * {@link SiteReport.Kind#NOT_RESIDENT}.
     *
     * @param dimension the dimension
     * @param hullVolume the world blocks the turned template will occupy, plus the margin the caller wants kept clear
     * @param plateFootprint the world blocks of the 7x7 plate, which must be air and not claimed by any ship
     * @return the first thing wrong, or a clear site
     */
    SiteReport inspectSite(DimensionKey dimension, BlockRegion hullVolume, BlockRegion plateFootprint);

    /**
     * Builds the 7x7 plate around {@code plateCentre}, has the engine assemble it into a ship, and sets {@code label}
     * on that ship in the same call, so that no tick sees the ship without it. At most one ship is created. On a
     * refusal the world is put back where the port can.
     *
     * @param dimension the dimension
     * @param plateCentre the world block the plate is built around
     * @param label the ship's recovery tag ({@code VesselLabel})
     * @return what was built
     * @throws ShipConstructionException when the engine declined, or the label could not be set
     */
    AssembledPlate assemble(DimensionKey dimension, BlockCell plateCentre, String label)
            throws ShipConstructionException;

    /**
     * @param plate what {@link #assemble} returned
     * @return the ship's key once Voidcraft has discovered it; empty before
     */
    Optional<ShipKey> shipOf(AssembledPlate plate);

    /**
     * @param label a vessel label
     * @return every ship carrying exactly that label, by current key, and how many carry it that Voidcraft has not yet
     *     discovered
     */
    Labelled shipsLabelled(String label);

    /**
     * @param ship a ship
     * @return whether any player is aboard, by the rule station proximity uses
     */
    boolean crewAboard(ShipKey ship);

    /**
     * Deletes the ship through the engine's own command.
     *
     * @param ship the ship
     * @return whether it is gone; deleting a ship that is not there is gone
     */
    boolean delete(ShipKey ship);
}
