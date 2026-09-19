package dev.voidcraft.adapter.vs.client.pointdefense;

import dev.voidcraft.model.pointdefense.InterceptFlashStyle;
import dev.voidcraft.model.pointdefense.PointDefenseTracerStyle;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.weapon.WeaponBeamDetail;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import org.joml.Matrix4dc;
import org.joml.Vector3d;
import org.joml.Vector3dc;

/**
 * Turns point-defense presentation into the world-space geometry a renderer draws.
 *
 * <p>Mirrors {@code WeaponTracerGeometry}'s coordinate-space discipline, and for the same reasons: a
 * <b>point</b> goes through {@link Matrix4dc#transformPosition}, every returned coordinate is
 * measured relative to a caller-supplied viewpoint in {@code double} before a renderer casts to
 * {@code float}, so an effect on a ship hundreds of thousands of blocks from the origin stays welded
 * to the hull instead of jittering as the camera moves. A streak's head and tail are the only inputs
 * that need the ship's transform; a kill flash is already a world point, and needs only the
 * viewpoint.
 *
 * <p>This is the whole coordinate-space boundary of point-defense presentation and it is one tested
 * pure function per effect. Nothing downstream of it may rotate anything again.
 *
 * <p>A streak's ribbon is turned to face the viewer about its own axis, and the flashes are
 * billboards, both without a camera type because a viewpoint-relative centre is itself the line of
 * sight. This is deliberately not the beam's technique of widening against world-up: a beam is
 * centimetres wide too, and a fixed widening direction leaves it edge-on from the wrong angle.
 */
public final class PointDefenseGeometry {

    /** The world origin: pass this as the viewpoint to get absolute world coordinates. */
    public static final Vector3dc ORIGIN = new Vector3d(0.0, 0.0, 0.0);

    /**
     * The range past which a streak or muzzle flash is not drawn, in metres. It is the broadcast
     * interest radius: past it a server never told this client about the shot, so drawing one would
     * be inventing it. The geometry module may not name the transport, so a test in the client
     * module pins this to {@code WeaponFireBroadcast.INTEREST_RADIUS_METRES}.
     */
    public static final double CULL_BEYOND_METRES = 192.0;

    private static final Vector3dc WORLD_UP = new Vector3d(0.0, 1.0, 0.0);
    private static final Vector3dc WORLD_EAST = new Vector3d(1.0, 0.0, 0.0);
    private static final double DEGENERATE_EPSILON = 1.0e-9;

    private PointDefenseGeometry() {
    }

    /**
     * Builds one streak: its head and tail, and the perpendicular its ribbons widen along.
     *
     * @param shipToWorld the firing ship's model-to-world transform for this frame
     * @param head the streak's leading end, in the ship's model space
     * @param tail the streak's trailing end, in the ship's model space
     * @param viewpoint the world point every returned coordinate is measured from; the camera
     * @return the streak, relative to {@code viewpoint}
     */
    public static Streak streak(
            Matrix4dc shipToWorld, ModelPoint head, ModelPoint tail, Vector3dc viewpoint) {
        Objects.requireNonNull(shipToWorld, "shipToWorld");
        Objects.requireNonNull(head, "head");
        Objects.requireNonNull(tail, "tail");
        Objects.requireNonNull(viewpoint, "viewpoint");
        Vector3d headWorld = position(shipToWorld, head).sub(viewpoint);
        Vector3d tailWorld = position(shipToWorld, tail).sub(viewpoint);
        return new Streak(headWorld, tailWorld, unitPerpendicular(tailWorld, headWorld));
    }

    /**
     * Builds the flash at a firing mount.
     *
     * @param shipToWorld the firing ship's model-to-world transform for this frame
     * @param origin the mount's firing point, in the ship's model space
     * @param viewpoint the world point every returned coordinate is measured from; the camera
     * @return the flash, or empty when the mount is past {@link #CULL_BEYOND_METRES} or at a
     *     coordinate that cannot be drawn
     */
    public static Optional<Quad> muzzleFlash(Matrix4dc shipToWorld, ModelPoint origin, Vector3dc viewpoint) {
        Objects.requireNonNull(shipToWorld, "shipToWorld");
        Objects.requireNonNull(origin, "origin");
        Objects.requireNonNull(viewpoint, "viewpoint");
        Vector3d centre = position(shipToWorld, origin).sub(viewpoint);
        if (!drawable(centre, CULL_BEYOND_METRES)) {
            return Optional.empty();
        }
        Vector3d[] axes = facingAxes(centre);
        return Optional.of(square(
                Layer.MUZZLE_FLASH, centre, axes[0], axes[1],
                PointDefenseTracerStyle.MUZZLE_FLASH_HALF_SIZE_METRES));
    }

