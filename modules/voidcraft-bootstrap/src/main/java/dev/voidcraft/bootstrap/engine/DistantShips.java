package dev.voidcraft.bootstrap.engine;

import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.space.BlockRegion;
import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.Rotation;
import dev.voidcraft.model.space.WorldPoint;
import java.util.List;
import java.util.Optional;

/** Read-only ship poses for the far hull renderer. A query never loads the ship. */
public interface DistantShips extends ReplicatedShips {

    /** A last known world pose, model anchor and model-space extent, even before a handle exists this session. */
    record DormantHull(long engineId, Optional<ShipHandle> handle, DimensionKey dimension, WorldPoint worldAnchor,
            ModelPoint modelAnchor, Rotation rotation, BlockRegion extent) {
    }

    /** @return immutable snapshots of the hulls outside the active set */
    List<DormantHull> dormantHulls();
}
