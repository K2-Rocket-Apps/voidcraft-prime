package dev.voidcraft.model.shield;

import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.space.ShipFrame;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * Bounded ship-local classification: a world impact becomes a region by transforming through the
 * named {@link ShipFrame} and picking a face of the configured field box.
 *
 * <p>No block is sampled. No mesh is intersected. The only arithmetic is a model-space offset
 * normalised by half-extents, a documented occupancy band, and a total-order tie break. That is
 * the whole algorithm, and it is the one the golden tests pin.
 */
public final class ShieldClassifier {

    private ShieldClassifier() {
    }

    /**
     * Classify a world-space impact against a versioned frame and field geometry.
     *
     * @param geometry the field box
     * @param frame the ship's transform at the impact's named version
     * @param impact world-space impact point
     * @param incoming world-space incoming vector; empty or zero is treated as absent
     * @param normal world-space surface normal; empty or zero is treated as absent
     * @return the classification, or {@code INVALID_IMPACT} / scale refusal
     */
    public static ShieldResult<ShieldClassification> classify(
            ShieldFieldGeometry geometry,
            ShipFrame frame,
            WorldPoint impact,
            Optional<WorldVector> incoming,
            Optional<WorldVector> normal) {
        Objects.requireNonNull(geometry, "geometry");
        Objects.requireNonNull(frame, "frame");
        Objects.requireNonNull(impact, "impact");
        Objects.requireNonNull(incoming, "incoming");
        Objects.requireNonNull(normal, "normal");
        if (!frame.isUnitScale()) {
            return ShieldResult.unavailable(ShieldFaultCode.INVALID_IMPACT);
        }
        ModelPoint local = frame.toModel(impact);
        Optional<ModelVector> localIncoming = present(incoming.map(frame::toModel));
        Optional<ModelVector> localNormal = present(normal.map(frame::toModel));
        ModelVector offset = local.minus(geometry.origin());
        double nx = offset.x() / geometry.halfExtents().x();
        double ny = offset.y() / geometry.halfExtents().y();
        double nz = offset.z() / geometry.halfExtents().z();
        double maxAbs = maxAbs(nx, ny, nz);
        ShieldOccupancy occupancy = occupancyOf(offset, geometry.halfExtents(),
                geometry.surfaceEpsilonMetres());
        if (maxAbs > geometry.maxNormalizedDistance()) {
            return ShieldResult.unavailable(ShieldFaultCode.INVALID_IMPACT);
        }
        if (occupancy == ShieldOccupancy.EXTERIOR
                && geometry.outsidePolicy() == ShieldOutsidePolicy.REFUSE) {
            return ShieldResult.unavailable(ShieldFaultCode.INVALID_IMPACT);
        }
        if (occupancy == ShieldOccupancy.INTERIOR
                && geometry.interiorPolicy() == ShieldInteriorPolicy.REFUSE) {
            return ShieldResult.unavailable(ShieldFaultCode.INVALID_IMPACT);
        }
        ModelVector classifyBy = classificationVector(
                geometry, occupancy, nx, ny, nz, localIncoming, localNormal);
        ShieldRegion region = pickRegion(classifyBy, geometry.tieOrder());
        return ShieldResult.of(new ShieldClassification(
                region, local, localIncoming, localNormal, occupancy));
    }

    /**
     * Classify a ship-local model-space point against a field box, with no frame transform and
     * no incoming/normal vector.
     *
     * <p>Issue #131: a placed emitter's cell is already ship-local, so associating it with a
     * region needs none of {@link #classify}'s world-to-model step — {@link
     * dev.voidcraft.model.space.BlockCell#centreInModel()} already is the point to classify. With
     * no incoming or normal vector, {@link
     * #classificationVector} always falls back to the normalised offset itself regardless of
     * occupancy, which is exactly {@link #classify}'s own behaviour for a placement (a static
     * position, not an impact with a direction), so this shares that method's core arithmetic
     * rather than re-deriving it.
     *
     * <p>Unlike {@link #classify}, this never refuses on occupancy: {@link
     * ShieldOutsidePolicy#REFUSE}/{@link ShieldInteriorPolicy#REFUSE} exist for an impact outside
     * the field an attacker chose to aim at, not for a block a player placed on their own hull.
     * The one refusal that survives is the far-field bound, which exists to catch a field box that
     * has not yet been fitted to a hull far from the model origin — the caller's cue to retry once
     * the box is fitted, exactly as an unfitted bank already defers to a later tick.
     *
     * @param geometry the field box
     * @param local the ship-local model-space point to classify
     * @return the region, or empty when the point is outside {@link
     *     ShieldFieldGeometry#maxNormalizedDistance()}
     */
    public static Optional<ShieldRegion> classifyLocalPoint(ShieldFieldGeometry geometry, ModelPoint local) {
        Objects.requireNonNull(geometry, "geometry");
        Objects.requireNonNull(local, "local");
        ModelVector offset = local.minus(geometry.origin());
        double nx = offset.x() / geometry.halfExtents().x();
        double ny = offset.y() / geometry.halfExtents().y();
        double nz = offset.z() / geometry.halfExtents().z();
        if (maxAbs(nx, ny, nz) > geometry.maxNormalizedDistance()) {
            return Optional.empty();
        }
        return Optional.of(pickRegion(new ModelVector(nx, ny, nz), geometry.tieOrder()));
    }

