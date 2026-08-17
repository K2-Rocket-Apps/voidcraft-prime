package dev.voidcraft.adapter.vs.client.shield;

import dev.voidcraft.model.shield.ShieldRippleSpec;
import dev.voidcraft.model.shield.ShieldSurfaceAnchor;
import dev.voidcraft.model.space.ModelVector;
import java.util.Objects;
import org.joml.Matrix4dc;
import org.joml.Vector3d;
import org.joml.Vector3dc;

/**
 * Turns one ship-local {@link ShieldRippleSpec} into the world-space band a renderer draws, using
 * the ship's current transform and nothing else.
 *
 * <p>This is the coordinate-space boundary of the whole feature, and it is deliberately one small
 * pure function so it can be tested against translated, rotated, and simultaneously
 * translated-and-rotated transforms with no client running. Everything upstream of it is ship-local
 * — the server classified the region in model space, clamped the anchor in model space, and the
 * presentation layer sized the ripple in model metres — so a ripple follows a manoeuvring ship for
 * free. Everything downstream of it is world space and must not rotate anything again.
 *
 * <p>Two rules are enforced here rather than left to a caller's discipline:
 *
 * <ul>
 *   <li>a <b>point</b> goes through {@link Matrix4dc#transformPosition}, a <b>direction</b> goes
 *       through {@link Matrix4dc#transformDirection}. Sending the outward axis through the position
 *       transform would add the ship's world position to a unit vector, which is the classic
 *       version of this bug and looks almost right on a ship parked near the origin;</li>
 *   <li>the band is a flat annulus on <i>one region's face</i>, built from that face's own two
 *       tangents. There is no code path here that can produce a sphere, a shell, or anything else
 *       centred on the ship — a whole-ship bubble is not a mis-tuned parameter away, it is
 *       unrepresentable.</li>
 * </ul>
 */
public final class ShieldRippleGeometry {

    /** Fewest ring segments a band may be built with. */
    public static final int MIN_SEGMENTS = 8;

    /** Most ring segments a band may be built with, bounding per-effect vertex work. */
    public static final int MAX_SEGMENTS = 48;

    /**
     * How much of the ripple's radius the visible band occupies. The band is the moving wavefront;
     * the disc inside it is deliberately empty so the effect reads as a ripple spreading from the
     * impact rather than as a growing plate.
     */
    private static final double BAND_FRACTION = 0.35;

    /** The world origin: pass this as the viewpoint to get absolute world coordinates. */
    public static final Vector3dc ORIGIN = new Vector3d(0.0, 0.0, 0.0);

    private ShieldRippleGeometry() {
    }

    /**
     * Builds the world-space annulus for one ripple.
     *
     * @param shipToWorld the ship's model-to-world transform for this frame; for a client this is
     *     the interpolated <i>render</i> transform, not the last tick's simulation transform
     * @param spec the ripple to draw
     * @param surfaceOffsetMetres how far outside the face plane to lift the band, to avoid
     *     z-fighting with the hull it hugs; non-negative
     * @param segments how many segments to build the ring from,
     *     {@value #MIN_SEGMENTS}..{@value #MAX_SEGMENTS}
     * @return the band, in absolute world coordinates
     */
    public static Band build(
            Matrix4dc shipToWorld,
            ShieldRippleSpec spec,
            double surfaceOffsetMetres,
            int segments) {
        return build(shipToWorld, spec, surfaceOffsetMetres, segments, ORIGIN);
    }

    /**
     * Builds the annulus relative to a viewpoint, which is how a renderer should call it.
     *
     * <p>The subtraction happens here, in {@code double}, because the caller's next act is to cast
     * to {@code float} for a vertex buffer. A ship at a few hundred thousand blocks out has world
     * coordinates whose float ULP is measured in centimetres and, further out, in metres; taking
     * the difference first is what keeps the ripple welded to the hull instead of jittering beside
     * it as the camera moves. Vanilla's own renderers subtract the camera in {@code double} for the
     * same reason.
     *
     * @param shipToWorld the ship's model-to-world transform for this frame
     * @param spec the ripple to draw
     * @param surfaceOffsetMetres how far outside the face plane to lift the band, non-negative
     * @param segments how many segments to build the ring from
     * @param viewpoint the world point every returned coordinate is measured from; pass
     *     {@link #ORIGIN} for absolute world coordinates
     * @return the band, relative to {@code viewpoint}
     */
    public static Band build(
            Matrix4dc shipToWorld,
            ShieldRippleSpec spec,
            double surfaceOffsetMetres,
            int segments,
            Vector3dc viewpoint) {
        Objects.requireNonNull(shipToWorld, "shipToWorld");
        Objects.requireNonNull(spec, "spec");
        Objects.requireNonNull(viewpoint, "viewpoint");
        if (!Double.isFinite(surfaceOffsetMetres) || surfaceOffsetMetres < 0.0) {
            throw new IllegalArgumentException(
                    "surface offset must be finite and non-negative, got " + surfaceOffsetMetres);
        }
        if (segments < MIN_SEGMENTS || segments > MAX_SEGMENTS) {
            throw new IllegalArgumentException(
                    "segments must be " + MIN_SEGMENTS + ".." + MAX_SEGMENTS + ", got " + segments);
        }
        ShieldSurfaceAnchor anchor = spec.anchor();
        Vector3d centre = position(shipToWorld,
                anchor.point().x() + anchor.outward().x() * surfaceOffsetMetres,
                anchor.point().y() + anchor.outward().y() * surfaceOffsetMetres,
                anchor.point().z() + anchor.outward().z() * surfaceOffsetMetres)
                .sub(viewpoint);
        Vector3d outward = direction(shipToWorld, anchor.outward()).normalize();
        Vector3d tangentU = direction(shipToWorld, anchor.tangentU());
        Vector3d tangentV = direction(shipToWorld, anchor.tangentV());
        double outer = spec.radiusMetres();
        double inner = outer * (1.0 - BAND_FRACTION);
        double[] outerRing = new double[(segments + 1) * 3];
        double[] innerRing = new double[(segments + 1) * 3];
        for (int i = 0; i <= segments; i++) {
            double angle = 2.0 * Math.PI * i / segments;
            double cos = Math.cos(angle);
            double sin = Math.sin(angle);
            writeRingPoint(outerRing, i, centre, tangentU, tangentV, cos * outer, sin * outer);
            writeRingPoint(innerRing, i, centre, tangentU, tangentV, cos * inner, sin * inner);
        }
        return new Band(centre, outward, outerRing, innerRing, segments);
    }

