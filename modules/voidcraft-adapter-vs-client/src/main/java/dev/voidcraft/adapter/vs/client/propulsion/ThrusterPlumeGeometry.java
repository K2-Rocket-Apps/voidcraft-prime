package dev.voidcraft.adapter.vs.client.propulsion;

import dev.voidcraft.model.propulsion.ActuatorClass;
import dev.voidcraft.model.propulsion.ActuatorPlumeSample;
import dev.voidcraft.model.propulsion.ThrusterPlumeDetail;
import dev.voidcraft.model.propulsion.ThrusterPlumeStyle;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.ModelVector;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import org.joml.Matrix4dc;
import org.joml.Matrix4d;
import org.joml.Vector3d;
import org.joml.Vector3dc;

/**
 * Turns one ship's ship-local exhaust into the world-space geometry a renderer draws, using the
 * ship's current transform and nothing else.
 *
 * <p>Mirrors {@code ShieldBubbleGeometry} and {@code WeaponTracerGeometry}'s coordinate-space
 * discipline exactly: a <b>point</b> goes through {@link Matrix4dc#transformPosition}, a
 * <b>direction</b> through {@link Matrix4dc#transformDirection}, and every returned coordinate is
 * measured relative to a caller-supplied viewpoint in {@code double} before a renderer casts to
 * {@code float}. That is what keeps a plume welded to a nozzle on a hull a few hundred thousand
 * blocks from the world origin instead of jittering as the camera moves, and it is what makes a
 * plume follow the hull through rotation for free: the nozzle is a point and the exhaust axis is a
 * direction, so a rotating ship rotates both and a translating one moves only the first.
 *
 * <p>This is the whole coordinate boundary of the feature, and both levels of detail are built
 * here rather than in a second class, so there stays exactly one tested pure function between
 * ship-local space and the vertex buffer. Nothing downstream may rotate anything again.
 *
 * <p><b>The plume leaves the nozzle, not the ship.</b> The authoritative sample carries the thrust
 * direction — the force on the hull — so the exhaust axis is its negation, taken once through
 * {@link ActuatorPlumeSample#exhaustDirection()} and then transformed.
 */
public final class ThrusterPlumeGeometry {

    /** The world origin: pass this as the viewpoint to get absolute world coordinates. */
    public static final Vector3dc ORIGIN = new Vector3d(0.0, 0.0, 0.0);

    private static final Vector3dc WORLD_UP = new Vector3d(0.0, 1.0, 0.0);
    private static final Vector3dc WORLD_EAST = new Vector3d(1.0, 0.0, 0.0);
    private static final double DEGENERATE_EPSILON = 1.0e-9;

    /** How much of a cluster's summed intensity an aggregate glow is sized by. */
    private static final double AGGREGATE_GLOW_SIZE_METRES = 1.4;

    private ThrusterPlumeGeometry() {
    }

    /** Converts publication-relative sample points through their retained origin, never a current mass anchor. */
    public static Matrix4dc anchoredTransform(Matrix4dc rawModelToWorld, ModelPoint modelAnchor) {
        Objects.requireNonNull(rawModelToWorld, "rawModelToWorld");
        Objects.requireNonNull(modelAnchor, "modelAnchor");
        return new Matrix4d(rawModelToWorld).translate(modelAnchor.x(), modelAnchor.y(), modelAnchor.z());
    }

    /**
     * Builds every quad one ship's exhaust contributes this frame.
     *
     * @param shipToWorld the ship's model-to-world transform for this frame
     * @param emissions the ship's drawable plumes, already faded by the client store
     * @param detail the level of detail the ship's range selected
     * @param viewpoint the world point every returned coordinate is measured from; for a renderer
     *     this is the camera, and the nozzle flares and aggregate glows face it
     * @return the quads, relative to {@code viewpoint}; empty at
     *     {@link ThrusterPlumeDetail#CULLED} and for an empty emission list
     */
    public static List<Quad> buildShip(
            Matrix4dc shipToWorld,
            List<Emission> emissions,
            ThrusterPlumeDetail detail,
            Vector3dc viewpoint) {
        Objects.requireNonNull(shipToWorld, "shipToWorld");
        Objects.requireNonNull(emissions, "emissions");
        Objects.requireNonNull(detail, "detail");
        Objects.requireNonNull(viewpoint, "viewpoint");
        if (detail.drawsPlumes()) {
            List<Quad> quads = new ArrayList<>(emissions.size() * ThrusterPlumeStyle.QUADS_PER_PLUME);
            for (Emission emission : emissions) {
                quads.addAll(buildPlume(shipToWorld, emission, viewpoint));
            }
            return List.copyOf(quads);
        }
        if (detail.drawsAggregateGlows()) {
            return buildAggregate(shipToWorld, emissions, viewpoint);
        }
        return List.of();
    }

