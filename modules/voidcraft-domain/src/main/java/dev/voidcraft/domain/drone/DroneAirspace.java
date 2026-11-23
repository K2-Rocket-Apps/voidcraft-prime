package dev.voidcraft.domain.drone;

import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockRegion;
import dev.voidcraft.model.time.TickStamp;

/**
 * Which ship-local cells a drone may fly through, answered a bounded box at a time (spec section 12). The
 * production answer is {@link HullSurfaceAirspace} over {@code HullSurfaceIndex}; nothing here scans a hull.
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

        /**
         * @param cell a cell inside the box
         * @return its passage
         */
        Passage passage(BlockCell cell);
    }

    /**
     * @param ship the carrier
     * @param box a box of at most {@code BOX_EDGE}³ cells
     * @param now this tick
     * @return the answer
     */
    Box read(ShipKey ship, BlockRegion box, TickStamp now);
}