    /**
     * Builds the kill flash for one committed interception.
     *
     * <p>Four quads and always four: a soft outer square, a bright inner one, and two thin spikes
     * crossed at a right angle in the plane the viewer sees, all square to the line of sight. The
     * whole thing sits inside a half size of {@link InterceptFlashStyle#GLOW_HALF_SIZE_METRES}, which is what keeps
     * it from being mistaken for a hull explosion.
     *
     * @param centre the interception's world position, measured from the viewpoint
     * @return the quads, or empty when the flash is past {@link InterceptFlashStyle#MAX_DRAW_RANGE_METRES}
     *     or at a coordinate that cannot be drawn
     */
    public static List<Quad> interceptFlash(Vector3dc centre) {
        Objects.requireNonNull(centre, "centre");
        Vector3d at = new Vector3d(centre);
        if (!drawable(at, InterceptFlashStyle.MAX_DRAW_RANGE_METRES)) {
            return List.of();
        }
        Vector3d[] axes = facingAxes(at);
        Vector3d right = axes[0];
        Vector3d up = axes[1];
        double reach = InterceptFlashStyle.GLOW_HALF_SIZE_METRES;
        double thin = InterceptFlashStyle.SPIKE_HALF_WIDTH_METRES;
        return List.of(
                square(Layer.FLASH_GLOW, at, right, up, InterceptFlashStyle.GLOW_HALF_SIZE_METRES),
                square(Layer.FLASH_CORE, at, right, up, InterceptFlashStyle.CORE_HALF_SIZE_METRES),
                rectangle(Layer.FLASH_SPIKE, at, right, up, reach, thin),
                rectangle(Layer.FLASH_SPIKE, at, right, up, thin, reach));
    }

    /**
     * A finite coordinate is not the same as a drawable one: a wire value of {@code 1e39} survives
     * every check on the way in and becomes {@code Infinity} the moment a renderer casts it to
     * {@code float}. {@link WeaponBeamDetail#MAX_DRAWABLE_RANGE_METRES} bounds it, and the culling
     * radius is always inside that.
     */
    private static boolean drawable(Vector3dc relativeToViewer, double cullBeyondMetres) {
        double range = relativeToViewer.length();
        return Double.isFinite(range)
                && range <= cullBeyondMetres
                && range <= WeaponBeamDetail.MAX_DRAWABLE_RANGE_METRES;
    }

    private static Vector3d position(Matrix4dc shipToWorld, ModelPoint point) {
        return shipToWorld.transformPosition(new Vector3d(point.x(), point.y(), point.z()));
    }

    /**
     * The unit perpendicular a ribbon is widened along, chosen to turn the ribbon to face the viewer,
     * and never degenerate.
     *
     * <p>A streak is four to twelve centimetres wide, so a ribbon widened against a fixed direction
     * such as world-up is not a small defect but an invisible one: seen from the same height as a
     * level streak it is exactly edge-on. This turns the ribbon about its own axis instead. Both ends
     * are already measured from the viewpoint, so the midpoint <i>is</i> the line of sight to the
     * streak and no camera type is needed.
     *
     * <p>Looking straight down a streak, or standing on it, there is no facing to be had, and the
     * ribbon falls back to world-up and then world-east, which keeps it non-degenerate in the one
     * frame that can happen.
     */
    private static Vector3d unitPerpendicular(Vector3dc tail, Vector3dc head) {
        Vector3d along = new Vector3d(head).sub(tail);
        if (along.lengthSquared() < DEGENERATE_EPSILON) {
            // A streak with no length has no direction to be perpendicular to; drawing something
            // narrow and fixed beats refusing to draw at all.
            return new Vector3d(WORLD_EAST);
        }
        Vector3d direction = along.normalize();
        Vector3d sight = new Vector3d(head).add(tail).mul(0.5);
        if (sight.lengthSquared() >= DEGENERATE_EPSILON) {
            Vector3d facing = new Vector3d(direction).cross(sight.normalize());
            if (facing.lengthSquared() >= DEGENERATE_EPSILON) {
                return facing.normalize();
            }
        }
        Vector3d candidate = new Vector3d(direction).cross(WORLD_UP);
        if (candidate.lengthSquared() < DEGENERATE_EPSILON) {
            candidate = new Vector3d(direction).cross(WORLD_EAST);
        }
        return candidate.normalize();
    }

