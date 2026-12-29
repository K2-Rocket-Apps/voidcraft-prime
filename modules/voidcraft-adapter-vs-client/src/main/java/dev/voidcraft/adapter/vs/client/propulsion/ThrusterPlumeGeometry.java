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
        return buildShip(shipToWorld, emissions, detail, viewpoint, 0.0, true);
    }

    /** Builds one frame; phase only changes flowing light inside an already-published burn. */
    public static List<Quad> buildShip(
            Matrix4dc shipToWorld,
            List<Emission> emissions,
            ThrusterPlumeDetail detail,
            Vector3dc viewpoint,
            double clientTime,
            boolean reducedMotion) {
        Objects.requireNonNull(shipToWorld, "shipToWorld");
        Objects.requireNonNull(emissions, "emissions");
        Objects.requireNonNull(detail, "detail");
        Objects.requireNonNull(viewpoint, "viewpoint");
        if (detail.drawsPlumes()) {
            List<Quad> quads = new ArrayList<>(emissions.size() * ThrusterPlumeStyle.QUADS_PER_PLUME);
            for (Emission emission : emissions) {
                quads.addAll(buildPlume(shipToWorld, emission, viewpoint, clientTime, reducedMotion));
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
            Matrix4dc shipToWorld, Emission emission, Vector3dc viewpoint,
            double clientTime, boolean reducedMotion) {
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
        // ShieldFieldRenderer lifts its field off the hull it hugs, or at the mouth of a nozzle
        // that stands further out than that.
        Vector3d root = new Vector3d(axis)
                .mul(emission.nozzleOffsetMetres())
                .add(cell);
        Vector3d right = unitPerpendicular(axis, root);
        Vector3d cross = new Vector3d(axis).cross(right).normalize();
        List<Quad> quads = new ArrayList<>(ThrusterPlumeStyle.QUADS_PER_PLUME);
        double length = style.lengthFor(emission.intensity());
        double phase = reducedMotion || !Double.isFinite(clientTime)
                ? 0.0 : (clientTime % 4096.0) * 0.32;
        Vector3d diagonal = new Vector3d(right).add(cross).normalize();
        Vector3dc[] planes = {right, cross, diagonal};
        // Two narrow, colored filaments anchor the eye at the physical mouth. The first
        // filament intentionally begins exactly at root for the origin/facing contract.
        Vector3d tip = new Vector3d(axis).mul(length * 0.38).add(root);
        for (int plane = 0; plane < 2; plane++) {
            quads.add(flameRibbon(Layer.CORE, emission, root, tip, planes[plane],
                    style.coreHalfWidthMetres(), style.coreHalfWidthMetres() * 0.08,
                    0.92, 0.0));
        }
        // Staggered pieces retain a dense body while making stepped, flickering edges.
        double[] width = {0.92, 0.78, 0.86, 0.48, 0.06};
        for (int plane = 0; plane < 3; plane++) {
            for (int segment = 0; segment < 4; segment++) {
                double start = segment * 0.25;
                double end = (segment + 1) * 0.25;
                double flutter = Math.sin(phase * 3.1 + plane * 2.2 + segment * 1.7);
                double nearWidth = style.glowHalfWidthMetres() * width[segment]
                        * (1.0 + flutter * 0.10);
                double farWidth = style.glowHalfWidthMetres() * width[segment == 3 ? 4 : segment]
                        * (1.0 + flutter * 0.10);
                double stagger = segment == 0 ? 0 : plane * 0.035 + flutter * 0.018;
                Vector3d near = new Vector3d(axis).mul(length * (start + stagger)).add(root);
                Vector3d far = new Vector3d(axis).mul(length * (end + stagger)).add(root);
                double alphaNear = 0.82 - start * 0.42;
                double alphaFar = segment == 3 ? 0.0 : 0.72 - end * 0.38;
                quads.add(flameRibbon(Layer.GLOW, emission, near, far, planes[plane],
                        nearWidth, farWidth, alphaNear, alphaFar));
            }
        }
        // Short hot chunks break up the interior, visibly drifting down the jet.
        for (int plane = 0; plane < 2; plane++) {
            for (int chunk = 0; chunk < 3; chunk++) {
                double travel = reducedMotion ? (chunk + 0.5) / 3.0
                        : fractional(phase * 0.22 + (chunk + plane * 0.3) / 3.0);
                Vector3d near = new Vector3d(axis).mul(length * (0.13 + travel * 0.62))
                        .add(root).add(new Vector3d(planes[plane]).mul((chunk - 1) * 0.18));
                Vector3d far = new Vector3d(axis).mul(length * (0.23 + travel * 0.62))
                        .add(root).add(new Vector3d(planes[plane]).mul((chunk - 1) * 0.18));
                quads.add(flameRibbon(Layer.CORE, emission, near, far, planes[plane],
                        style.coreHalfWidthMetres() * 1.55,
                        style.coreHalfWidthMetres() * 0.75, 0.66, 0.0));
            }
        }
        // Outer tongues protrude past the main silhouette at unequal distances, then fray away.
        for (int plane = 0; plane < 2; plane++) {
            for (int tongue = 0; tongue < 3; tongue++) {
                double start = 0.38 + tongue * 0.15 + plane * 0.045;
                double end = Math.min(1.12, start + 0.22 + tongue * 0.035);
                double flutter = Math.sin(phase * 4.2 + tongue * 2.5 + plane);
                Vector3d side = new Vector3d(planes[plane]);
                Vector3d near = new Vector3d(axis).mul(length * start).add(root)
                        .add(new Vector3d(side).mul((tongue - 1) * 0.12));
                Vector3d far = new Vector3d(axis).mul(length * end).add(root)
                        .add(new Vector3d(side).mul((tongue - 1) * 0.16 + flutter * 0.08));
                quads.add(flameRibbon(Layer.HALO, emission, near, far, side,
                        style.glowHalfWidthMetres() * 0.32,
                        style.glowHalfWidthMetres() * 0.025, 0.46, 0.0));
            }
        }
        // Eight translucent triangular sectors make a bounded, round mouth flare.
        for (int sector = 0; sector < 8; sector++) {
            quads.add(nozzleSector(emission, root, right, cross,
                    style.glowHalfWidthMetres() * 0.62, sector));
        }
        for (int flash = 0; flash < 2; flash++) {
            double travel = reducedMotion ? (flash + 1) / 3.0
                    : fractional(phase * 0.2 + flash * 0.5);
            Vector3d centre = new Vector3d(axis).mul(length * (0.2 + travel * 0.6)).add(root);
            quads.add(diamond(emission, centre, axis, planes[flash],
                    style.coreHalfWidthMetres() * (0.95 - travel * 0.35),
                    0.28 + 0.08 * Math.sin(phase * Math.PI * 2)));
        }
        return quads;
    }

    private static double fractional(double value) {
        return value - Math.floor(value);
    }

    private static Quad flameRibbon(
            Layer layer, Emission emission, Vector3dc near, Vector3dc far,
            Vector3dc side, double nearWidth, double farWidth,
            double nearAlpha, double farAlpha) {
        Vector3d nearOffset = new Vector3d(side).mul(nearWidth);
        Vector3d farOffset = new Vector3d(side).mul(farWidth);
        return new Quad(layer, emission.sample().actuatorClass(), emission.sample().impaired(),
                emission.intensity(),
                new Vector3d(near).add(nearOffset), new Vector3d(far).add(farOffset),
                new Vector3d(far).sub(farOffset), new Vector3d(near).sub(nearOffset),
                nearAlpha, farAlpha, farAlpha, nearAlpha, emission.palette());
    }

    private static Quad nozzleSector(
            Emission emission, Vector3dc root, Vector3dc right, Vector3dc cross,
            double radius, int sector) {
        double a = sector * Math.PI / 4.0;
        double b = (sector + 1) * Math.PI / 4.0;
        Vector3d first = new Vector3d(right).mul(Math.cos(a) * radius)
                .add(new Vector3d(cross).mul(Math.sin(a) * radius)).add(root);
        Vector3d second = new Vector3d(right).mul(Math.cos(b) * radius)
                .add(new Vector3d(cross).mul(Math.sin(b) * radius)).add(root);
        return new Quad(Layer.NOZZLE, emission.sample().actuatorClass(),
                emission.sample().impaired(), emission.intensity(),
                new Vector3d(root), first, second, new Vector3d(root),
                0.72, 0.0, 0.0, 0.72, emission.palette());
    }

    /**
     * The exact nozzle mouth in world space, for depositing fixed-position trail history.
     *
     * @param nozzleOffsetMetres how far the mouth is from the actuator's cell centre
     */
    public static ThrusterTrailHistory.WorldPoint nozzleWorld(
            Matrix4dc shipToWorld, ActuatorPlumeSample sample, double nozzleOffsetMetres) {
        Vector3d axis = direction(shipToWorld, sample.exhaustDirection());
        if (axis.lengthSquared() < DEGENERATE_EPSILON) {
            throw new IllegalArgumentException("collapsed exhaust direction");
        }
        Vector3d mouth = position(shipToWorld, sample.position())
                .add(axis.normalize().mul(nozzleOffsetMetres));
        return new ThrusterTrailHistory.WorldPoint(mouth.x, mouth.y, mouth.z);
    }

    /** World-space wake segments are never transformed by the current ship pose. */
    public static List<Quad> buildTrail(
            ThrusterTrailHistory.Trail trail, long tick, Vector3dc viewpoint) {
        return ThrusterWakeGeometry.build(trail, tick, viewpoint);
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
            double halfWidthMetres, double tipWidthFraction,
            double alphaAtNozzle, double alphaAtTip) {
        return ribbon(layer, emission.sample().actuatorClass(), emission.sample().impaired(),
                emission.intensity(), nozzle, tip, right, halfWidthMetres, tipWidthFraction,
                alphaAtNozzle, alphaAtTip);
    }

    private static Quad ribbon(
            Layer layer, ActuatorClass actuatorClass, boolean impaired, double intensity,
            Vector3dc nozzle, Vector3dc tip, Vector3dc right,
            double halfWidthMetres, double tipWidthFraction,
            double alphaAtNozzle, double alphaAtTip) {
        Vector3d atNozzle = new Vector3d(right).mul(halfWidthMetres);
        Vector3d atTip = new Vector3d(right).mul(halfWidthMetres * tipWidthFraction);
        return new Quad(
                layer,
                actuatorClass,
                impaired,
                intensity,
                new Vector3d(nozzle).add(atNozzle),
                new Vector3d(tip).add(atTip),
                new Vector3d(tip).sub(atTip),
                new Vector3d(nozzle).sub(atNozzle),
                alphaAtNozzle, alphaAtTip, alphaAtTip, alphaAtNozzle);
    }

    private static Quad diamond(
            Emission emission, Vector3dc centre, Vector3dc axis, Vector3dc right,
            double width, double alpha) {
        Vector3d along = new Vector3d(axis).mul(width * 1.6);
        Vector3d across = new Vector3d(right).mul(width);
        return new Quad(Layer.SHOCK, emission.sample().actuatorClass(),
                emission.sample().impaired(), emission.intensity(),
                new Vector3d(centre).sub(along), new Vector3d(centre).add(across),
                new Vector3d(centre).add(along), new Vector3d(centre).sub(across),
                0.0, alpha, 0.0, alpha, emission.palette());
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
                new Vector3d(centre).add(right).sub(up),
                0.65, 0.65, 0.65, 0.65, emission.palette());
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

        /** Wide violet-blue atmospheric scatter outside the cyan layer. */
        HALO,

        /** The flare where the exhaust leaves the hull. */
        NOZZLE,

        /** Flowing compression light inside the jet. */
        SHOCK,

        /** Displaced world-space wake glow. */
        TRAIL_GLOW,

        /** Displaced world-space wake core. */
        TRAIL_CORE,

        /** One distant ship's whole bank, collapsed. */
        AGGREGATE
    }

    /**
     * One plume to draw: the authoritative sample and how brightly it is burning this frame.
     *
     * @param sample the authoritative per-actuator state
     * @param intensity the faded magnitude, in {@code (0, 1]}
     * @param palette the colours its nozzle burns in
     * @param nozzleOffsetMetres how far its nozzle's mouth is from its cell centre, at least
     *     {@link ThrusterPlumeStyle#NOZZLE_OFFSET_METRES}
     */
    public record Emission(
            ActuatorPlumeSample sample, double intensity, ThrusterPlumeStyle.Palette palette,
            double nozzleOffsetMetres) {

        public Emission(ActuatorPlumeSample sample, double intensity) {
            this(sample, intensity,
                    ThrusterPlumeStyle.defaultPalette(sample.actuatorClass()));
        }

        /** A plume from a nozzle that ends at its block's own face. */
        public Emission(
                ActuatorPlumeSample sample, double intensity, ThrusterPlumeStyle.Palette palette) {
            this(sample, intensity, palette, ThrusterPlumeStyle.NOZZLE_OFFSET_METRES);
        }

        public Emission {
            Objects.requireNonNull(sample, "sample");
            Objects.requireNonNull(palette, "palette");
            if (!Double.isFinite(intensity) || intensity <= 0.0 || intensity > 1.0) {
                throw new IllegalArgumentException(
                        "intensity must be in (0, 1], got " + intensity);
            }
            if (!Double.isFinite(nozzleOffsetMetres)
                    || nozzleOffsetMetres < ThrusterPlumeStyle.NOZZLE_OFFSET_METRES) {
                throw new IllegalArgumentException(
                        "a plume must start outside its own block, got " + nozzleOffsetMetres);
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
            Vector3d d,
            double alphaA,
            double alphaB,
            double alphaC,
            double alphaD,
            ThrusterPlumeStyle.Palette palette) {

        public Quad(
                Layer layer, ActuatorClass actuatorClass, boolean impaired, double intensity,
                Vector3d a, Vector3d b, Vector3d c, Vector3d d,
                double alphaA, double alphaB, double alphaC, double alphaD) {
            this(layer, actuatorClass, impaired, intensity, a, b, c, d,
                    alphaA, alphaB, alphaC, alphaD,
                    ThrusterPlumeStyle.defaultPalette(actuatorClass));
        }

        public Quad {
            Objects.requireNonNull(layer, "layer");
            Objects.requireNonNull(actuatorClass, "actuatorClass");
            Objects.requireNonNull(a, "a");
            Objects.requireNonNull(b, "b");
            Objects.requireNonNull(c, "c");
            Objects.requireNonNull(d, "d");
            Objects.requireNonNull(palette, "palette");
            if (!Double.isFinite(alphaA) || !Double.isFinite(alphaB)
                    || !Double.isFinite(alphaC) || !Double.isFinite(alphaD)) {
                throw new IllegalArgumentException("vertex alpha must be finite");
            }
        }
    }

    /** One aggregate glow under construction: a seed, a weighted centroid, and a total. */
    private static final class Cluster {

        private final ActuatorPlumeSample seed;
        private final ThrusterPlumeStyle.Palette palette;
        private double weight;
        private double x;
        private double y;
        private double z;
        private boolean impaired;

        private Cluster(Emission emission) {
            this.seed = emission.sample();
            this.palette = emission.palette();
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
            // Preserve the representative nozzle's visible palette across the LOD transition.
            ActuatorClass actuatorClass = seed.actuatorClass();
            return new Emission(
                    new ActuatorPlumeSample(
                            centroid,
                            seed.thrustDirection(),
                            actuatorClass,
                            Math.min(1.0, weight),
                            impaired),
                    Math.min(1.0, weight), palette);
        }
    }
}
