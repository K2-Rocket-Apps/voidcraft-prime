package dev.voidcraft.adapter.fabric.client.projectile;

import dev.voidcraft.model.projectile.LaunchFlashStyle;
import dev.voidcraft.model.projectile.TorpedoTrailDetail;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import org.joml.Vector3d;
import org.joml.Vector3dc;

/**
 * Turns one guided round's chain of trail points, and one launch's committed position, into the
 * quads a renderer draws — and nothing else.
 *
 * <p>Mirrors {@code WeaponTracerGeometry}'s coordinate-space discipline with the same simplification
 * {@code ProjectileBodyGeometry} already earns: a projectile has no ship transform to go through, so
 * every point here is already world-space, and the only conversion is to the caller's viewpoint, done
 * in {@code double} before a renderer casts to {@code float}.
 *
 * <p><b>The ribbon.</b> Each consecutive pair of trail points becomes one trapezoid segment, widened
 * along the same per-segment perpendicular {@code WeaponTracerGeometry} uses for its own ribbon —
 * {@code segmentDirection × lineOfSight}, so the segment presents its face to the viewer wherever they
 * stand, with the same two degenerate fallbacks in the same order. Each end of a segment is widened by
 * its own point's remaining-life fraction, so a chain of segments reads as one ribbon that tapers
 * continuously from a full-width head to a vanishing tail, rather than as a series of uniform strips
 * of shrinking width.
 *
 * <p><b>The launch flash.</b> A single camera-facing square, built the same way {@code
 * ProjectileBodyGeometry}'s engine glow billboard and {@code WeaponTracerGeometry}'s flashes are: the
 * viewpoint-relative centre already <i>is</i> the line of sight to it, so no camera type is needed to
 * face one.
 */
public final class TorpedoTrailGeometry {

    private static final Vector3dc WORLD_UP = new Vector3d(0.0, 1.0, 0.0);
    private static final Vector3dc WORLD_EAST = new Vector3d(1.0, 0.0, 0.0);
    private static final double DEGENERATE_EPSILON = 1.0e-9;

    private TorpedoTrailGeometry() {
    }

    /**
     * Builds one round's whole trail ribbon, from its chain of trail points.
     *
     * @param pointsOldestFirst the round's live trail points, each already measured from the
     *     viewpoint, oldest first; fewer than two points builds nothing, since a single point has no
     *     segment to widen
     * @param maxHalfWidthMetres the ribbon's half width at a point whose fraction is {@code 1.0}
     * @return one quad per consecutive pair of points, in emission order
     */
    public static List<Quad> buildRibbon(List<Vertex> pointsOldestFirst, double maxHalfWidthMetres) {
        Objects.requireNonNull(pointsOldestFirst, "pointsOldestFirst");
        if (pointsOldestFirst.size() < 2) {
            return List.of();
        }
        List<Quad> quads = new ArrayList<>(pointsOldestFirst.size() - 1);
        for (int i = 0; i < pointsOldestFirst.size() - 1; i++) {
            Vertex from = pointsOldestFirst.get(i);
            Vertex to = pointsOldestFirst.get(i + 1);
            Vector3d unitRight = unitPerpendicular(from.position(), to.position());
            Vector3d fromOffset = new Vector3d(unitRight).mul(maxHalfWidthMetres * from.fraction());
            Vector3d toOffset = new Vector3d(unitRight).mul(maxHalfWidthMetres * to.fraction());
            quads.add(new Quad(
                    new Vector3d(from.position()).sub(fromOffset),
                    new Vector3d(to.position()).sub(toOffset),
                    new Vector3d(to.position()).add(toOffset),
                    new Vector3d(from.position()).add(fromOffset),
                    from.fraction(),
                    to.fraction()));
        }
        return List.copyOf(quads);
    }

    /**
     * The unit perpendicular one ribbon segment is widened along, exactly {@code
     * WeaponTracerGeometry.unitPerpendicular}'s algorithm applied per segment rather than once for a
     * whole beam: across the segment <i>and</i> across the line of sight to it, with the same two
     * fallbacks in the same order for the same degenerate cases.
     */
    private static Vector3d unitPerpendicular(Vector3dc from, Vector3dc to) {
        Vector3d segment = new Vector3d(to).sub(from);
        if (segment.lengthSquared() < DEGENERATE_EPSILON) {
            // Two points at the same spot (a round that has not moved this tick) have no segment
            // direction to be perpendicular to; a narrow fixed ribbon beats refusing to draw at all.
            return new Vector3d(WORLD_EAST);
        }
        Vector3d segmentDir = segment.normalize();
        Vector3d lineOfSight = new Vector3d(from).add(to).mul(0.5);
        if (lineOfSight.lengthSquared() >= DEGENERATE_EPSILON) {
            Vector3d facing = new Vector3d(segmentDir).cross(lineOfSight.normalize());
            if (facing.lengthSquared() >= DEGENERATE_EPSILON) {
                return facing.normalize();
            }
        }
        Vector3d candidate = new Vector3d(segmentDir).cross(WORLD_UP);
        if (candidate.lengthSquared() < DEGENERATE_EPSILON) {
            candidate = new Vector3d(segmentDir).cross(WORLD_EAST);
        }
        return candidate.normalize();
    }