    /**
     * How far the nearest of a ship's nozzles is from the viewer, which is what selects the level
     * of detail.
     *
     * @param shipToWorld the ship's model-to-world transform for this frame
     * @param emissions the ship's drawable plumes
     * @param viewpoint the world point ranges are measured from
     * @return the nearest range in metres, or {@link Double#POSITIVE_INFINITY} when the ship has
     *     nothing to draw, which culls
     */
    public static double nearestRangeMetres(
            Matrix4dc shipToWorld, List<Emission> emissions, Vector3dc viewpoint) {
        Objects.requireNonNull(shipToWorld, "shipToWorld");
        Objects.requireNonNull(emissions, "emissions");
        Objects.requireNonNull(viewpoint, "viewpoint");
        double nearest = Double.POSITIVE_INFINITY;
        for (Emission emission : emissions) {
            double range = position(shipToWorld, emission.sample().position())
                    .sub(viewpoint)
                    .length();
            nearest = Math.min(nearest, range);
        }
        return nearest;
    }

    private static List<Quad> buildPlume(
            Matrix4dc shipToWorld, Emission emission, Vector3dc viewpoint) {
        ActuatorPlumeSample sample = emission.sample();
        ThrusterPlumeStyle style = ThrusterPlumeStyle.forClass(sample.actuatorClass());
        Vector3d cell = position(shipToWorld, sample.position()).sub(viewpoint);
        if (!ThrusterPlumeDetail.isDrawableRange(cell.length())) {
            // Per plume, not per ship: the ship's level of detail follows its nearest nozzle, so a
            // far coordinate on a near ship would otherwise reach a vertex buffer unexamined.
            return List.of();
        }
        Vector3d axis = direction(shipToWorld, sample.exhaustDirection());
        if (axis.lengthSquared() < DEGENERATE_EPSILON) {
            // A transform that collapses the exhaust axis leaves no plume to orient. Drawing
            // nothing for this actuator this frame beats emitting a degenerate quad.
            return List.of();
        }
        axis.normalize();
        // The published position is the actuator's own cell centre — inside an opaque block once
        // thrusters have real ones — and the renderer disables depth writes, not the depth test.
        // The plume therefore starts a block half-extent out along the exhaust, the way
        // ShieldFieldRenderer lifts its field off the hull it hugs.
        Vector3d root = new Vector3d(axis)
                .mul(ThrusterPlumeStyle.NOZZLE_OFFSET_METRES)
                .add(cell);
        Vector3d tip = new Vector3d(axis)
                .mul(ThrusterPlumeStyle.NOZZLE_OFFSET_METRES + style.lengthFor(emission.intensity()))
                .add(cell);
        Vector3d right = unitPerpendicular(axis, root);
        List<Quad> quads = new ArrayList<>(ThrusterPlumeStyle.QUADS_PER_PLUME);
        quads.add(ribbon(
                Layer.GLOW, emission, root, tip, right, style.glowHalfWidthMetres(),
                style.tipWidthFraction()));
        quads.add(ribbon(
                Layer.CORE, emission, root, tip, right, style.coreHalfWidthMetres(),
                style.tipWidthFraction()));
        quads.add(billboard(
                Layer.NOZZLE, emission, root, style.glowHalfWidthMetres()));
        return quads;
    }

