package dev.voidcraft.domain.ship;

import dev.voidcraft.model.fault.ShipResult;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.space.WorldAabb;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.thread.CalledOn;
import dev.voidcraft.model.thread.ThreadRole;
import java.util.List;
import java.util.Optional;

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
