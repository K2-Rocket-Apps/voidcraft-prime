package dev.voidcraft.adapter.fabric.client.projectile;

import dev.voidcraft.model.projectile.MunitionVisualStyle;
import dev.voidcraft.model.projectile.ProjectileBodyDetail;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import org.joml.Vector3d;
import org.joml.Vector3dc;

/**
 * Turns one guided round's drawn pose into the quads a renderer emits, and nothing else.
 *
 * <p>Mirrors {@code WeaponTracerGeometry}'s coordinate-space discipline with one simplification it
 * earns rather than assumes: a projectile has no ship transform to go through. {@code
 * ProjectileTracks} holds world-space positions and world-space velocities, so the only conversion
 * here is to the caller's viewpoint, done in {@code double} before a renderer casts to
 * {@code float} — which is what keeps a torpedo a few hundred thousand blocks from the origin from
 * jittering as the camera moves.
 *
 * <p><b>The body is two crossed quads, not a mesh.</b> Issue #153's performance constraint is that
 * model complexity is fixed per munition kind and no per-round mesh is ever built. Two rectangles
 * sharing the round's own axis and rotated ninety degrees about it read as a solid oriented object
 * from every direction except exactly along the axis — where a round is nose-on and a fraction of a
 * metre across anyway — for four vertices each, built by scaling one basis. The engine glow is a
 * camera-facing billboard at the tail, which is what makes a round visible against empty space at
 * range and is the only thing still drawn once the body is below a pixel.
 *
 * <p>The basis is a fixed cross product against world-up rather than a camera-facing one, exactly
 * as {@code WeaponTracerGeometry}'s ribbon perpendicular is: {@code ProjectileRenderer} disables
 * culling, so both sides of each quad draw, and a round flying exactly along world-up falls back to
 * world-east so the basis is never degenerate.
 */
public final class ProjectileBodyGeometry {

    private static final Vector3dc WORLD_UP = new Vector3d(0.0, 1.0, 0.0);
    private static final Vector3dc WORLD_EAST = new Vector3d(1.0, 0.0, 0.0);
    private static final double DEGENERATE_EPSILON = 1.0e-9;

    private ProjectileBodyGeometry() {
    }

    /**
     * Builds the quads for one round at one detail level.
     *
     * @param centre the round's drawn position, already measured from the viewpoint
     * @param heading the direction the round is drawn as travelling; any length, normalised here,
     *     and a zero or non-finite vector falls back to a fixed basis rather than refusing to draw
     * @param style the munition family's presentation constants
     * @param detail the level to build for; {@link ProjectileBodyDetail#CULLED} builds nothing
     * @return the quads, relative to the viewpoint, in the winding order a renderer emits them
     */
    public static List<Quad> build(
            Vector3dc centre, Vector3dc heading, MunitionVisualStyle style, ProjectileBodyDetail detail) {
        Objects.requireNonNull(centre, "centre");
        Objects.requireNonNull(heading, "heading");
        Objects.requireNonNull(style, "style");
        Objects.requireNonNull(detail, "detail");
        if (!detail.drawsGlow()) {
            return List.of();
        }
        Vector3d axis = unitAxis(heading);
        Vector3d alongHalf = new Vector3d(axis).mul(style.bodyHalfLengthMetres());
        Vector3d tail = new Vector3d(centre).sub(alongHalf);
        List<Quad> quads = new ArrayList<>(
                detail.drawsBody() ? MunitionVisualStyle.QUADS_PER_ROUND
                        : MunitionVisualStyle.QUADS_PER_DISTANT_ROUND);
        if (detail.drawsBody()) {
            Vector3d nose = new Vector3d(centre).add(alongHalf);
            Vector3d right = unitPerpendicular(axis);
            Vector3d up = new Vector3d(axis).cross(right).normalize();
            quads.add(slab(nose, tail, right, style.bodyHalfWidthMetres()));
            quads.add(slab(nose, tail, up, style.bodyHalfWidthMetres()));
        }
        quads.add(billboard(tail, style.glowHalfSizeMetres()));
        return List.copyOf(quads);
    }

    /** One rectangle spanning nose to tail, widened both ways along a unit perpendicular. */
    private static Quad slab(
            Vector3dc nose, Vector3dc tail, Vector3dc unitAcross, double halfWidthMetres) {
        Vector3d across = new Vector3d(unitAcross).mul(halfWidthMetres);
        return new Quad(
                Layer.BODY,
                new Vector3d(nose).add(across),
                new Vector3d(nose).sub(across),
                new Vector3d(tail).sub(across),
                new Vector3d(tail).add(across));
    }

    /**
     * A square quad centred on a point and square to the line of sight to it.
     *
     * <p>{@code centre} is already measured from the viewpoint, so it <i>is</i> the vector from the
     * viewer to the glow and no camera type is needed to face one. A glow landing exactly on the
     * viewpoint has no line of sight to be square to and falls back to a fixed world basis, which
     * keeps the quad non-degenerate in the one frame that can happen.
     */
    private static Quad billboard(Vector3dc centre, double halfSizeMetres) {
        Vector3d toViewer = new Vector3d(centre).negate();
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
        return new Quad(
                Layer.GLOW,
                new Vector3d(centre).sub(right).sub(up),
                new Vector3d(centre).add(right).sub(up),
                new Vector3d(centre).add(right).add(up),
                new Vector3d(centre).sub(right).add(up));
    }

    /** The round's own axis as a unit vector, never degenerate. */
    private static Vector3d unitAxis(Vector3dc heading) {
        Vector3d axis = new Vector3d(heading);
        if (!Double.isFinite(axis.lengthSquared()) || axis.lengthSquared() < DEGENERATE_EPSILON) {
            // A pose always carries a unit heading, so this is unreachable through the store; it is
            // here because a fixed direction is a better failure than a NaN in a vertex buffer.
            return new Vector3d(WORLD_EAST);
        }
        return axis.normalize();
    }

    /** A unit vector across the round's axis, never degenerate. */
    private static Vector3d unitPerpendicular(Vector3dc axis) {
        Vector3d candidate = new Vector3d(axis).cross(WORLD_UP);
        if (candidate.lengthSquared() < DEGENERATE_EPSILON) {
            candidate = new Vector3d(axis).cross(WORLD_EAST);
        }
        return candidate.normalize();
    }

    /** Which layer of the round a quad belongs to, and therefore how it is coloured. */
    public enum Layer {
        /** The oriented body: lit hull, drawn only at {@link ProjectileBodyDetail#FULL}. */
        BODY,
        /** The emissive engine glow, the one layer that survives to the far LOD. */
        GLOW
    }

    /**
     * One quad to draw, in the winding order a renderer should emit its vertices.
     *
     * @param layer which layer this quad belongs to
     * @param a the first corner
     * @param b the second corner
     * @param c the third corner
     * @param d the fourth corner
     */
    public record Quad(Layer layer, Vector3d a, Vector3d b, Vector3d c, Vector3d d) {

        public Quad {
            Objects.requireNonNull(layer, "layer");
            Objects.requireNonNull(a, "a");
            Objects.requireNonNull(b, "b");
            Objects.requireNonNull(c, "c");
            Objects.requireNonNull(d, "d");
        }
    }
}