    /**
     * Collapses a ship's plumes into at most
     * {@link ThrusterPlumeStyle#AGGREGATE_GLOWS_PER_SHIP} glows.
     *
     * <p>The brightest plumes seed the clusters and every other plume joins the seed it is nearest
     * to in ship-local space, so a hull's bow and stern banks stay two glows rather than averaging
     * into one in the middle of the ship. Deterministic, and bounded by the per-ship cap times the
     * glow count — never by the ship's block or thruster count.
     */
    private static List<Quad> buildAggregate(
            Matrix4dc shipToWorld, List<Emission> emissions, Vector3dc viewpoint) {
        if (emissions.isEmpty()) {
            return List.of();
        }
        List<Emission> drawable = new ArrayList<>(emissions);
        drawable.sort(Comparator.comparingDouble(Emission::intensity).reversed());
        int glowCount = Math.min(ThrusterPlumeStyle.AGGREGATE_GLOWS_PER_SHIP, drawable.size());
        List<Cluster> clusters = new ArrayList<>(glowCount);
        for (int index = 0; index < glowCount; index++) {
            clusters.add(new Cluster(drawable.get(index)));
        }
        for (int index = glowCount; index < drawable.size(); index++) {
            Emission emission = drawable.get(index);
            Cluster nearest = clusters.get(0);
            double nearestDistance = Double.POSITIVE_INFINITY;
            for (Cluster cluster : clusters) {
                double distance = cluster.seedDistanceSquared(emission);
                if (distance < nearestDistance) {
                    nearestDistance = distance;
                    nearest = cluster;
                }
            }
            nearest.add(emission);
        }
        List<Quad> quads = new ArrayList<>(clusters.size());
        for (Cluster cluster : clusters) {
            Emission glow = cluster.toEmission();
            Vector3d centre = position(shipToWorld, glow.sample().position()).sub(viewpoint);
            if (!ThrusterPlumeDetail.isDrawableRange(centre.length())) {
                continue;
            }
            quads.add(billboard(
                    Layer.AGGREGATE, glow, centre,
                    AGGREGATE_GLOW_SIZE_METRES * Math.sqrt(cluster.weight)));
        }
        return List.copyOf(quads);
    }

    private static Quad ribbon(
            Layer layer, Emission emission, Vector3dc nozzle, Vector3dc tip, Vector3dc right,
            double halfWidthMetres, double tipWidthFraction) {
        Vector3d atNozzle = new Vector3d(right).mul(halfWidthMetres);
        Vector3d atTip = new Vector3d(right).mul(halfWidthMetres * tipWidthFraction);
        return new Quad(
                layer,
                emission.sample().actuatorClass(),
                emission.sample().impaired(),
                emission.intensity(),
                new Vector3d(nozzle).add(atNozzle),
                new Vector3d(tip).add(atTip),
                new Vector3d(tip).sub(atTip),
                new Vector3d(nozzle).sub(atNozzle));
    }

    /**
     * A square billboard at a viewpoint-relative centre, square to the line of sight to it.
     *
     * <p>{@code centre} is already measured from the viewpoint, so it <i>is</i> the vector from the
     * viewer to the flare and no camera type is needed to face one — the same trick
     * {@code WeaponTracerGeometry} uses for its muzzle flash, and for the same reason.
     */
    private static Quad billboard(
            Layer layer, Emission emission, Vector3dc centre, double halfSizeMetres) {
        Vector3d toViewer = new Vector3d(centre).negate();
        Vector3d right;
        Vector3d up;
        if (toViewer.lengthSquared() < DEGENERATE_EPSILON) {
            right = new Vector3d(WORLD_EAST).mul(halfSizeMetres);
            up = new Vector3d(WORLD_UP).mul(halfSizeMetres);
        } else {
            Vector3d normal = toViewer.normalize();
            Vector3d side = new Vector3d(normal).cross(WORLD_UP);
            if (side.lengthSquared() < DEGENERATE_EPSILON) {
                side = new Vector3d(normal).cross(WORLD_EAST);
            }
            side.normalize();
            right = new Vector3d(side).mul(halfSizeMetres);
            up = new Vector3d(side).cross(normal).normalize().mul(halfSizeMetres);
        }
        return new Quad(
                layer,
                emission.sample().actuatorClass(),
                emission.sample().impaired(),
                emission.intensity(),
                new Vector3d(centre).add(right).add(up),
                new Vector3d(centre).sub(right).add(up),
                new Vector3d(centre).sub(right).sub(up),
                new Vector3d(centre).add(right).sub(up));
    }

    private static Vector3d position(Matrix4dc shipToWorld, ModelPoint point) {
        return shipToWorld.transformPosition(new Vector3d(point.x(), point.y(), point.z()));
    }

    private static Vector3d direction(Matrix4dc shipToWorld, ModelVector vector) {
        return shipToWorld.transformDirection(
                new Vector3d(vector.x(), vector.y(), vector.z()));
    }

