package dev.voidcraft.adapter.vs.client.weapon;

import dev.voidcraft.model.space.ModelPoint;
import java.util.Objects;
import org.joml.Matrix4dc;
import org.joml.Vector3d;
import org.joml.Vector3dc;

/**
 * Turns one ship-local beam shot into the world-space ribbon a renderer draws, using the ship's
 * current transform and nothing else.
 *
 * <p>Mirrors {@code ShieldRippleGeometry}'s coordinate-space discipline: a <b>point</b> goes
 * through {@link Matrix4dc#transformPosition}, and every returned coordinate is measured relative
 * to a caller-supplied viewpoint in {@code double} before a renderer casts to {@code float}, so a
 * tracer on a ship a few hundred thousand blocks from the origin stays welded to the hull instead
 * of jittering as the camera moves.
 *
 * <p>The ribbon's perpendicular is a fixed cross product against world-up rather than a
 * camera-facing billboard: simpler, and — since {@code ShieldFieldRenderer} already disables
 * culling to draw both sides of its own geometry — a defensible first cut for a tracer that only
 * needs to be visible, not always face-on. A beam aligned with world-up falls back to world-east so
 * the perpendicular is never degenerate.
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
        Vector3d beam = new Vector3d(endpoint).sub(origin);
        Vector3d right;
        if (beam.lengthSquared() < DEGENERATE_EPSILON) {
            // A zero-length shot (a hit at the mount's own cell) has no direction to be
            // perpendicular to; drawing something narrow and fixed beats refusing to draw at all.
            right = new Vector3d(WORLD_EAST).mul(halfWidthMetres);
        } else {
            Vector3d beamDir = new Vector3d(beam).normalize();
            Vector3d candidate = new Vector3d(beamDir).cross(WORLD_UP);
            if (candidate.lengthSquared() < DEGENERATE_EPSILON) {
                candidate = new Vector3d(beamDir).cross(WORLD_EAST);
            }
            right = candidate.normalize().mul(halfWidthMetres);
        }
        return new Tracer(origin, endpoint, right);
    }

    private static Vector3d position(Matrix4dc shipToWorld, ModelPoint point) {
        return shipToWorld.transformPosition(new Vector3d(point.x(), point.y(), point.z()));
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
