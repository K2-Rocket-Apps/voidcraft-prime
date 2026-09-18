package dev.voidcraft.adapter.vs.client.weapon;

import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.weapon.WeaponBeamDetail;
import dev.voidcraft.model.weapon.WeaponTracerStyle;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import org.joml.Matrix4dc;
import org.joml.Vector3d;
import org.joml.Vector3dc;

/**
 * Turns one ship-local beam shot into the world-space geometry a renderer draws, using the ship's
 * current transform and nothing else.
 *
 * <p>Mirrors {@code ShieldRippleGeometry}'s coordinate-space discipline: a <b>point</b> goes
 * through {@link Matrix4dc#transformPosition}, a <b>direction</b> goes through
 * {@link Matrix4dc#transformDirection}, and every returned coordinate is measured relative to a
 * caller-supplied viewpoint in {@code double} before a renderer casts to {@code float}, so a tracer
 * on a ship a few hundred thousand blocks from the origin stays welded to the hull instead of
 * jittering as the camera moves. Everything fed in here is a point — the mount's firing position
 * and the ray's terminus — and the only direction the class needs, the beam's own, is the
 * difference of two already-transformed positions, which carries the ship's rotation for free and
 * cannot pick up its translation.
 *
 * <p>This is the whole coordinate-space boundary of the weapon effect, and Issue #149 deliberately
 * kept it that way: the layered discharge is built <i>here</i>, by
 * {@link #buildLayered(Matrix4dc, ModelPoint, ModelPoint, WeaponTracerStyle, Vector3dc)}, rather
 * than in a second geometry class, so there stays exactly one tested pure function between
 * ship-local space and the vertex buffer. Nothing downstream of it may rotate anything again.
 *
 * <p>The ribbon's perpendicular is a fixed cross product against world-up rather than a
 * camera-facing billboard: simpler, and — since {@code ShieldFieldRenderer} already disables
 * culling to draw both sides of its own geometry — a defensible first cut for a tracer that only
 * needs to be visible, not always face-on. A beam aligned with world-up falls back to world-east so
 * the perpendicular is never degenerate. The two <i>flashes</i> are billboards and do face the
 * camera, which they can do without a camera type because the viewpoint the caller already passes
 * is the camera: a flash's centre, being viewpoint-relative, is itself the line of sight to it.
 */
public final class WeaponTracerGeometry {

    /** The world origin: pass this as the viewpoint to get absolute world coordinates. */
    public static final Vector3dc ORIGIN = new Vector3d(0.0, 0.0, 0.0);

    private static final Vector3dc WORLD_UP = new Vector3d(0.0, 1.0, 0.0);
    private static final Vector3dc WORLD_EAST = new Vector3d(1.0, 0.0, 0.0);
    private static final double DEGENERATE_EPSILON = 1.0e-9;

    private WeaponTracerGeometry() {
    }

    /**
     * Builds the world-space ribbon for one tracer, in absolute world coordinates.
     *
     * @param shipToWorld the ship's model-to-world transform for this frame
     * @param originModel the shot's ship-local firing point
     * @param endpointModel the shot's ship-local terminus
     * @param halfWidthMetres half the ribbon's width, positive
     * @return the ribbon
     */
    public static Tracer build(
            Matrix4dc shipToWorld, ModelPoint originModel, ModelPoint endpointModel,
            double halfWidthMetres) {
        return build(shipToWorld, originModel, endpointModel, halfWidthMetres, ORIGIN);
    }

    /**
     * Builds the ribbon relative to a viewpoint, which is how a renderer should call it.
     *
     * @param shipToWorld the ship's model-to-world transform for this frame
     * @param originModel the shot's ship-local firing point
     * @param endpointModel the shot's ship-local terminus
     * @param halfWidthMetres half the ribbon's width, positive
     * @param viewpoint the world point every returned coordinate is measured from
     * @return the ribbon, relative to {@code viewpoint}
     */
    public static Tracer build(
            Matrix4dc shipToWorld, ModelPoint originModel, ModelPoint endpointModel,
            double halfWidthMetres, Vector3dc viewpoint) {
        Objects.requireNonNull(shipToWorld, "shipToWorld");
        Objects.requireNonNull(originModel, "originModel");
        Objects.requireNonNull(endpointModel, "endpointModel");
        Objects.requireNonNull(viewpoint, "viewpoint");
        if (!Double.isFinite(halfWidthMetres) || halfWidthMetres <= 0.0) {
            throw new IllegalArgumentException(
                    "half width must be finite and positive, got " + halfWidthMetres);
        }
        Vector3d origin = position(shipToWorld, originModel).sub(viewpoint);
        Vector3d endpoint = position(shipToWorld, endpointModel).sub(viewpoint);
        Vector3d unitRight = unitPerpendicular(origin, endpoint);
        return new Tracer(origin, endpoint, unitRight.mul(halfWidthMetres));
    }

