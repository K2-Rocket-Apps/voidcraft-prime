package dev.voidcraft.domain.drone;

import dev.voidcraft.model.block.BlockCollisionBox;
import dev.voidcraft.model.drone.DroneAirframeBounds;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockRegion;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.time.TickStamp;
import java.util.List;
import java.util.Optional;

/**
 * Which ship-local cells a drone may fly through, answered a bounded box at a time (spec section 12). The
 * production answer is {@link ShipDroneAirspace}, with local collision shapes and bounded reads. Exterior
 * exposure is irrelevant to flight clearance; unread or dirty collision data is never assumed clear.
 */
@FunctionalInterface
public interface DroneAirspace {

    /** The edge of the boxes the navigator asks about. */
    int BOX_EDGE = 8;

    /** What a drone may do in one cell. */
    enum Passage {
        /** Empty: it may fly here. */
        OPEN,
        /** A block stands here. */
        BLOCKED,
        /** Not known yet: treated as blocked, and the search may be retried. */
        UNKNOWN
    }

    /** One answered box. */
    interface Box {

        /** @return the revision of the structure this answer was read from; a changed revision may mean change */
        long revision();

        /** Whether every cell is currently known. Missing reads do not establish a geometry change. */
        default boolean complete() {
            return true;
        }

        /**
         * @param cell a cell inside the box
         * @return its passage
         */
        Passage passage(BlockCell cell);

        /**
         * Collision boxes relative to this block's origin. Only call after {@link #passage} is known.
         * Existing cell-only providers retain conservative full-cell geometry.
         */
        default List<BlockCollisionBox> collisionShape(BlockCell cell) {
            return passage(cell) == Passage.OPEN ? List.of() : List.of(BlockCollisionBox.FULL_CELL);
        }
    }

    /**
     * @param ship the carrier
     * @param box a box of at most {@code BOX_EDGE}³ cells
     * @param now this tick
     * @return the answer
     */
    Box read(ShipKey ship, BlockRegion box, TickStamp now);

    /** Complete carrier extent, not the partially discovered occupied portion of a map. */
    default Optional<BlockRegion> bounds(ShipKey ship, TickStamp now) {
        return Optional.empty();
    }

    /** Optional cheap event generation for edits, epochs and lost residency; cache fills alone do not advance it. */
    default long revision(ShipKey ship, TickStamp now) {
        return -1;
    }

    /** Moving world obstacles are checked on actual swept movement, using one frame snapshot this tick. */
    default Passage externalClearance(ShipKey ship, ModelPoint from, ModelPoint to,
            DroneAirframeBounds body, TickStamp now) {
        return Passage.OPEN;
    }

    /** One carrier-motion check. A blocked movement retains the last observed safe world position. */
    record PoseStep(ModelPoint position, Passage passage) {
    }

    /** Called once per airborne actor and tick before its own flight movement, never for a clamped drone. */
    default PoseStep stabilizePose(ShipKey ship, ModelPoint pose, DroneAirframeBounds body, TickStamp now) {
        return new PoseStep(pose, Passage.OPEN);
    }

    /** Discards the retired carrier's data without waiting for cache eviction. */
    default void forget(ShipKey ship) {
    }
}
