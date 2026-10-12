package dev.voidcraft.domain.ship;

import dev.voidcraft.model.fault.ShipResult;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.space.ShipBlockSite;
import dev.voidcraft.model.space.WorldAabb;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.thread.CalledOn;
import dev.voidcraft.model.thread.ThreadRole;
import java.util.List;
import java.util.Optional;
import java.util.Set;

/**
 * Which ship, if any, a piece of the world belongs to.
 *
 * <p>This is the entry point for anything that starts in world space — a projectile, an explosion,
 * a player's reach, a sensor sweep — and needs to become ship-local before it can mean anything.
 *
 * <p><b>Only {@code ACTIVE} ships are ever returned</b>, from either method. That is what contains
 * a scaled ship here: {@code UNSUPPORTED_SHIP_SCALE} is {@code FATAL_FOR_SHIP}, so detecting it
 * quarantines the ship as {@code MISSING} in the same tick, and a locator that only reports
 * {@code ACTIVE} ships cannot then hand anyone a handle whose frame nobody is allowed to use.
 * Neither method has a fault channel — an absent answer is a normal one here — so the containment
 * has to come from the lifecycle rather than from a return value, and it does.
 */
@CalledOn(ThreadRole.GAME)
public interface ShipLocatorPort {

    /**
     * Active ship incarnations available for geometry whose bounds extend beyond the hull.
     * A shield bubble can project hundreds of metres past a capital hull's bounding box, so
     * a hull intersection query cannot discover every shield the path crosses.
     */
    default Set<ShipHandle> activeShips() {
        return Set.of();
    }

    /**
     * The ship whose shipyard claim owns the chunk containing a world position.
     *
     * <p><b>A claim is not occupancy, and the name says so on purpose.</b> ADR-0001 recorded that
     * Valkyrien Skies' managing-block and managing-chunk lookups answer "which ship owns this
     * shipyard chunk", not "there is a block of that ship here". A consumer that treats a non-empty
     * answer as a hit will register hits on empty air inside a ship's bounding volume. The correct
     * follow-up is always to convert the point with {@link ShipStatePort#frameOf} and sample the
     * cell.
     *
     * <p>Returning empty is a normal answer meaning "this is ordinary world, not a ship", which is
     * why it is an {@link Optional} rather than a fault: nothing went wrong.
     *
     * @param dimension the dimension the point was measured in
     * @param point the world position
     * @return the owning ship, or empty
     */
    Optional<ShipHandle> shipManagingChunkAt(DimensionKey dimension, WorldPoint point);

    /**
     * The ship that owns a block the level itself stores at a given cell, and that block's
     * ship-local cell.
     *
     * <p><b>This is not {@link #shipManagingChunkAt} with an integer argument, and confusing the
     * two is the defect this method exists to make unrepresentable.</b> That method starts from a
     * world-space metre reading — a projectile, an explosion, a player's reach — and has to work
     * out which ship's volume currently contains it. This one starts from a coordinate a level
     * already holds a block at, which for a block belonging to a ship is a
     * {@link dev.voidcraft.model.space.CoordinateSpace#BLOCK} coordinate in that ship's own
     * authoring region, not a world one. A block entity, a chunk scan, or anything else that reads
     * a position out of the level holds the second kind, and on a real Valkyrien Skies ship the two
     * are tens of millions of blocks apart: the qualified fixture's shipyard sits at
     * {@code x = -28,669,955} while the ship floats at {@code x = 1997}. Handing a stored block
     * position to the world-space lookup therefore finds nothing, for every ship, always.
     *
     * <p>An implementation answers with the ship-local cell rather than making the caller assume
     * one, because which space a level stores a ship's blocks in is an engine fact and belongs on
     * the engine's side of this port.
     *
     * <p><b>A claim is not occupancy here either, exactly as it is not for
     * {@link #shipManagingChunkAt}.</b> The name says "the ship that owns a block", and a caller
     * could read that as a promise that a block of the ship is there. It is not one: Valkyrien
     * Skies answers this from the chunk claim, which spans 256x256 chunks at full height, so a cell
     * two thousand blocks from any hull block still answers with the ship. The correct follow-up for
     * a caller that needs occupancy is {@link ShipBlockPort#sample}. A caller that already holds a
     * block — a block entity asking about itself — needs no follow-up, because the block it is
     * asking about is its own.
     *
     * <p>As with {@link #shipManagingChunkAt}, <b>only {@code ACTIVE} ships are returned</b>, and
     * returning empty is the ordinary answer for a block of the ordinary world rather than a fault.
     *
     * @param dimension the dimension the level belongs to
     * @param placement the position the level stores the block at
     * @return the owning ship and the block's ship-local cell, or empty
     */
    Optional<ShipBlockSite> shipOwningPlacedBlock(DimensionKey dimension, BlockCell placement);

    /**
     * Every ship intersecting a world-space box.
     *
     * @param box the region of interest
     * @return the intersecting ships, or {@code REQUEST_TOO_LARGE} when the box's longest edge
     *     exceeds {@link #maxIntersectionEdgeMetres()}
     */
    ShipResult<List<ShipHandle>> shipsIntersecting(WorldAabb box);

    /**
     * The largest box edge {@link #shipsIntersecting} will answer for.
     *
     * <p>The bound exists so that the cost of an intersection query is visible in its argument
     * rather than discovered by how many ships happen to be nearby. ADR-0003 owns the number; this
     * port owns the fact that there is one and that exceeding it is refused rather than truncated,
     * because a truncated answer to "what did the blast hit?" silently spares a ship.
     *
     * @return the maximum edge length in metres, positive
     */
    double maxIntersectionEdgeMetres();
}
