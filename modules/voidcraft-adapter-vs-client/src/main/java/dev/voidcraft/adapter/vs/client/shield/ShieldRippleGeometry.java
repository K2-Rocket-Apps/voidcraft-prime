package dev.voidcraft.adapter.vs.client.shield;

import dev.voidcraft.model.shield.ShieldRippleSpec;
import dev.voidcraft.model.shield.ShieldSurfaceAnchor;
import dev.voidcraft.model.space.ModelVector;
import java.util.Objects;
import org.joml.Matrix4dc;
import org.joml.Vector3d;
import org.joml.Vector3dc;

/**
 * Turns one ship-local {@link ShieldRippleSpec} into the world-space patch a renderer draws, using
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
 *   <li>the patch lies on <i>one region's face</i>, built from that face's own two tangents and
 *       bowed along that face's own normal. There is no code path here that can produce a sphere,
 *       a shell, or anything else centred on the ship — a whole-ship bubble is not a mis-tuned
 *       parameter away, it is unrepresentable.</li>
 * </ul>
 *
 * <p><b>Curvature</b> (Issue #150). The band no longer lies flat: every band point is lifted along
 * the face normal by {@link #lift}, a paraboloid that peaks at the anchor and returns to the face
 * plane at the face's ripple cap, so an expanding band rides over a fixed dome of field and reads
 * as a section of a curved surface rather than a decal. The dome is a property of the face — its
 * height is a fraction of the face's cap, not of the band's current radius — so the band does not
 * swell as it grows, and it is still a per-face patch: at the cap the lift is exactly zero, and
 * the cap is strictly smaller than the face's half-extents. What bounds the patch is its extent
 * <i>from the anchor</i>; the anchor itself is server-committed, but {@code ShieldImpactSurface}
 * clamps it to the half-extent minus the cap on each tangent (Issue #176), not to the edge itself,
 * so a full-cap ripple from any anchor stays on the face it was drawn on rather than reaching past
 * it onto a neighbouring region. To keep the vertex budget a band now has
 * {@link #BAND_RINGS} radial rows so the bow is visible in the geometry, and a renderer pays for
 * those rows out of its segment count, never out of the effect caps.
 *
 * <p><b>Layers.</b> Around the band a patch carries the impact core and the residual glow the spec
 * describes, each as one face-aligned square: the core at the top of the dome, the glow flat on
 * the face. Every vertex, of every layer, also carries a pair of <i>field coordinates</i> in
 * {@code [0, 1]²} — the point's position over the face's cap disc, with the anchor at
 * {@code (0.5, 0.5)} — so a renderer can lay a lattice texture across the patch that stays
 * welded to the hull as the band expands. Field coordinates are ship-local by construction: they
 * depend on the radius and the angle only, never on the transform.
 *
 * <p><b>Shell and trailing ring</b> (the shield presentation upgrade). Two more layers make a hit
 * read as a section of shield lighting up rather than a mark on the plating: the <i>shell</i>, a
 * disc of lattice on the dome from the anchor out to the glow radius, which a renderer fades to
 * nothing at its rim, and a <i>trailing ring</i> at {@link #TRAIL_FRACTION} of the band's radius,
 * so a ripple reads as spreading. Both are built from the same face basis, dome and cap as the band,
 * so neither can leave the face or become a bubble.
 */
public final class ShieldRippleGeometry {

    /** Fewest ring segments a band may be built with. */
    public static final int MIN_SEGMENTS = 8;

    /** Most ring segments a band may be built with, bounding per-effect vertex work. */
    public static final int MAX_SEGMENTS = 48;

    /** Radial quad rows across the band, so the bow shows in the geometry and not only at its edges. */
    public static final int BAND_RINGS = 2;

    /**
     * Radial quad rows across the shell: the lit section of lattice under the band, a disc from the
     * anchor out to the glow radius, bowed on the same dome. Three rows are enough for its radial
     * falloff to read as smooth and for the dome to show in its silhouette.
     */
    public static final int SHELL_RINGS = 3;

    /**
     * Where the trailing ring sits, as a fraction of the leading band's radius. Two rings a
     * fraction apart are what reads as a ripple spreading from a hit — one ring reads as a hoop.
     */
    public static final double TRAIL_FRACTION = 0.55;

