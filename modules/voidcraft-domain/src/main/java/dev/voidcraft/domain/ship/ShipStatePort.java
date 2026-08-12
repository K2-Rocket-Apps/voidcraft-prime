package dev.voidcraft.domain.ship;

import dev.voidcraft.model.fault.ShipResult;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKinematics;
import dev.voidcraft.model.space.ShipFrame;
import dev.voidcraft.model.thread.CalledOn;
import dev.voidcraft.model.thread.ThreadRole;

/**
 * Where a ship is, and how it is moving.
 *
 * <p>Both answers come from the view phase P1 fixed for this tick, so ADR-0002's guarantee G5 —
 * "the physics view captured at P1 is constant for the whole tick" — holds for every caller in
 * every later phase without any of them having to coordinate.
 *
 * <p>The two methods are separate because they fail separately. A ship's transform is readable on
 * the game thread whether or not a physics result arrived; its velocity and mass are not. A
 * consumer that only needs to map a hit into ship-local space should not be blocked by a physics
 * backend that has not reported yet, and merging the two would force exactly that.
 */
@CalledOn(ThreadRole.GAME)
public interface ShipStatePort {

    /**
     * A ship's placement: dimension, anchor, orientation, and scale.
     *
     * <p>A ship whose scale is not exactly one is refused with {@code UNSUPPORTED_SHIP_SCALE},
     * which is fatal for that ship. Nothing has measured how a scaled Valkyrien Skies ship reports
     * mass, inertia, or force, and hit mapping computed from a guess is wrong in a way nobody sees
     * until a shield absorbs a shot that should have penetrated.
     *
     * @param ship the incarnation
     * @return the frame, or a fault
     */
    ShipResult<ShipFrame> frameOf(ShipHandle ship);

    /**
     * A ship's full kinematic snapshot for this tick.
     *
     * @param ship the incarnation
     * @return the snapshot, or {@code PHYSICS_VIEW_UNAVAILABLE} when no result has been ingested
     *     for this ship in this tick's view, or another fault
     */
    ShipResult<ShipKinematics> kinematicsOf(ShipHandle ship);
}