    /**
     * Builds the whole layered discharge for one tracer: an outer glow, the hot core inside it, and
     * a camera-facing flash at each end.
     *
     * <p>Both ribbons share one centreline and one perpendicular — they are computed once and
     * scaled, not built twice — so the core cannot drift out of the glow it is meant to sit inside
     * at any transform.
     *
     * @param shipToWorld the ship's model-to-world transform for this frame
     * @param originModel the mount's ship-local firing point
     * @param endpointModel the shot's ship-local terminus, hit or max-range miss
     * @param style the firing kind's presentation constants
     * @param viewpoint the world point every returned coordinate is measured from; for a renderer
     *     this is the camera, and the flashes face it
     * @return the layered discharge, relative to {@code viewpoint}
     */
    public static Layered buildLayered(
            Matrix4dc shipToWorld, ModelPoint originModel, ModelPoint endpointModel,
            WeaponTracerStyle style, Vector3dc viewpoint) {
        Objects.requireNonNull(shipToWorld, "shipToWorld");
        Objects.requireNonNull(originModel, "originModel");
        Objects.requireNonNull(endpointModel, "endpointModel");
        Objects.requireNonNull(style, "style");
        Objects.requireNonNull(viewpoint, "viewpoint");
        Vector3d origin = position(shipToWorld, originModel).sub(viewpoint);
        Vector3d endpoint = position(shipToWorld, endpointModel).sub(viewpoint);
        Vector3d unitRight = unitPerpendicular(origin, endpoint);
        Tracer core = new Tracer(
                new Vector3d(origin),
                new Vector3d(endpoint),
                new Vector3d(unitRight).mul(style.coreHalfWidthMetres()));
        Tracer glow = new Tracer(
                new Vector3d(origin),
                new Vector3d(endpoint),
                new Vector3d(unitRight).mul(style.glowHalfWidthMetres()));
        Billboard muzzle = billboard(origin, style.muzzleFlashHalfSizeMetres());
        Billboard impact = billboard(endpoint, style.impactFlashHalfSizeMetres());
        return new Layered(core, glow, muzzle, impact);
    }

    private static Vector3d position(Matrix4dc shipToWorld, ModelPoint point) {
        return shipToWorld.transformPosition(new Vector3d(point.x(), point.y(), point.z()));
    }

    /** The unit perpendicular the ribbon is widened along, never degenerate. */
    private static Vector3d unitPerpendicular(Vector3dc origin, Vector3dc endpoint) {
        Vector3d beam = new Vector3d(endpoint).sub(origin);
        if (beam.lengthSquared() < DEGENERATE_EPSILON) {
            // A zero-length shot (a hit at the mount's own cell) has no direction to be
            // perpendicular to; drawing something narrow and fixed beats refusing to draw at all.
            return new Vector3d(WORLD_EAST);
        }
        Vector3d beamDir = beam.normalize();
        Vector3d candidate = new Vector3d(beamDir).cross(WORLD_UP);
        if (candidate.lengthSquared() < DEGENERATE_EPSILON) {
            candidate = new Vector3d(beamDir).cross(WORLD_EAST);
        }
        return candidate.normalize();
    }

    /**
     * A square billboard at a viewpoint-relative centre, square to the line of sight to it.
     *
     * <p>{@code centre} is already measured from the viewpoint, so it <i>is</i> the vector from the
     * viewer to the flash and no camera type is needed to face one. A flash that lands exactly on
     * the viewpoint has no line of sight to be square to and falls back to a fixed world basis,
     * which keeps the quad non-degenerate in the one frame that can happen.
     */
    private static Billboard billboard(Vector3dc centre, double halfSizeMetres) {
        Vector3d toViewer = new Vector3d(centre).negate();
        if (toViewer.lengthSquared() < DEGENERATE_EPSILON) {
            return new Billboard(
                    new Vector3d(centre),
                    new Vector3d(WORLD_EAST).mul(halfSizeMetres),
                    new Vector3d(WORLD_UP).mul(halfSizeMetres));
        }
        Vector3d normal = toViewer.normalize();
        Vector3d right = new Vector3d(normal).cross(WORLD_UP);
        if (right.lengthSquared() < DEGENERATE_EPSILON) {
            right = new Vector3d(normal).cross(WORLD_EAST);
        }
        right.normalize();
        Vector3d up = new Vector3d(right).cross(normal).normalize();
        return new Billboard(
                new Vector3d(centre), right.mul(halfSizeMetres), up.mul(halfSizeMetres));
    }

