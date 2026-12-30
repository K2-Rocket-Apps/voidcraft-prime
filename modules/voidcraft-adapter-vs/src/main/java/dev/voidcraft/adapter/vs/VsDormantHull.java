package dev.voidcraft.adapter.vs;

import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.space.BlockRegion;
import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.Rotation;
import dev.voidcraft.model.space.WorldPoint;
import java.util.Objects;
import java.util.Optional;
import org.joml.Quaterniondc;
import org.joml.Vector3dc;

/**
 * Issue #999: where a ship the engine holds but has not loaded was left, as Voidcraft values only, so a far hull of
 * her can be drawn without loading her (no Valkyrien Skies type leaves this module).
 *
 * @param engineId the engine's id, which a client knows her by
 * @param handle Voidcraft's handle when it has a record of her this session, else empty
 * @param dimension her dimension
 * @param worldAnchor where her model anchor stands
 * @param modelAnchor her model anchor, ship-local
 * @param rotation model axes onto world axes
 * @param extent her block extent, ship-local, inclusive
 */
public record VsDormantHull(long engineId, Optional<ShipHandle> handle, DimensionKey dimension,
        WorldPoint worldAnchor, ModelPoint modelAnchor, Rotation rotation, BlockRegion extent) {

    public VsDormantHull {
        Objects.requireNonNull(handle, "handle");
        Objects.requireNonNull(dimension, "dimension");
        Objects.requireNonNull(worldAnchor, "worldAnchor");
        Objects.requireNonNull(modelAnchor, "modelAnchor");
        Objects.requireNonNull(rotation, "rotation");
        Objects.requireNonNull(extent, "extent");
    }

    /** @return the hull, or empty when the engine's transform is not finite */
    static Optional<VsDormantHull> of(long engineId, ShipHandle handle, DimensionKey dimension, Vector3dc world,
            Vector3dc model, Quaterniondc rotation, BlockRegion extent) {
        double norm = Math.sqrt(rotation.x() * rotation.x() + rotation.y() * rotation.y()
                + rotation.z() * rotation.z() + rotation.w() * rotation.w());
        if (!finite(world) || !finite(model) || !Double.isFinite(norm) || norm == 0) {
            return Optional.empty();
        }
        return Optional.of(new VsDormantHull(engineId, Optional.ofNullable(handle), dimension,
                new WorldPoint(world.x(), world.y(), world.z()), new ModelPoint(model.x(), model.y(), model.z()),
                Rotation.normalized(rotation.x(), rotation.y(), rotation.z(), rotation.w()), extent));
    }

    private static boolean finite(Vector3dc vector) {
        return Double.isFinite(vector.x()) && Double.isFinite(vector.y()) && Double.isFinite(vector.z());
    }
}