    /**
     * The unit vector a plume is widened along: perpendicular to the exhaust and to the line of
     * sight, so a plume presents its width to the viewer at every angle but the one it is pointing
     * down. That case, and a plume drawn exactly at the viewpoint, fall back to a fixed world
     * basis so the quad is never degenerate.
     */
    private static Vector3d unitPerpendicular(Vector3dc axis, Vector3dc viewpointRelative) {
        Vector3d toViewer = new Vector3d(viewpointRelative).negate();
        Vector3d candidate = new Vector3d(axis).cross(toViewer);
        if (candidate.lengthSquared() < DEGENERATE_EPSILON) {
            candidate = new Vector3d(axis).cross(WORLD_UP);
        }
        if (candidate.lengthSquared() < DEGENERATE_EPSILON) {
            candidate = new Vector3d(axis).cross(WORLD_EAST);
        }
        return candidate.normalize();
    }

    /** Which layer of the effect a quad belongs to. */
    public enum Layer {

        /** The hot inner plume. */
        CORE,

        /** The coloured falloff around the core, which is where an impaired actuator shows. */
        GLOW,

        /** The flare where the exhaust leaves the hull. */
        NOZZLE,

        /** One distant ship's whole bank, collapsed. */
        AGGREGATE
    }

    /**
     * One plume to draw: the authoritative sample and how brightly it is burning this frame.
     *
     * @param sample the authoritative per-actuator state
     * @param intensity the faded magnitude, in {@code (0, 1]}
     */
    public record Emission(ActuatorPlumeSample sample, double intensity) {

        public Emission {
            Objects.requireNonNull(sample, "sample");
            if (!Double.isFinite(intensity) || intensity <= 0.0 || intensity > 1.0) {
                throw new IllegalArgumentException(
                        "intensity must be in (0, 1], got " + intensity);
            }
        }
    }

    /**
     * One quad of the effect, in viewpoint-relative world space.
     *
     * @param layer which layer this quad belongs to, which selects its colour and alpha
     * @param actuatorClass the emitting family, which selects the style
     * @param impaired whether the server said this actuator is held below its rating
     * @param intensity the faded magnitude the quad was built at
     * @param a the first corner
     * @param b the second corner
     * @param c the third corner
     * @param d the fourth corner
     */
    public record Quad(
            Layer layer,
            ActuatorClass actuatorClass,
            boolean impaired,
            double intensity,
            Vector3d a,
            Vector3d b,
            Vector3d c,
            Vector3d d) {

        public Quad {
            Objects.requireNonNull(layer, "layer");
            Objects.requireNonNull(actuatorClass, "actuatorClass");
            Objects.requireNonNull(a, "a");
            Objects.requireNonNull(b, "b");
            Objects.requireNonNull(c, "c");
            Objects.requireNonNull(d, "d");
        }
    }

    /** One aggregate glow under construction: a seed, a weighted centroid, and a total. */
    private static final class Cluster {

        private final ActuatorPlumeSample seed;
        private double weight;
        private double x;
        private double y;
        private double z;
        private boolean impaired;

        private Cluster(Emission emission) {
            this.seed = emission.sample();
            add(emission);
        }

        private void add(Emission emission) {
            ActuatorPlumeSample sample = emission.sample();
            double share = emission.intensity();
            weight += share;
            x += sample.position().x() * share;
            y += sample.position().y() * share;
            z += sample.position().z() * share;
            impaired |= sample.impaired();
        }

        private double seedDistanceSquared(Emission emission) {
            ModelPoint candidate = emission.sample().position();
            double dx = candidate.x() - seed.position().x();
            double dy = candidate.y() - seed.position().y();
            double dz = candidate.z() - seed.position().z();
            return dx * dx + dy * dy + dz * dz;
        }

        private Emission toEmission() {
            ModelPoint centroid = new ModelPoint(x / weight, y / weight, z / weight);
            // The seed's own class and direction stand for the cluster: a glow is a round
            // billboard, so only the class — which selects the colour — survives the collapse.
            ActuatorClass actuatorClass = seed.actuatorClass();
            return new Emission(
                    new ActuatorPlumeSample(
                            centroid,
                            seed.thrustDirection(),
                            actuatorClass,
                            Math.min(1.0, weight),
                            impaired),
                    Math.min(1.0, weight));
        }
    }
}