    /** Which layer of the discharge a quad belongs to, and therefore how it is coloured. */
    public enum Layer {
        /** The wide, dim, coloured outer ribbon. Drawn first, so the core sits over it. */
        GLOW,
        /** The narrow, bright, near-white inner ribbon. */
        CORE,
        /** The flash at the mount. */
        MUZZLE_FLASH,
        /** The flash where the shot lands. */
        IMPACT_FLASH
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

    /**
     * One discharge's whole geometry: two concentric ribbons and two flashes.
     *
     * @param core the hot inner ribbon
     * @param glow the coloured outer ribbon, sharing the core's centreline
     * @param muzzleFlash the flash at the mount
     * @param impactFlash the flash at the terminus
     */
    public record Layered(Tracer core, Tracer glow, Billboard muzzleFlash, Billboard impactFlash) {

        public Layered {
            Objects.requireNonNull(core, "core");
            Objects.requireNonNull(glow, "glow");
            Objects.requireNonNull(muzzleFlash, "muzzleFlash");
            Objects.requireNonNull(impactFlash, "impactFlash");
        }

        /**
         * Every quad this discharge contributes at one detail level, back to front.
         *
         * <p>This is the one place the per-frame cost of the effect is decided, which is why the
         * headroom test can assert a bound on it without a client running: at
         * {@link WeaponBeamDetail#FULL} it is exactly
         * {@link WeaponTracerStyle#QUADS_PER_TRACER} quads, at
         * {@link WeaponBeamDetail#CORE_ONLY} one, and at {@link WeaponBeamDetail#CULLED} none.
         *
         * @param detail how much of the effect to draw
         * @return the quads, in draw order
         */
        public List<Quad> quads(WeaponBeamDetail detail) {
            Objects.requireNonNull(detail, "detail");
            if (!detail.drawsCore()) {
                return List.of();
            }
            List<Quad> quads = new ArrayList<>(WeaponTracerStyle.QUADS_PER_TRACER);
            if (detail.drawsGlowAndFlashes()) {
                quads.add(ribbon(Layer.GLOW, glow));
            }
            quads.add(ribbon(Layer.CORE, core));
            if (detail.drawsGlowAndFlashes()) {
                quads.add(billboardQuad(Layer.MUZZLE_FLASH, muzzleFlash));
                quads.add(billboardQuad(Layer.IMPACT_FLASH, impactFlash));
            }
            return List.copyOf(quads);
        }

        private static Quad ribbon(Layer layer, Tracer tracer) {
            return new Quad(
                    layer,
                    tracer.originLeft(),
                    tracer.originRight(),
                    tracer.endpointRight(),
                    tracer.endpointLeft());
        }

        private static Quad billboardQuad(Layer layer, Billboard flash) {
            return new Quad(
                    layer,
                    flash.bottomLeft(),
                    flash.bottomRight(),
                    flash.topRight(),
                    flash.topLeft());
        }
    }

    /**
     * One tracer's world-space geometry: a flat ribbon from {@code origin} to {@code endpoint},
     * offset by {@code right} on either side.
     *
     * @param origin the ribbon's start, relative to the caller's viewpoint
     * @param endpoint the ribbon's end, relative to the caller's viewpoint
     * @param right the perpendicular half-width offset, already scaled
     */
    public record Tracer(Vector3d origin, Vector3d endpoint, Vector3d right) {

        public Tracer {
            Objects.requireNonNull(origin, "origin");
            Objects.requireNonNull(endpoint, "endpoint");
            Objects.requireNonNull(right, "right");
        }

        /** The start edge on the {@code -right} side. */
        public Vector3d originLeft() {
            return new Vector3d(origin).sub(right);
        }

        /** The start edge on the {@code +right} side. */
        public Vector3d originRight() {
            return new Vector3d(origin).add(right);
        }

        /** The end edge on the {@code -right} side. */
        public Vector3d endpointLeft() {
            return new Vector3d(endpoint).sub(right);
        }

        /** The end edge on the {@code +right} side. */
        public Vector3d endpointRight() {
            return new Vector3d(endpoint).add(right);
        }
    }
}
