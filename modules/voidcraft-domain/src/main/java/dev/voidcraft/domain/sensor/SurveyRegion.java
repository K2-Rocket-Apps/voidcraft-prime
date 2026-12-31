package dev.voidcraft.domain.sensor;

import dev.voidcraft.domain.firecontrol.AimPoints;
import dev.voidcraft.model.helm.HullBox;
import dev.voidcraft.model.sensor.SensorCapability;
import dev.voidcraft.model.sensor.SensorGeometry;
import dev.voidcraft.model.shield.ShieldFieldGeometry;
import dev.voidcraft.model.shield.ShieldRegion;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.space.ShipFrame;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import dev.voidcraft.model.targeting.HullArea;
import java.util.Optional;

/** One visible survey face. Everything here stays on the authority side of the sensor reduction. */
record SurveyRegion(Partition partition, HullArea area, ModelPoint face) {

    /** A rotation or translation of the ship never changes which cells belong to a region. */
    record Partition(ModelPoint centre, ModelVector half) {
        /** Sector intersected by a ray from the observing hull to the fitted shield centre. */
        Optional<ShieldRegion> toward(ModelPoint observer) {
            var v = observer.minus(centre);
            var unit = new ModelVector(v.x() / half.x(), v.y() / half.y(), v.z() / half.z());
            double best = 1;
            ShieldRegion face = null;
            for (var region : ShieldRegion.DEFAULT_TIE_ORDER) {
                double score = region.outwardAxis().dot(unit);
                if (score > best) {
                    best = score;
                    face = region;
                }
            }
            return Optional.ofNullable(face);
        }

        HullArea containing(BlockCell cell) {
            ModelVector offset = cell.centreInModel().minus(centre);
            double fraction = half.x() >= half.z() ? offset.x() / half.x() : offset.z() / half.z();
            return HullArea.of(fraction < -1.0 / 3 ? 0 : fraction < 1.0 / 3 ? 1 : 2, offset.y() >= 0);
        }

        double longest() {
            return 2 * Math.max(half.x(), Math.max(half.y(), half.z()));
        }
    }

    static Partition partition(ShieldFieldGeometry box) {
        return new Partition(box.origin(), box.halfExtents());
    }

    static Optional<SurveyRegion> select(Partition partition, ShipFrame frame, WorldPoint origin,
            WorldVector facing, SensorCapability capability, Optional<HullArea> focus) {
        HullBox box = HullBox.of(frame, partition.centre(), partition.half());
        double best = 0.0;
        Optional<SurveyRegion> found = Optional.empty();
        for (HullArea area : HullArea.values()) {
            if (focus.isPresent() && focus.get() != area) {
                continue;
            }
            WorldPoint point = AimPoints.area(box, area, origin);
            if (point.distanceTo(origin) > capability.rangeMetres()
                    || SensorGeometry.aspectDegrees(facing, origin, point) > capability.arcDegrees() / 2.0) {
                continue;
            }
            // AimPoints chose an exterior face. Its sole coordinate at the box limit identifies its normal.
            ModelVector p = frame.toModel(point.minus(box.centre()));
            ModelVector ray = frame.toModel(origin.minus(point));
            double dot;
            if (Math.abs(Math.abs(p.x()) - box.halfExtents().x()) < 1e-6) {
                dot = Math.signum(p.x()) * ray.x();
            } else if (Math.abs(Math.abs(p.y()) - box.halfExtents().y()) < 1e-6) {
                dot = Math.signum(p.y()) * ray.y();
            } else {
                dot = Math.signum(p.z()) * ray.z();
            }
            double score = ray.length() == 0 ? 1.0 : dot / ray.length();
            if (score > best) {
                best = score;
                found = Optional.of(new SurveyRegion(partition, area, frame.toModel(point)));
            }
        }
        return found;
    }
}
