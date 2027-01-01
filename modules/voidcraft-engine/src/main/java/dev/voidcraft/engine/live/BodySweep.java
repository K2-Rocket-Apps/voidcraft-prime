package dev.voidcraft.engine.live;

import dev.voidcraft.model.block.BlockCollisionBox;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.space.ShipFrame;
import dev.voidcraft.model.space.WorldAabb;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import java.util.Optional;

public final class BodySweep {
    public record Hit(double fraction, WorldVector normal, double penetration) {
    }

    public BodySweep(WorldAabb box, WorldVector relativeMotion, ShipFrame ship) {
    }

    public Optional<Hit> hit(BlockCell cell, BlockCollisionBox shape) {
        return Optional.empty();
    }
}