    /**
     * A square, camera-facing launch flash centred on a point.
     *
     * <p>Mirrors {@code PointDefenseGeometry.interceptFlash}'s own range guard: a wire coordinate
     * only has to be finite to be stored, and a launch this far from the viewer is either already
     * stale or was never meant for this client, so it is refused here rather than drawn.
     *
     * @param viewpointRelativeCentre the flash's centre, already measured from the viewpoint
     * @param halfSizeMetres half the square's edge, in metres
     * @return the flash's billboard, relative to the viewpoint, or empty when the flash is past
     *     {@link LaunchFlashStyle#MAX_DRAW_RANGE_METRES} or at a coordinate that cannot be drawn
     */
    public static Optional<Billboard> buildLaunchFlash(
            Vector3dc viewpointRelativeCentre, double halfSizeMetres) {
        Objects.requireNonNull(viewpointRelativeCentre, "viewpointRelativeCentre");
        if (!drawable(viewpointRelativeCentre, LaunchFlashStyle.MAX_DRAW_RANGE_METRES)) {
            return Optional.empty();
        }
        Vector3d toViewer = new Vector3d(viewpointRelativeCentre).negate();
        Vector3d right;
        Vector3d up;
        if (toViewer.lengthSquared() < DEGENERATE_EPSILON) {
            right = new Vector3d(WORLD_EAST);
            up = new Vector3d(WORLD_UP);
        } else {
            Vector3d normal = toViewer.normalize();
            right = new Vector3d(normal).cross(WORLD_UP);
            if (right.lengthSquared() < DEGENERATE_EPSILON) {
                right = new Vector3d(normal).cross(WORLD_EAST);
            }
            right.normalize();
            up = new Vector3d(right).cross(normal).normalize();
        }
        right.mul(halfSizeMetres);
        up.mul(halfSizeMetres);
        return Optional.of(new Billboard(new Vector3d(viewpointRelativeCentre), right, up));
    }

    /**
     * A finite coordinate is not the same as a drawable one: a wire value of {@code 1e39} survives
     * every check on the way in and becomes {@code Infinity} the moment a renderer casts it to
     * {@code float}. {@link TorpedoTrailDetail#MAX_DRAWABLE_RANGE_METRES} bounds it, and the calling
     * feature's own culling radius is always inside that. Mirrors {@code
     * PointDefenseGeometry.drawable} exactly.
     */
    private static boolean drawable(Vector3dc relativeToViewer, double cullBeyondMetres) {
        double range = relativeToViewer.length();
        return Double.isFinite(range)
                && range <= cullBeyondMetres
                && range <= TorpedoTrailDetail.MAX_DRAWABLE_RANGE_METRES;
    }

    /**
     * One trail point as geometry input: where it is, and how much of its life is left.
     *
     * @param position the point's position, already measured from the viewpoint
     * @param fraction the point's remaining-life fraction, {@code [0, 1]}; both the segment's width
     *     at this end and its fade derive from the same number, so a ribbon tapers and fades together
     */
    public record Vertex(Vector3d position, double fraction) {

        public Vertex {
            Objects.requireNonNull(position, "position");
        }
    }

    /**
     * One ribbon segment's quad, in the winding order a renderer should emit its vertices.
     *
     * @param a the start edge, offset to one side
     * @param b the end edge, offset to the same side as {@code a}
     * @param c the end edge, offset to the other side
     * @param d the start edge, offset to the other side
     * @param startFraction the remaining-life fraction at {@code a}/{@code d}
     * @param endFraction the remaining-life fraction at {@code b}/{@code c}
     */
    public record Quad(Vector3d a, Vector3d b, Vector3d c, Vector3d d, double startFraction, double endFraction) {

        public Quad {
            Objects.requireNonNull(a, "a");
            Objects.requireNonNull(b, "b");
            Objects.requireNonNull(c, "c");
            Objects.requireNonNull(d, "d");
        }
    }

    /**
     * A square, camera-facing quad centred on a point.
     *
     * @param centre the quad's centre, relative to the caller's viewpoint
     * @param right the half-edge offset across the view, already scaled
     * @param up the half-edge offset up the view, already scaled
     */
    public record Billboard(Vector3d centre, Vector3d right, Vector3d up) {

        public Billboard {
            Objects.requireNonNull(centre, "centre");
            Objects.requireNonNull(right, "right");
            Objects.requireNonNull(up, "up");
        }

        /** The corner on the {@code -right}, {@code -up} side. */
        public Vector3d bottomLeft() {
            return new Vector3d(centre).sub(right).sub(up);
        }

        /** The corner on the {@code +right}, {@code -up} side. */
        public Vector3d bottomRight() {
            return new Vector3d(centre).add(right).sub(up);
        }

        /** The corner on the {@code +right}, {@code +up} side. */
        public Vector3d topRight() {
            return new Vector3d(centre).add(right).add(up);
        }

        /** The corner on the {@code -right}, {@code +up} side. */
        public Vector3d topLeft() {
            return new Vector3d(centre).sub(right).add(up);
        }
    }
}