    /**
     * Derive the six face centres and outward axes in world space from the same geometry and
     * frame classification uses. The view is not stored and is not a source of region assignment.
     *
     * @param geometry the field box
     * @param frame the ship's current transform
     * @return six faces in enum order
     */
    public static List<ShieldDebugFace> debugFaces(ShieldFieldGeometry geometry, ShipFrame frame) {
        Objects.requireNonNull(geometry, "geometry");
        Objects.requireNonNull(frame, "frame");
        List<ShieldDebugFace> faces = new ArrayList<>(ShieldRegion.values().length);
        for (ShieldRegion region : ShieldRegion.values()) {
            ModelVector axis = region.outwardAxis();
            ModelPoint centre = geometry.origin().plus(new ModelVector(
                    axis.x() * geometry.halfExtents().x(),
                    axis.y() * geometry.halfExtents().y(),
                    axis.z() * geometry.halfExtents().z()));
            faces.add(new ShieldDebugFace(
                    region, centre, frame.toWorld(centre), frame.toWorld(axis)));
        }
        return List.copyOf(faces);
    }

    private static Optional<ModelVector> present(Optional<ModelVector> vector) {
        if (vector.isEmpty() || vector.get().length() == 0.0) {
            return Optional.empty();
        }
        return vector;
    }

    private static double maxAbs(double nx, double ny, double nz) {
        return Math.max(Math.abs(nx), Math.max(Math.abs(ny), Math.abs(nz)));
    }

    private static ShieldOccupancy occupancyOf(
            ModelVector offset, ModelVector halfExtents, double epsilonMetres) {
        double ax = Math.abs(offset.x());
        double ay = Math.abs(offset.y());
        double az = Math.abs(offset.z());
        boolean interior = ax < halfExtents.x() - epsilonMetres
                && ay < halfExtents.y() - epsilonMetres
                && az < halfExtents.z() - epsilonMetres;
        if (interior) {
            return ShieldOccupancy.INTERIOR;
        }
        boolean exterior = ax > halfExtents.x() + epsilonMetres
                || ay > halfExtents.y() + epsilonMetres
                || az > halfExtents.z() + epsilonMetres;
        if (exterior) {
            return ShieldOccupancy.EXTERIOR;
        }
        return ShieldOccupancy.SURFACE;
    }

    private static ModelVector classificationVector(
            ShieldFieldGeometry geometry,
            ShieldOccupancy occupancy,
            double nx,
            double ny,
            double nz,
            Optional<ModelVector> localIncoming,
            Optional<ModelVector> localNormal) {
        if (occupancy == ShieldOccupancy.INTERIOR
                && geometry.interiorPolicy() == ShieldInteriorPolicy.CLASSIFY_BY_INCOMING
                && localIncoming.isPresent()) {
            return localIncoming.get().scaled(-1.0);
        }
        if (localNormal.isPresent() && occupancy != ShieldOccupancy.INTERIOR) {
            return localNormal.get();
        }
        return new ModelVector(nx, ny, nz);
    }

    private static ShieldRegion pickRegion(ModelVector vector, List<ShieldRegion> tieOrder) {
        double ax = Math.abs(vector.x());
        double ay = Math.abs(vector.y());
        double az = Math.abs(vector.z());
        double max = maxAbs(vector.x(), vector.y(), vector.z());
        for (ShieldRegion region : tieOrder) {
            if (isCandidate(region, vector, ax, ay, az, max)) {
                return region;
            }
        }
        return tieOrder.get(0);
    }

    private static boolean isCandidate(
            ShieldRegion region,
            ModelVector vector,
            double ax,
            double ay,
            double az,
            double max) {
        return switch (region) {
            case FORWARD -> az == max && vector.z() >= 0.0;
            case AFT -> az == max && vector.z() < 0.0;
            case PORT -> ax == max && vector.x() >= 0.0;
            case STARBOARD -> ax == max && vector.x() < 0.0;
            case DORSAL -> ay == max && vector.y() >= 0.0;
            case VENTRAL -> ay == max && vector.y() < 0.0;
        };
    }
}