    /**
     * Two unit vectors spanning the plane square to the line of sight to {@code centre}: right, then
     * up. {@code centre} is already measured from the viewpoint, so it <i>is</i> the vector from the
     * viewer to the effect. One exactly on the viewpoint has no line of sight and falls back to a
     * fixed world basis, which keeps the quad non-degenerate in the one frame that can happen.
     */
    private static Vector3d[] facingAxes(Vector3dc centre) {
        Vector3d towardsViewer = new Vector3d(centre).negate();
        if (towardsViewer.lengthSquared() < DEGENERATE_EPSILON) {
            return new Vector3d[] {new Vector3d(WORLD_EAST), new Vector3d(WORLD_UP)};
        }
        Vector3d normal = towardsViewer.normalize();
        Vector3d right = new Vector3d(normal).cross(WORLD_UP);
        if (right.lengthSquared() < DEGENERATE_EPSILON) {
            right = new Vector3d(normal).cross(WORLD_EAST);
        }
        right.normalize();
        Vector3d up = new Vector3d(right).cross(normal).normalize();
        return new Vector3d[] {right, up};
    }

    private static Quad square(Layer layer, Vector3dc centre, Vector3dc right, Vector3dc up, double halfSize) {
        return rectangle(layer, centre, right, up, halfSize, halfSize);
    }

    private static Quad rectangle(
            Layer layer, Vector3dc centre, Vector3dc right, Vector3dc up, double halfAcross, double halfUp) {
        Vector3d across = new Vector3d(right).mul(halfAcross);
        Vector3d rise = new Vector3d(up).mul(halfUp);
        return new Quad(
                layer,
                new Vector3d(centre).sub(across).sub(rise),
                new Vector3d(centre).add(across).sub(rise),
                new Vector3d(centre).add(across).add(rise),
                new Vector3d(centre).sub(across).add(rise));
    }

    /** Which part of which effect a quad belongs to, and therefore how it is coloured. */
    public enum Layer {
        /** A streak's wide, dim, coloured outer ribbon. */
        STREAK_GLOW,
        /**
         * A streak's bright inner ribbon. At {@link WeaponBeamDetail#CORE_ONLY} this same layer carries
         * the wider far-field ribbon, because a filament a few centimetres wide is under a pixel there.
         */
        STREAK_CORE,
        /** The flash at the mount a burst fires from. */
        MUZZLE_FLASH,
        /** A kill flash's soft outer square. */
        FLASH_GLOW,
        /** A kill flash's bright inner square. */
        FLASH_CORE,
        /** One of a kill flash's two crossed spikes. */
        FLASH_SPIKE
    }

    /**
     * One quad to draw, in the winding order a renderer should emit its vertices.
     *
     * @param layer which part of the effect this quad is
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

    /**
     * One streak's geometry, relative to the viewpoint it was built for.
     *
     * @param head the leading end
     * @param tail the trailing end
     * @param unitRight the unit perpendicular both ribbons widen along
     */
    public record Streak(Vector3d head, Vector3d tail, Vector3d unitRight) {

        public Streak {
            Objects.requireNonNull(head, "head");
            Objects.requireNonNull(tail, "tail");
            Objects.requireNonNull(unitRight, "unitRight");
        }

        /**
         * Every quad this streak contributes at one detail level.
         *
         * <p>The one place a streak's per-frame cost is decided: at {@link WeaponBeamDetail#FULL} it
         * is {@link PointDefenseTracerStyle#QUADS_PER_STREAK}, at {@link WeaponBeamDetail#CORE_ONLY}
         * one, and at {@link WeaponBeamDetail#CULLED} none. The far-field fallback is one ribbon at the
         * mean of the core and glow widths rather than the bare core, for the reason
         * {@code WeaponTracerStyle#distantHalfWidthMetres} gives: a fallback that degrades into
         * invisibility is not a level of detail.
         *
         * @param detail how much of the streak to draw
         * @return the quads, in draw order
         */
        public List<Quad> quads(WeaponBeamDetail detail) {
            Objects.requireNonNull(detail, "detail");
            if (!detail.drawsCore()) {
                return List.of();
            }
            if (!detail.drawsGlowAndFlashes()) {
                return List.of(ribbon(
                        Layer.STREAK_CORE,
                        (PointDefenseTracerStyle.CORE_HALF_WIDTH_METRES
                                + PointDefenseTracerStyle.GLOW_HALF_WIDTH_METRES) / 2.0));
            }
            return List.of(
                    ribbon(Layer.STREAK_GLOW, PointDefenseTracerStyle.GLOW_HALF_WIDTH_METRES),
                    ribbon(Layer.STREAK_CORE, PointDefenseTracerStyle.CORE_HALF_WIDTH_METRES));
        }

        private Quad ribbon(Layer layer, double halfWidthMetres) {
            Vector3d across = new Vector3d(unitRight).mul(halfWidthMetres);
            return new Quad(
                    layer,
                    new Vector3d(tail).sub(across),
                    new Vector3d(tail).add(across),
                    new Vector3d(head).add(across),
                    new Vector3d(head).sub(across));
        }
    }
}
