package dev.voidcraft.domain.ship;

import dev.voidcraft.model.fault.ShipResult;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKinematics;
import dev.voidcraft.model.space.ShipFrame;
import dev.voidcraft.model.thread.CalledIn;
import dev.voidcraft.model.thread.CalledOn;
import dev.voidcraft.model.thread.ThreadRole;
import dev.voidcraft.model.thread.TickPhase;

/**
 * Where a ship is, and how it is moving.
 *
 * <p>Both answers come from the view phase P1 fixed for this tick, so ADR-0002's guarantee G5 —
 * "the physics view captured at P1 is constant for the whole tick" — holds for every caller in
 * every later phase without any of them having to coordinate.
 *
 * <p><b>That is why neither method is legal in P0 or P1.</b> P0 reconciles lifecycle before any
 * physics has been ingested and P1 is the phase that fixes the view; a read from either would be a
 * read of last tick's answer dressed as this tick's, which is precisely the confusion G5 exists to
 * remove.
 *
 * <p>The two methods are separate because they fail separately. A ship's transform is readable on
 * the game thread whether or not a physics result arrived; its velocity and mass are not. A
 * consumer that only needs to map a hit into ship-local space should not be blocked by a physics
 * backend that has not reported yet, and merging the two would force exactly that.
 */
@CalledOn(ThreadRole.GAME)
@CalledIn({
        TickPhase.P2_APPLY_STRUCTURE_EVENTS,
        TickPhase.P3_INGEST_COMMANDS,
        TickPhase.P4_PUBLISH_TOPOLOGY,
        TickPhase.P5_SOLVE_POWER,
        TickPhase.P6_SOLVE_SYSTEMS,
        TickPhase.P7_RESOLVE_INTERACTIONS,
        TickPhase.P8_COMMIT,
        TickPhase.P9_DERIVE_REPLICATION,
        TickPhase.P10_PERSIST_AND_PUBLISH})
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
     * <p>Refuses a scaled ship for the same reason {@link #frameOf} does, and refuses it with the
     * same code. A snapshot embeds a {@link ShipFrame}, so an implementation that refused only in
     * {@code frameOf} would hand the identical scaled frame to every caller through
     * {@code kinematicsOf(ship).frame()}. {@code ShipKinematics} additionally refuses one at
     * construction, so this is a contract restated rather than a second place to get it wrong.
     *
     * <p>Also refuses before the ship's first actuator frame has been published: a result frame
     * echoes the frame version and source tick it was produced under, so until phase P10 has run
     * once for this incarnation there is nothing for the physics thread to echo and no snapshot to
     * return. That window is one tick of an incarnation's life and reports
     * {@code PHYSICS_VIEW_UNAVAILABLE} like any other empty view.
     *
     * @param ship the incarnation
     * @return the snapshot, or {@code PHYSICS_VIEW_UNAVAILABLE} when no result has been ingested
     *     for this ship in this tick's view, or {@code UNSUPPORTED_SHIP_SCALE}, or another fault
     */
    ShipResult<ShipKinematics> kinematicsOf(ShipHandle ship);
}
