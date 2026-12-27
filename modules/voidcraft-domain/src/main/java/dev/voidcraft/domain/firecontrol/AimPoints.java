package dev.voidcraft.domain.firecontrol;

import dev.voidcraft.model.helm.HullBox;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.space.ShipFrame;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import dev.voidcraft.model.targeting.HullArea;
import java.util.List;
import java.util.Objects;

/**
 * Where a chosen aim lies, in the world (plan 3.2 and 3.4): pure geometry over what a seat already holds, its believed
 * hull box and the cells its analysis was told. No block of the target is read here; an aim that read her blocks would
 * be a reading of truth.
 */
public final class AimPoints {

    private AimPoints() {
    }

    /**
     * The middle of an area's exterior on the face of it that a gun at {@code from} sees most squarely.
     *
     * <p>An area is one sixth of the box (ADR-0155's partition): her longer horizontal axis in thirds from its negative
     * end, each split at her middle height. Its exterior faces are the box faces it touches: the top or the bottom,
     * both
     * sides, and an end for the two end thirds. Of those, the one whose outward normal points most nearly at the gun is
     * chosen, so a point on it can be struck; from a direction none faces, the one nearest to facing it.
     *
     * @param box the hull box where the seat believes her
     * @param area the area
     * @param from where the gun is, in the world
     * @return the aim point, in the world
     */
    public static WorldPoint area(HullBox box, HullArea area, WorldPoint from) {
        Objects.requireNonNull(box, "box");
        Objects.requireNonNull(area, "area");
        Objects.requireNonNull(from, "from");
        ModelVector half = box.halfExtents();
        ModelVector gun = box.axes().toModel(from.minus(box.centre()));
        boolean alongX = half.x() >= half.z();
        double length = alongX ? half.x() : half.z();
        double across = alongX ? half.z() : half.x();
        double third = 2.0 * length / 3.0;
        double alongLow = -length + area.third() * third;
        double alongMid = alongLow + third / 2.0;
        double heightMid = area.upper() ? half.y() / 2.0 : -half.y() / 2.0;
        // Each candidate face: its centre and outward normal, in (along, up, across) components.
        double[][] faces = new double[5][];
        int count = 0;
        faces[count++] = new double[] {alongMid, area.upper() ? half.y() : -half.y(), 0, 0, area.upper() ? 1 : -1, 0};
        faces[count++] = new double[] {alongMid, heightMid, across, 0, 0, 1};
        faces[count++] = new double[] {alongMid, heightMid, -across, 0, 0, -1};
        if (area.third() == 0) {
            faces[count++] = new double[] {-length, heightMid, 0, -1, 0, 0};
        }
        if (area.third() == 2) {
            faces[count++] = new double[] {length, heightMid, 0, 1, 0, 0};
        }
        double[] best = null;
        double bestCosine = Double.NEGATIVE_INFINITY;
        for (int index = 0; index < count; index++) {
            double[] face = faces[index];
            ModelVector centre = local(alongX, face[0], face[1], face[2]);
            ModelVector normal = local(alongX, face[3], face[4], face[5]);
            ModelVector toGun = new ModelVector(gun.x() - centre.x(), gun.y() - centre.y(), gun.z() - centre.z());
            double distance = Math.sqrt(toGun.x() * toGun.x() + toGun.y() * toGun.y() + toGun.z() * toGun.z());
            double cosine = distance > 0.0
                    ? (toGun.x() * normal.x() + toGun.y() * normal.y() + toGun.z() * normal.z()) / distance
                    : 1.0;
            if (cosine > bestCosine) {
                bestCosine = cosine;
                best = face;
            }
        }
        ModelVector centre = local(alongX, best[0], best[1], best[2]);
        return box.centre().plus(box.axes().toWorld(centre));
    }

    private static ModelVector local(boolean alongX, double along, double up, double across) {
        return alongX ? new ModelVector(along, up, across) : new ModelVector(across, up, along);
    }

    /**
     * A cell of hers, carried into the world through her axes and moved by the error the seat's own estimate carries:
     * where the seat believes that cell is, exactly as {@code SeatAim} carries her box (ADR-0095 D7).
     *
     * @param frame her frame, whose rotation and model anchor place the cell
     * @param believedOffset how far the seat's estimate puts her from where she is
     * @param cell the ship-local cell the seat was told
     * @return where the seat believes the cell's centre is
     */
    public static WorldPoint cell(ShipFrame frame, WorldVector believedOffset, BlockCell cell) {
        Objects.requireNonNull(frame, "frame");
        Objects.requireNonNull(believedOffset, "believedOffset");
        Objects.requireNonNull(cell, "cell");
        return frame.toWorld(cell.centreInModel()).plus(believedOffset);
    }

    /**
     * The entry nearest a point, the first on a tie.
     *
     * @param points the candidates
     * @param from the point measured from
     * @return its index, or -1 for none
     */
    public static int nearest(List<WorldPoint> points, WorldPoint from) {
        Objects.requireNonNull(points, "points");
        Objects.requireNonNull(from, "from");
        int best = -1;
        double bestDistance = Double.POSITIVE_INFINITY;
        for (int index = 0; index < points.size(); index++) {
            double distance = points.get(index).distanceTo(from);
            if (distance < bestDistance) {
                bestDistance = distance;
                best = index;
            }
        }
        return best;
    }
}