    /**
     * The dome's height at the anchor as a fraction of the face's ripple cap. Shallow on purpose:
     * enough to catch light differently from the hull and to read as curvature, not enough to
     * look like the start of a bubble.
     */
    public static final double CURVATURE_FRACTION = 0.12;

    /**
     * How much of the ripple's radius the visible band occupies. The band is the moving wavefront;
     * the disc inside it is deliberately empty so the effect reads as a ripple spreading from the
     * impact rather than as a growing plate.
     */
    private static final double BAND_FRACTION = 0.35;

    /**
     * A layer square's half-size may not exceed this fraction of the face's smaller half-extent,
     * so a square's <i>corner</i> — {@code sqrt(2)} times its half-size out — stays inside the face
     * whatever cap fraction a server tunes. With the shipped tuning the bound never binds.
     */
    private static final double SQUARE_HALF_SIZE_LIMIT = Math.sqrt(0.5) * (1.0 - 1.0e-9);

    /** The world origin: pass this as the viewpoint to get absolute world coordinates. */
    public static final Vector3dc ORIGIN = new Vector3d(0.0, 0.0, 0.0);

    private ShieldRippleGeometry() {
    }

    /**
     * Vertices a renderer emits per patch when it draws every layer as quads: four per quad, for
     * {@link #BAND_RINGS} rows of {@code segments} quads in each of the leading and trailing
     * rings, {@link #SHELL_RINGS} rows in the shell, and one quad each for the core and the glow.
     *
     * @param segments the ring segment count
     * @return the vertex count, a constant of the segment count alone
     */
    public static int verticesPerPatch(int segments) {
        return 4 * (2 * BAND_RINGS * segments + SHELL_RINGS * segments + 2);
    }

    /**
     * The dome's lift above the face plane at a given distance from the anchor.
     *
     * @param radiusMetres distance from the anchor along the face, non-negative
     * @param capMetres the face's ripple cap
     * @return metres along the face normal, zero at and beyond the cap
     */
    public static double lift(double radiusMetres, double capMetres) {
        double normalised = radiusMetres / capMetres;
        if (normalised >= 1.0) {
            return 0.0;
        }
        return CURVATURE_FRACTION * capMetres * (1.0 - normalised * normalised);
    }

    /**
     * Builds the world-space patch for one ripple.
     *
     * @param shipToWorld the ship's model-to-world transform for this frame; for a client this is
     *     the interpolated <i>render</i> transform, not the last tick's simulation transform
     * @param spec the ripple to draw
     * @param surfaceOffsetMetres how far outside the face plane to lift the patch, to avoid
     *     z-fighting with the hull it hugs; non-negative
     * @param segments how many segments to build the rings from,
     *     {@value #MIN_SEGMENTS}..{@value #MAX_SEGMENTS}
     * @return the patch, in absolute world coordinates
     */
    public static Patch build(
            Matrix4dc shipToWorld,
            ShieldRippleSpec spec,
            double surfaceOffsetMetres,
            int segments) {
        return build(shipToWorld, spec, surfaceOffsetMetres, segments, ORIGIN);
    }

