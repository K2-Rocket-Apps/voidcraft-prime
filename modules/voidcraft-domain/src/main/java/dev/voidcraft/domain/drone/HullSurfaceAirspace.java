package dev.voidcraft.domain.drone;

import dev.voidcraft.domain.surface.HullSurfaceIndex;
import dev.voidcraft.domain.surface.SurfaceCellState;
import dev.voidcraft.domain.surface.SurfaceFreshness;
import dev.voidcraft.domain.surface.SurfaceQuery;
import dev.voidcraft.model.fault.ShipResult;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockRegion;
import dev.voidcraft.model.time.TickStamp;
import java.util.Objects;

/**
 * Drone airspace from the hull surface index (ADR-0164): an {@code EMPTY} cell is open, an occupied one blocked, and
 * an unread one unknown. Asking about an unread box demands it, so the index reads it on its own budget and a later
 * search finds it known. Interior air is open too: a drone reaches it only through a breach or an open door, because
 * the search starts outside.
 */
public final class HullSurfaceAirspace implements DroneAirspace {

    private final HullSurfaceIndex index;

    public HullSurfaceAirspace(HullSurfaceIndex index) {
        this.index = Objects.requireNonNull(index, "index");
    }

    @Override
    public Box read(ShipKey ship, BlockRegion box, TickStamp now) {
        ShipResult<SurfaceQuery> answer = index.query(ship, box, now);
        if (!answer.isAvailable()) {
            index.demand(ship, box, now);
            return Unknown.INSTANCE;
        }
        SurfaceQuery query = answer.orElseThrow();
        if (query.freshness() == SurfaceFreshness.STALE || query.freshness() == SurfaceFreshness.UNKNOWN) {
            index.demand(ship, box, now);
            return Unknown.INSTANCE;
        }
        if (query.freshness() == SurfaceFreshness.PARTIAL) {
            index.demand(ship, box, now);
        }
        // A long repair or return may outlast the surface index's idle eviction timeout.
        index.demand(ship, now);
        return new Box() {
            @Override
            public long revision() {
                return query.revision();
            }

            @Override
            public boolean complete() {
                return query.freshness() == SurfaceFreshness.CURRENT;
            }

            @Override
            public Passage passage(BlockCell cell) {
                SurfaceCellState state = query.state(cell);
                if (state == SurfaceCellState.EMPTY) {
                    return Passage.OPEN;
                }
                return state == SurfaceCellState.UNKNOWN ? Passage.UNKNOWN : Passage.BLOCKED;
            }
        };
    }

    private enum Unknown implements Box {
        INSTANCE;

        @Override
        public long revision() {
            return -1L;
        }

        @Override
        public boolean complete() {
            return false;
        }

        @Override
        public Passage passage(BlockCell cell) {
            return Passage.UNKNOWN;
        }
    }
}
