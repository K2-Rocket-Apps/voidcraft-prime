package dev.voidcraft.verification.issue5;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.joml.Quaterniondc;
import org.joml.Vector3dc;
import org.joml.primitives.AABBdc;
import org.joml.primitives.AABBic;
import org.valkyrienskies.core.api.bodies.properties.BodyTransform;
import org.valkyrienskies.core.api.ships.Ship;
import org.valkyrienskies.core.api.ships.properties.ChunkClaim;

/**
 * Turns a {@link Ship} into a flat evidence record.
 *
 * <p>Every value is copied out immediately. Valkyrien Skies hands out read-only
 * JOML views, and ADR-0001 is explicit that a read-only interface is not an
 * immutable snapshot: it prevents mutation <em>through that reference</em> and
 * says nothing about the object behind it. Evidence that could change after it
 * was recorded would not be evidence.</p>
 *
 * <p>Coordinate spaces are named in the keys rather than implied by position in
 * a tuple, because AGENTS.md forbids mixing world, ship, and model coordinates
 * without a named boundary — including in the artefacts that describe them.</p>
 */
public final class ShipSnapshot {

    private ShipSnapshot() {
    }

    public static Map<String, Object> of(Ship ship, boolean loaded) {
        Map<String, Object> record = new LinkedHashMap<>();
        record.put("shipId", ship.getId());
        record.put("slug", ship.getSlug());
        record.put("dimension", ship.getChunkClaimDimension());
        record.put("loaded", loaded);

        BodyTransform transform = ship.getTransform();
        Vector3dc position = transform.getPosition();
        Vector3dc positionInModel = transform.getPositionInModel();
        Quaterniondc rotation = transform.getRotation();
        Vector3dc scaling = transform.getScaling();
        record.put("positionInWorld", Evidence.vector(position.x(), position.y(), position.z()));
        record.put("positionInModel",
                Evidence.vector(positionInModel.x(), positionInModel.y(), positionInModel.z()));
        record.put("rotation", List.of(rotation.x(), rotation.y(), rotation.z(), rotation.w()));
        record.put("scaling", Evidence.vector(scaling.x(), scaling.y(), scaling.z()));

        Vector3dc velocity = ship.getVelocity();
        Vector3dc angularVelocity = ship.getAngularVelocity();
        record.put("velocityInWorld", Evidence.vector(velocity.x(), velocity.y(), velocity.z()));
        record.put("angularVelocityInWorld",
                Evidence.vector(angularVelocity.x(), angularVelocity.y(), angularVelocity.z()));

        AABBdc worldAabb = ship.getWorldAABB();
        record.put("worldAabb", List.of(
                worldAabb.minX(), worldAabb.minY(), worldAabb.minZ(),
                worldAabb.maxX(), worldAabb.maxY(), worldAabb.maxZ()));

        AABBic shipAabb = ship.getShipAABB();
        if (shipAabb == null) {
            // Documented in the VS API as "the ship has no blocks". Recorded
            // rather than skipped: an empty ship is a lifecycle observation.
            record.put("shipAabb", null);
        } else {
            record.put("shipAabb", List.of(
                    shipAabb.minX(), shipAabb.minY(), shipAabb.minZ(),
                    shipAabb.maxX(), shipAabb.maxY(), shipAabb.maxZ()));
        }

        ChunkClaim claim = ship.getChunkClaim();
        Map<String, Object> claimRecord = new LinkedHashMap<>();
        claimRecord.put("xStart", claim.getXStart());
        claimRecord.put("xEnd", claim.getXEnd());
        claimRecord.put("zStart", claim.getZStart());
        claimRecord.put("zEnd", claim.getZEnd());
        claimRecord.put("chunks", claim.getSize());
        record.put("chunkClaim", claimRecord);
        return record;
    }
}