    /**
     * Builds the patch relative to a viewpoint, which is how a renderer should call it.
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
     * @param surfaceOffsetMetres how far outside the face plane to lift the patch, non-negative
     * @param segments how many segments to build the rings from
     * @param viewpoint the world point every returned coordinate is measured from; pass
     *     {@link #ORIGIN} for absolute world coordinates
     * @return the patch, relative to {@code viewpoint}
     */
    public static Patch build(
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
        double cap = anchor.rippleRadiusCapMetres();
        Vector3d centre = position(shipToWorld,
                anchor.point().x() + anchor.outward().x() * surfaceOffsetMetres,
                anchor.point().y() + anchor.outward().y() * surfaceOffsetMetres,
                anchor.point().z() + anchor.outward().z() * surfaceOffsetMetres)
                .sub(viewpoint);
        Vector3d outwardScaled = direction(shipToWorld, anchor.outward());
        // A Valkyrien Skies ship may carry a scale. The tangents keep theirs, so ring radii scale
        // with the hull; the lift is applied along the unit normal, so it is scaled here
        // explicitly to keep the dome's proportion to the patch on a scaled ship.
        double scale = outwardScaled.length();
        Vector3d outward = new Vector3d(outwardScaled).normalize();
        Vector3d tangentU = direction(shipToWorld, anchor.tangentU());
        Vector3d tangentV = direction(shipToWorld, anchor.tangentV());
        Frame frame = new Frame(centre, outward, tangentU, tangentV, cap, scale);

        double outer = spec.radiusMetres();
        double inner = outer * (1.0 - BAND_FRACTION);
        double[] ringRadii = new double[BAND_RINGS + 1];
        double[][] ringPositions = new double[BAND_RINGS + 1][(segments + 1) * 3];
        double[][] ringFields = new double[BAND_RINGS + 1][(segments + 1) * 2];
        for (int ring = 0; ring <= BAND_RINGS; ring++) {
            // The last ring is the leading edge exactly, not to within an ulp of it: its field
            // coordinates at the cap must not round past 1.
            double radius = ring == BAND_RINGS ? outer : inner + (outer - inner) * ring / BAND_RINGS;
            ringRadii[ring] = radius;
            double lift = lift(radius, cap) * scale;
            for (int i = 0; i <= segments; i++) {
                double angle = 2.0 * Math.PI * i / segments;
                frame.write(ringPositions[ring], ringFields[ring], i,
                        radius * Math.cos(angle), radius * Math.sin(angle), lift);
            }
        }

        double squareLimit = Math.min(anchor.halfExtentU(), anchor.halfExtentV())
                * SQUARE_HALF_SIZE_LIMIT;
        double coreHalf = Math.min(spec.layers().coreRadiusMetres(), squareLimit);
        double glowHalf = Math.min(spec.layers().glowRadiusMetres(), squareLimit);
        Square core = frame.square(coreHalf, lift(0.0, cap) * scale);
        Square glow = frame.square(glowHalf, 0.0);

        double trailOuter = outer * TRAIL_FRACTION;
        double trailInner = trailOuter * (1.0 - BAND_FRACTION);
        double[] trailRadii = new double[BAND_RINGS + 1];
        for (int ring = 0; ring <= BAND_RINGS; ring++) {
            trailRadii[ring] = trailInner + (trailOuter - trailInner) * ring / BAND_RINGS;
        }
        // The shell is the glow's disc, which the spec already holds to the cap; the disc stays on
        // the face for the same reason the band does.
        double shellRadius = Math.min(spec.layers().glowRadiusMetres(), cap);
        double[] shellRadii = new double[SHELL_RINGS + 1];
        for (int ring = 0; ring <= SHELL_RINGS; ring++) {
            shellRadii[ring] = ring == SHELL_RINGS ? shellRadius : shellRadius * ring / SHELL_RINGS;
        }
        return new Patch(centre, outward, segments, ringRadii, ringPositions, ringFields, core,
                glow, frame.rings(trailRadii, segments), frame.rings(shellRadii, segments));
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

    private static Vector3d position(Matrix4dc shipToWorld, double x, double y, double z) {
        return shipToWorld.transformPosition(new Vector3d(x, y, z));
    }

    private static Vector3d direction(Matrix4dc shipToWorld, ModelVector axis) {
        return shipToWorld.transformDirection(new Vector3d(axis.x(), axis.y(), axis.z()));
    }

    /**
     * The world-space face basis at the patch centre, the cap the field coordinates use, and the
     * ship's scale.
     */
    private record Frame(
            Vector3d centre, Vector3d outward, Vector3d tangentU, Vector3d tangentV, double cap,
            double scale) {

        private void write(
                double[] positions, double[] fields, int index, double alongU, double alongV,
                double alongN) {
            int base = index * 3;
            positions[base] = centre.x + tangentU.x * alongU + tangentV.x * alongV
                    + outward.x * alongN;
            positions[base + 1] = centre.y + tangentU.y * alongU + tangentV.y * alongV
                    + outward.y * alongN;
            positions[base + 2] = centre.z + tangentU.z * alongU + tangentV.z * alongV
                    + outward.z * alongN;
            fields[index * 2] = 0.5 + 0.5 * alongU / cap;
            fields[index * 2 + 1] = 0.5 + 0.5 * alongV / cap;
        }

        private Rings rings(double[] radii, int segments) {
            double[][] positions = new double[radii.length][(segments + 1) * 3];
            double[][] fields = new double[radii.length][(segments + 1) * 2];
            for (int ring = 0; ring < radii.length; ring++) {
                double alongN = lift(radii[ring], cap) * scale;
                for (int i = 0; i <= segments; i++) {
                    double angle = 2.0 * Math.PI * i / segments;
                    write(positions[ring], fields[ring], i,
                            radii[ring] * Math.cos(angle), radii[ring] * Math.sin(angle), alongN);
                }
            }
            return new Rings(radii.clone(), positions, fields);
        }

        private Square square(double half, double alongN) {
            double[] positions = new double[12];
            double[] fields = new double[8];
            write(positions, fields, 0, -half, -half, alongN);
            write(positions, fields, 1, half, -half, alongN);
            write(positions, fields, 2, half, half, alongN);
            write(positions, fields, 3, -half, half, alongN);
            return new Square(half, positions, fields);
        }
    }

    /**
     * One face-aligned square layer: four corners wound {@code u} then {@code v}, so it faces
     * outward like the band.
     *
     * @param halfSizeMetres the square's half-size along each tangent
     * @param positions the corners' coordinates, twelve doubles
     * @param fields the corners' field coordinates, eight doubles
     */
    public record Square(double halfSizeMetres, double[] positions, double[] fields) {

        public Square {
            Objects.requireNonNull(positions, "positions");
            Objects.requireNonNull(fields, "fields");
            if (positions.length != 12 || fields.length != 8) {
                throw new IllegalArgumentException("a square has four corners");
            }
        }

        /**
         * The {@code x} of one corner.
         *
         * @param corner {@code 0..3}
         * @return the coordinate
         */
        public double x(int corner) {
            return positions[corner * 3];
        }

        /**
         * The {@code y} of one corner.
         *
         * @param corner {@code 0..3}
         * @return the coordinate
         */
        public double y(int corner) {
            return positions[corner * 3 + 1];
        }

        /**
         * The {@code z} of one corner.
         *
         * @param corner {@code 0..3}
         * @return the coordinate
         */
        public double z(int corner) {
            return positions[corner * 3 + 2];
        }

        /**
         * The first field coordinate of one corner.
         *
         * @param corner {@code 0..3}
         * @return a value in {@code [0, 1]}
         */
        public double fieldS(int corner) {
            return fields[corner * 2];
        }

        /**
         * The second field coordinate of one corner.
         *
         * @param corner {@code 0..3}
         * @return a value in {@code [0, 1]}
         */
        public double fieldT(int corner) {
            return fields[corner * 2 + 1];
        }
    }

    /**
     * One ripple's world-space geometry: the bowed band as {@link #BAND_RINGS} {@code + 1} rings
     * from the inner edge outward, plus the core and glow squares.
     *
     * <p>Each ring is flat {@code xyz} triples, {@code segments + 1} points with the last repeating
     * the first, so a caller can emit closed quad rows without wrapping logic; ring {@code 0} is
     * the inner edge and ring {@code BAND_RINGS} the outer, leading edge.
     *
     * @param centre the world-space centre of the ripple, lifted by the surface offset only
     * @param outward the unit world-space outward normal of the struck face
     * @param segments how many segments the rings were built with
     * @param ringRadii each ring's distance from the anchor along the face, metres
     * @param ringPositions each ring's points, {@code (segments + 1) * 3} doubles
     * @param ringFields each ring's field coordinates, {@code (segments + 1) * 2} doubles
     * @param core the impact core square, at the top of the dome
     * @param glow the residual glow square, flat on the face
     * @param trail the trailing ring, {@link #BAND_RINGS} {@code + 1} rings at
     *     {@link #TRAIL_FRACTION} of the band's radius, inner edge first
     * @param shell the lit section of lattice, {@link #SHELL_RINGS} {@code + 1} rings from the
     *     anchor (a degenerate ring of radius zero) out to the glow radius, on the dome
     */
    public record Patch(
            Vector3d centre,
            Vector3d outward,
            int segments,
            double[] ringRadii,
            double[][] ringPositions,
            double[][] ringFields,
            Square core,
            Square glow,
            Rings trail,
            Rings shell) {

        public Patch {
            Objects.requireNonNull(centre, "centre");
            Objects.requireNonNull(outward, "outward");
            Objects.requireNonNull(ringRadii, "ringRadii");
            Objects.requireNonNull(ringPositions, "ringPositions");
            Objects.requireNonNull(ringFields, "ringFields");
            Objects.requireNonNull(core, "core");
            Objects.requireNonNull(glow, "glow");
            Objects.requireNonNull(trail, "trail");
            Objects.requireNonNull(shell, "shell");
            if (trail.count() != BAND_RINGS + 1 || shell.count() != SHELL_RINGS + 1) {
                throw new IllegalArgumentException("the trail and the shell have the documented rows");
            }
            if (ringRadii.length != BAND_RINGS + 1 || ringPositions.length != BAND_RINGS + 1
                    || ringFields.length != BAND_RINGS + 1) {
                throw new IllegalArgumentException("a patch has " + (BAND_RINGS + 1) + " rings");
            }
            for (int ring = 0; ring <= BAND_RINGS; ring++) {
                if (ringPositions[ring].length != (segments + 1) * 3
                        || ringFields[ring].length != (segments + 1) * 2) {
                    throw new IllegalArgumentException(
                            "ring " + ring + " must hold " + (segments + 1) + " points");
                }
            }
        }

        /** How many rings the band has, from the inner edge to the outer. */
        public int rings() {
            return BAND_RINGS + 1;
        }

        /**
         * The world {@code x} of one ring point.
         *
         * @param ring {@code 0..BAND_RINGS}, inner edge first
         * @param index the point index, {@code 0..segments}
         * @return the coordinate
         */
        public double x(int ring, int index) {
            return ringPositions[ring][index * 3];
        }

        /**
         * The world {@code y} of one ring point.
         *
         * @param ring {@code 0..BAND_RINGS}, inner edge first
         * @param index the point index, {@code 0..segments}
         * @return the coordinate
         */
        public double y(int ring, int index) {
            return ringPositions[ring][index * 3 + 1];
        }

        /**
         * The world {@code z} of one ring point.
         *
         * @param ring {@code 0..BAND_RINGS}, inner edge first
         * @param index the point index, {@code 0..segments}
         * @return the coordinate
         */
        public double z(int ring, int index) {
            return ringPositions[ring][index * 3 + 2];
        }

        /**
         * The first field coordinate of one ring point.
         *
         * @param ring {@code 0..BAND_RINGS}
         * @param index the point index, {@code 0..segments}
         * @return a value in {@code [0, 1]}
         */
        public double fieldS(int ring, int index) {
            return ringFields[ring][index * 2];
        }

        /**
         * The second field coordinate of one ring point.
         *
         * @param ring {@code 0..BAND_RINGS}
         * @param index the point index, {@code 0..segments}
         * @return a value in {@code [0, 1]}
         */
        public double fieldT(int ring, int index) {
            return ringFields[ring][index * 2 + 1];
        }
    }

    /**
     * A set of concentric rings on the dome, each {@code segments + 1} points with the last
     * repeating the first, so a caller emits closed quad rows between consecutive rings.
     *
     * @param radii each ring's distance from the anchor along the face, metres, innermost first
     * @param positions each ring's points, {@code (segments + 1) * 3} doubles
     * @param fields each ring's field coordinates, {@code (segments + 1) * 2} doubles
     */
    public record Rings(double[] radii, double[][] positions, double[][] fields) {

        public Rings {
            Objects.requireNonNull(radii, "radii");
            Objects.requireNonNull(positions, "positions");
            Objects.requireNonNull(fields, "fields");
            if (positions.length != radii.length || fields.length != radii.length) {
                throw new IllegalArgumentException("one point list per radius");
            }
        }

        /** @return how many rings */
        public int count() {
            return radii.length;
        }

        /**
         * @param ring the ring, innermost first
         * @param index the point index, {@code 0..segments}
         * @return the world {@code x}
         */
        public double x(int ring, int index) {
            return positions[ring][index * 3];
        }

        /**
         * @param ring the ring, innermost first
         * @param index the point index
         * @return the world {@code y}
         */
        public double y(int ring, int index) {
            return positions[ring][index * 3 + 1];
        }

        /**
         * @param ring the ring, innermost first
         * @param index the point index
         * @return the world {@code z}
         */
        public double z(int ring, int index) {
            return positions[ring][index * 3 + 2];
        }

        /**
         * @param ring the ring, innermost first
         * @param index the point index
         * @return the first field coordinate, {@code [0, 1]}
         */
        public double fieldS(int ring, int index) {
            return fields[ring][index * 2];
        }

        /**
         * @param ring the ring, innermost first
         * @param index the point index
         * @return the second field coordinate, {@code [0, 1]}
         */
        public double fieldT(int ring, int index) {
            return fields[ring][index * 2 + 1];
        }
    }
}
