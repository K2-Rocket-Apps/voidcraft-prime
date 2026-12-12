package dev.voidcraft.domain.drone;

import dev.voidcraft.model.drone.DroneAirframeBounds;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.time.TickStamp;

/** Engine boundary for obstacles outside the carrier's own model grid. No world read may load a chunk. */
@FunctionalInterface
public interface DroneWorldObstacles {
    DroneAirspace.Passage clearance(ShipKey ship, ModelPoint from, ModelPoint to,
            DroneAirframeBounds body, TickStamp now);

    default DroneAirspace.PoseStep stabilizePose(ShipKey ship, ModelPoint pose,
            DroneAirframeBounds body, TickStamp now) {
        return new DroneAirspace.PoseStep(pose, DroneAirspace.Passage.OPEN);
    }

    /** A restored or retired fleet starts a new observed-frame lifetime. */
    default void forget(ShipKey ship) {
    }
}