    /**
     * The world-space centre of a ripple, for a positional sound or a distance cull.
     *
     * @param shipToWorld the ship's model-to-world transform
     * @param anchor the face anchor
     * @return the anchor point in world coordinates
     */
    public static Vector3d centreInWorld(Matrix4dc shipToWorld, ShieldSurfaceAnchor anchor) {
        Objects.requireNonNull(shipToWorld, "shipToWorld");
        Objects.requireNonNull(anchor, "anchor");
        return position(shipToWorld, anchor.point().x(), anchor.point().y(), anchor.point().z());
    }

    private static void writeRingPoint(
            double[] ring,
            int index,
            Vector3d centre,
            Vector3d tangentU,
            Vector3d tangentV,
            double alongU,
            double alongV) {
        int base = index * 3;
        ring[base] = centre.x + tangentU.x * alongU + tangentV.x * alongV;
        ring[base + 1] = centre.y + tangentU.y * alongU + tangentV.y * alongV;
        ring[base + 2] = centre.z + tangentU.z * alongU + tangentV.z * alongV;
    }

    private static Vector3d position(Matrix4dc shipToWorld, double x, double y, double z) {
        return shipToWorld.transformPosition(new Vector3d(x, y, z));
    }

    private static Vector3d direction(Matrix4dc shipToWorld, ModelVector axis) {
        return shipToWorld.transformDirection(new Vector3d(axis.x(), axis.y(), axis.z()));
    }

    /**
     * One ripple's world-space geometry.
     *
     * <p>The rings are flat {@code xyz} triples, {@code segments + 1} points each with the last
     * repeating the first, so a caller can emit a closed triangle strip without wrapping logic.
     *
     * @param centre the world-space centre of the ripple
     * @param outward the unit world-space outward normal of the struck face
     * @param outerRing the outer ring's points, {@code (segments + 1) * 3} doubles
     * @param innerRing the inner ring's points, same length
     * @param segments how many segments the rings were built with
     */
    public record Band(
            Vector3d centre, Vector3d outward, double[] outerRing, double[] innerRing,
            int segments) {

        public Band {
            Objects.requireNonNull(centre, "centre");
            Objects.requireNonNull(outward, "outward");
            Objects.requireNonNull(outerRing, "outerRing");
            Objects.requireNonNull(innerRing, "innerRing");
            if (outerRing.length != (segments + 1) * 3 || innerRing.length != outerRing.length) {
                throw new IllegalArgumentException(
                        "ring arrays must hold " + ((segments + 1) * 3) + " doubles each");
            }
        }

        /**
         * The world {@code x} of one outer-ring point.
         *
         * @param index the point index, {@code 0..segments}
         * @return the coordinate
         */
        public double outerX(int index) {
            return outerRing[index * 3];
        }

        /**
         * The world {@code y} of one outer-ring point.
         *
         * @param index the point index, {@code 0..segments}
         * @return the coordinate
         */
        public double outerY(int index) {
            return outerRing[index * 3 + 1];
        }

        /**
         * The world {@code z} of one outer-ring point.
         *
         * @param index the point index, {@code 0..segments}
         * @return the coordinate
         */
        public double outerZ(int index) {
            return outerRing[index * 3 + 2];
        }

        /**
         * The world {@code x} of one inner-ring point.
         *
         * @param index the point index, {@code 0..segments}
         * @return the coordinate
         */
        public double innerX(int index) {
            return innerRing[index * 3];
        }

        /**
         * The world {@code y} of one inner-ring point.
         *
         * @param index the point index, {@code 0..segments}
         * @return the coordinate
         */
        public double innerY(int index) {
            return innerRing[index * 3 + 1];
        }

        /**
         * The world {@code z} of one inner-ring point.
         *
         * @param index the point index, {@code 0..segments}
         * @return the coordinate
         */
        public double innerZ(int index) {
            return innerRing[index * 3 + 2];
        }
    }
}
