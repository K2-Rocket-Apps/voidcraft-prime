package dev.voidcraft.bootstrap.collision;

import dev.voidcraft.domain.collision.CollisionMaterialPort;
import dev.voidcraft.domain.collision.CollisionWarning;
import dev.voidcraft.domain.collision.HelmCollisionWatch;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * Issue #685. Use the collision adapter's resident-only lookup, including the context for dynamic shapes.
 * A chunk with a ticket can still be waiting for generation. An unavailable reading ends the warning ray.
 */
public final class WorldTerrainProbe implements HelmCollisionWatch.TerrainProbe {
    private final CollisionMaterialPort materials;

    public WorldTerrainProbe(CollisionMaterialPort materials) {
        this.materials = Objects.requireNonNull(materials);
    }

    @Override
    public List<CollisionWarning.Sample> probe(DimensionKey dimension, WorldPoint from, WorldVector direction,
            double length, int samples) {
        if (samples <= 0 || !(length > 0)) {
            return List.of();
        }
        int count = Math.min(samples, CollisionWarning.MAX_SAMPLES);
        List<CollisionWarning.Sample> out = new ArrayList<>(count);
        for (int i = 1; i <= count; i++) {
            double distance = length * i / count;
            WorldPoint at = from.plus(direction.scaled(distance));
            var cell = new BlockCell((int) Math.floor(at.x()), (int) Math.floor(at.y()), (int) Math.floor(at.z()));
            var ground = materials.terrainMaterial(dimension, cell).value()
                    .map(sample -> sample.contact() ? CollisionWarning.Ground.SOLID : CollisionWarning.Ground.CLEAR)
                    .orElse(CollisionWarning.Ground.UNKNOWN);
            out.add(new CollisionWarning.Sample(distance, ground));
            if (ground != CollisionWarning.Ground.CLEAR) {
                break;
            }
        }
        return out;
    }
}
