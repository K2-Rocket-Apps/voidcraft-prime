package dev.voidcraft.adapter.vs.client.shield;

import dev.voidcraft.model.shield.ShieldBubbleShape;
import dev.voidcraft.model.shield.ShieldBubbleSpec;
import dev.voidcraft.model.shield.ShieldRegion;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.ModelVector;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import org.joml.Matrix4dc;
import org.joml.Vector3d;
import org.joml.Vector3dc;

/**
 * The camera-relative mesh of one ship's shield bubble for one frame (ADR-0063 D10).
 *
 * <p>The bubble is the {@link ShieldBubbleShape} ellipsoid — the same one the server meets shots
 * at — laid out as the six faces of a cube, each a {@link #GRID} by {@link #GRID} grid, pushed out
 * onto it. Every vertex sums what each live event contributes there: an impact's soft glow, brightest
 * where the shot met the bubble and spreading part of the way round behind a travelling front; a
 * collapse's whole-bubble flicker, burning brightest over the face that fell; a recovery's
 * re-forming front; a strained face's dim glow. The glow is stronger where the bubble is seen edge
 * on, as a lit shell of gas is, and the surface swells and sinks as a front passes over it, so the
 * field ripples rather than just changing colour. A quad every one of whose corners is dark is left
 * out, so an impact that lights a quarter of the bubble costs about a quarter of it.
 *
 * <p>{@link #flares} adds the flash at the point each shot met the bubble: a soft halo and a hot
 * core, both facing the camera.
 *
 * <p>Nothing here decides an outcome. Every spec is one committed event; this class only turns them
 * into light, in the bubble's own model space carried through the ship's render transform.
 */
public final class ShieldBubbleGeometry {

    /** Grid cells along each cube face's edge: forty around the bubble's waist. */
    public static final int GRID = 10;

    /** Finer curvature and soft patch edges for close-up Plasma impacts only. */
    public static final int PLASMA_GRID = 18;

    public static final int MAX_PLASMA_QUADS = 6 * PLASMA_GRID * PLASMA_GRID;

    /** The most quads one bubble can emit: six faces of the grid. */
    public static final int MAX_QUADS = 6 * GRID * GRID;

    /** Quads one flare costs: a halo and a core. */
    public static final int FLARE_QUADS = 2;

    /** A travelling front's half-width, as a fraction of the way round the bubble. */
    static final double FRONT_WIDTH = 0.06;

    /** How far the surface moves in and out as a front passes, as a share of the bubble's smallest radius. */
    static final double UNDULATION = 0.03;

    /** The ripple's wavelength across the bubble, as a fraction of the way round. */
    static final double WAVELENGTH = 0.08;

    /**
     * Texture tiles per grid cell. The tile is periodic, and three whole tiles a face keeps the
     * cloud pattern at a scale of a few metres on a warship's bubble.
     */
    static final float TILES_PER_CELL = 0.3f;

    /** How much brighter the bubble is seen edge on than face on. */
    static final double RIM_GAIN = 1.6;

    /** A flare's core half-width at full brightness, metres; its halo is {@link #HALO_SCALE} times that. */
    static final double FLARE_METRES = 1.4;

    /** The halo's size relative to the core. */
    static final double HALO_SCALE = 3.2;

    /** Below this a vertex is dark. */
    static final float DARK = 0.01f;

    /** The brightest the bubble itself gets, before its texture thins it. */
    static final float MAX_ALPHA = 0.85f;

    /** No ground under the ship: the whole bubble is drawn. */
    public static final double NO_GROUND = Double.NEGATIVE_INFINITY;

    /**
     * How far above the ground under a resting ship the bubble has faded out entirely, and how far
     * above that it is at full strength, metres.
     */
    static final double GROUND_FADE_FLOOR = 0.2;
    static final double GROUND_FADE_HEIGHT = 1.4;

    /** How far round from the hit the hot spot reaches, as a share of the impact's reach. */
    static final double HOT_SPOT_SHARE = 0.45;

    /** How much brighter the hot spot burns than its spec's brightness alone, before the cap. */
    static final double HOT_SPOT_GAIN = 1.4;

    private ShieldBubbleGeometry() {
    }

    /**
     * One vertex: camera-relative position, texture coordinate, and colour.
     *
     * @param x metres east of the camera
     * @param y metres above it
     * @param z metres south of it
     * @param s the texture's first coordinate, in tiles; the bubble's tile repeats, a flare's runs
     *     {@code [0, 1]} across its disc
     * @param t its second
     * @param argb colour and alpha
     */
    public record Vertex(float x, float y, float z, float s, float t, int argb) {
    }

    /**
     * Builds one ship's bubble.
     *
     * @param shipToWorld the ship's render transform
     * @param shape the bubble
     * @param specs every live event on this ship
     * @param viewpoint the camera, world space
     * @return the lit quads' vertices, four per quad, wound in grid order; empty when nothing is lit
     */
    public static List<Vertex> build(
            Matrix4dc shipToWorld, ShieldBubbleShape shape, List<ShieldBubbleSpec> specs, Vector3d viewpoint) {
        return build(shipToWorld, shape, specs, viewpoint, NO_GROUND, false);
    }

    /**
     * Builds one ship's bubble for a ship that may be resting on the ground.
     *
     * <p>A ship at rest on solid ground — a scenario's ice pad, a landing site — has part of her
     * bubble below the surface. Drawn as it is, the ground slices it flat and what is left above the
     * surface reads as a glowing puddle round her keel. So below {@code groundWorldY} plus
     * {@link #GROUND_FADE_FLOOR} the bubble is dark, and it rises to full strength over
     * {@link #GROUND_FADE_HEIGHT}: it meets the ground rather than being cut by it. A ship with
     * nothing under her passes {@link #NO_GROUND} and keeps her whole bubble.
     *
     * @param shipToWorld the ship's render transform
     * @param shape the bubble
     * @param specs every live event on this ship
     * @param viewpoint the camera, world space
     * @param groundWorldY the top of the ground under her, world y, or {@link #NO_GROUND}
     * @return the lit quads' vertices, four per quad, wound in grid order; empty when nothing is lit
     */
    public static List<Vertex> build(Matrix4dc shipToWorld, ShieldBubbleShape shape, List<ShieldBubbleSpec> specs,
            Vector3d viewpoint, double groundWorldY) {
        return build(shipToWorld, shape, specs, viewpoint, groundWorldY, false);
    }

    /** Alternative plasma presentation with the same authoritative hits and Legacy fallback. */
    public static List<Vertex> build(Matrix4dc shipToWorld, ShieldBubbleShape shape, List<ShieldBubbleSpec> specs,
            Vector3d viewpoint, double groundWorldY, boolean plasma) {
        Objects.requireNonNull(shipToWorld, "shipToWorld");
        Objects.requireNonNull(shape, "shape");
        Objects.requireNonNull(specs, "specs");
        Objects.requireNonNull(viewpoint, "viewpoint");
        if (specs.isEmpty()) {
            return List.of();
        }
        Prepared[] prepared = new Prepared[specs.size()];
        for (int i = 0; i < prepared.length; i++) {
            ShieldBubbleSpec spec = specs.get(i);
            double extent = switch (spec.kind()) {
                case IMPACT, STRAIN -> spec.reachFraction();
                case COLLAPSE -> 1.0;
                case RECOVERY -> Math.min(1.0, spec.frontFraction() + 2.0 * FRONT_WIDTH);
            };
            prepared[i] = new Prepared(spec, shape.direction(shape.impactPoint(spec.origin(), spec.region())),
                    spec.region().outwardAxis(), Math.cos(Math.PI * extent));
        }
        double amplitude = UNDULATION * Math.min(shape.radii().x(), Math.min(shape.radii().y(), shape.radii().z()));
        int cells = plasma ? PLASMA_GRID : GRID;
        float tilesPerCell = plasma ? 3.0f / PLASMA_GRID : TILES_PER_CELL;
        double[] directions = plasma ? PLASMA_DIRECTIONS : UNIT_DIRECTIONS;
        int side = cells + 1;
        List<Vertex> out = new ArrayList<>();
        Sample[] grid = new Sample[side * side];
        Scratch scratch = new Scratch();
        for (int face = 0; face < 6; face++) {
            for (int j = 0; j < side; j++) {
                for (int i = 0; i < side; i++) {
                    grid[j * side + i] = sample(shipToWorld, shape, (face * side + j) * side + i, prepared,
                            amplitude, viewpoint, groundWorldY, scratch, plasma, directions);
                }
            }
            for (int j = 0; j < cells; j++) {
                for (int i = 0; i < cells; i++) {
                    Sample a = grid[j * side + i];
                    Sample b = grid[j * side + i + 1];
                    Sample c = grid[(j + 1) * side + i + 1];
                    Sample d = grid[(j + 1) * side + i];
                    if (a.alpha < DARK && b.alpha < DARK && c.alpha < DARK && d.alpha < DARK) {
                        continue;
                    }
                    // Coordinates run on across the face, so the repeating tile is unbroken from one
                    // cell to the next.
                    float s0 = i * tilesPerCell;
                    float s1 = (i + 1) * tilesPerCell;
                    float t0 = j * tilesPerCell;
                    float t1 = (j + 1) * tilesPerCell;
                    out.add(a.vertex(s0, t0));
                    out.add(b.vertex(s1, t0));
                    out.add(c.vertex(s1, t1));
                    out.add(d.vertex(s0, t1));
                }
            }
        }
        return out;
    }

    /**
     * The flash at the point each shot met the bubble: a soft halo in the field's colour and a hot
     * core in the hit's, both square to the camera.
     *
     * @param shipToWorld the ship's render transform
     * @param shape the bubble
     * @param specs every live event on this ship; only those with a flare draw one
     * @param viewpoint the camera, world space
     * @param right the camera's right axis, world space, unit length
     * @param up the camera's up axis, world space, unit length
     * @return four vertices a quad, halo then core for each flare, with {@code s} and {@code t}
     *     spanning a disc texture's {@code [0, 1]}
     */
    public static List<Vertex> flares(Matrix4dc shipToWorld, ShieldBubbleShape shape, List<ShieldBubbleSpec> specs,
            Vector3d viewpoint, Vector3dc right, Vector3dc up) {
        return flares(shipToWorld, shape, specs, viewpoint, right, up, NO_GROUND);
    }

    /**
     * The flashes, for a ship that may be resting on the ground: a flash below the ground's fade is
     * dimmed with the bubble it sits on. See {@link #build(Matrix4dc, ShieldBubbleShape, List, Vector3d, double)}.
     *
     * @param shipToWorld the ship's render transform
     * @param shape the bubble
     * @param specs every live event on this ship; only those with a flare draw one
     * @param viewpoint the camera, world space
     * @param right the camera's right axis, world space, unit length
     * @param up the camera's up axis, world space, unit length
     * @param groundWorldY the top of the ground under her, world y, or {@link #NO_GROUND}
     * @return four vertices a quad, halo then core for each flare
     */
    public static List<Vertex> flares(Matrix4dc shipToWorld, ShieldBubbleShape shape, List<ShieldBubbleSpec> specs,
            Vector3d viewpoint, Vector3dc right, Vector3dc up, double groundWorldY) {
        return flares(shipToWorld, shape, specs, viewpoint, right, up, groundWorldY, Integer.MAX_VALUE).vertices();
    }

    /** Flare vertices and the number of visible sources which consumed the requested budget. */
    public record FlareBatch(List<Vertex> vertices, int sources) { }

    /** Builds at most {@code limit} visible flares, skipping dark and fully ground-faded sources. */
    public static FlareBatch flares(Matrix4dc shipToWorld, ShieldBubbleShape shape, List<ShieldBubbleSpec> specs,
            Vector3d viewpoint, Vector3dc right, Vector3dc up, double groundWorldY, int limit) {
        Objects.requireNonNull(shipToWorld, "shipToWorld");
        Objects.requireNonNull(shape, "shape");
        Objects.requireNonNull(specs, "specs");
        Objects.requireNonNull(viewpoint, "viewpoint");
        Objects.requireNonNull(right, "right");
        Objects.requireNonNull(up, "up");
        List<Vertex> out = new ArrayList<>();
        int sources = 0;
        for (ShieldBubbleSpec spec : specs) {
            if (sources >= limit) {
                break;
            }
            if (spec.flare() <= 0.0) {
                continue;
            }
            ModelPoint at = shape.impactPoint(spec.origin(), spec.region());
            Vector3d world = shipToWorld.transformPosition(new Vector3d(at.x(), at.y(), at.z()));
            double fade = groundFade(world.y, groundWorldY);
            if (fade <= 0.0) {
                continue;
            }
            sources++;
            Vector3d centre = world.sub(viewpoint);
            double core = FLARE_METRES * (0.5 + 0.5 * spec.flare());
            quad(out, centre, right, up, core * HALO_SCALE, withAlpha(spec.fieldArgb(), 0.55 * spec.flare() * fade));
            quad(out, centre, right, up, core, withAlpha(whiten(spec.originArgb()), spec.flare() * fade));
        }
        return new FlareBatch(out, sources);
    }

    private static void quad(List<Vertex> out, Vector3d centre, Vector3dc right, Vector3dc up, double half, int argb) {
        double[][] corners = {{-1, -1, 0, 0}, {1, -1, 1, 0}, {1, 1, 1, 1}, {-1, 1, 0, 1}};
        for (double[] corner : corners) {
            out.add(new Vertex(
                    (float) (centre.x + (right.x() * corner[0] + up.x() * corner[1]) * half),
                    (float) (centre.y + (right.y() * corner[0] + up.y() * corner[1]) * half),
                    (float) (centre.z + (right.z() * corner[0] + up.z() * corner[1]) * half),
                    (float) corner[2], (float) corner[3], argb));
        }
    }

    /**
     * @param cosExtent the cosine of the furthest round the bubble this event lights: a vertex whose
     *     direction is further than that from the origin is skipped before any trigonometry
     */
    private record Prepared(ShieldBubbleSpec spec, ModelVector direction, ModelVector faceAxis, double cosExtent) {
    }

    private record Sample(float x, float y, float z, float alpha, int rgb) {
        Vertex vertex(float s, float t) {
            int a = Math.round(Math.max(0f, Math.min(1f, alpha)) * 255f);
            return new Vertex(x, y, z, s, t, (a << 24) | (rgb & 0xFFFFFF));
        }
    }

    /** Reused vectors, so a frame's thousand-odd samples allocate nothing but their results. */
    private static final class Scratch {
        final Vector3d world = new Vector3d();
        final Vector3d normal = new Vector3d();
        final Vector3d worldNormal = new Vector3d();
    }

    /**
     * The grid's directions on the unit sphere, laid out once. An ellipsoid is the unit sphere
     * scaled by its radii, so a point is {@code centre + radii * direction} and "the way round" is
     * measured on the sphere itself: a frame spends no work on the grid's own shape.
     */
    private static final double[] UNIT_DIRECTIONS = unitDirections(GRID);
    private static final double[] PLASMA_DIRECTIONS = unitDirections(PLASMA_GRID);

    private static double[] unitDirections(int cells) {
        int side = cells + 1;
        double[] direction = new double[3 * 6 * side * side];
        for (int face = 0; face < 6; face++) {
            for (int j = 0; j < side; j++) {
                for (int i = 0; i < side; i++) {
                    int index = 3 * ((face * side + j) * side + i);
                    double[] cube = cubePoint(face, -1.0 + 2.0 * i / cells, -1.0 + 2.0 * j / cells);
                    double length = Math.sqrt(cube[0] * cube[0] + cube[1] * cube[1] + cube[2] * cube[2]);
                    direction[index] = cube[0] / length;
                    direction[index + 1] = cube[1] / length;
                    direction[index + 2] = cube[2] / length;
                }
            }
        }
        return direction;
    }

    private static Sample sample(Matrix4dc shipToWorld, ShieldBubbleShape shape, int vertex, Prepared[] prepared,
            double amplitude, Vector3d viewpoint, double groundWorldY, Scratch scratch, boolean plasma,
            double[] directions) {
        int index = 3 * vertex;
        double dx = directions[index];
        double dy = directions[index + 1];
        double dz = directions[index + 2];
        double rx = shape.radii().x();
        double ry = shape.radii().y();
        double rz = shape.radii().z();
        // The ellipsoid's normal: the sphere's direction divided through by the radii.
        Vector3d normal = scratch.normal.set(dx / rx, dy / ry, dz / rz).normalize();
        double x = shape.centre().x() + rx * dx;
        double y = shape.centre().y() + ry * dy;
        double z = shape.centre().z() + rz * dz;
        Vector3d world = shipToWorld.transformPosition(scratch.world.set(x, y, z));
        double eyeX = world.x - viewpoint.x;
        double eyeY = world.y - viewpoint.y;
        double eyeZ = world.z - viewpoint.z;
        double eyeLength = Math.sqrt(eyeX * eyeX + eyeY * eyeY + eyeZ * eyeZ);
        double facing = 0.0;
        if (eyeLength > 0.0) {
            Vector3d worldNormal = shipToWorld.transformDirection(scratch.worldNormal.set(normal)).normalize();
            facing = Math.abs((worldNormal.x * eyeX + worldNormal.y * eyeY + worldNormal.z * eyeZ) / eyeLength);
        }
        double rim = 1.0 - facing;
        double alpha = 0.0;
        double red = 0.0;
        double green = 0.0;
        double blue = 0.0;
        double push = 0.0;
        for (Prepared each : prepared) {
            ShieldBubbleSpec spec = each.spec();
            double dot = each.direction().x() * dx + each.direction().y() * dy + each.direction().z() * dz;
            if (dot < each.cosExtent()) {
                continue;
            }
            double f = Math.acos(Math.max(-1.0, Math.min(1.0, dot))) / Math.PI;
            double fromFront = f - spec.frontFraction();
            double front = Math.exp(-(fromFront * fromFront) / (FRONT_WIDTH * FRONT_WIDTH));
            double light;
            double originShare;
            double rimShare;
            switch (spec.kind()) {
                case IMPACT -> {
                    double reach = Math.max(1e-6, spec.reachFraction());
                    if (plasma) {
                        // Grow only the local impact area. Smooth deterministic harmonics deform its
                        // boundary so the hit reads as moving plasma, not a target-like round band.
                        // All directions are ship-local: a rotating VS ship cannot slide the effect.
                        double grown = Math.min(reach, Math.max(0.035, spec.frontFraction() + 0.065));
                        double organic = 1.0 + 0.13 * Math.sin(13.0 * dx + 7.0 * dy + 11.0 * dz)
                                + 0.07 * Math.sin(27.0 * dy - 16.0 * dx + 9.0 * dz);
                        double edge = Math.max(1e-6, Math.min(reach, grown * organic));
                        double surface = Math.max(0.0, 1.0 - f / edge);
                        double falloff = 1.0 - smoothstep(0.65 * edge, edge, f);
                        double spot = Math.max(0.0, 1.0 - f / (HOT_SPOT_SHARE * edge));
                        light = spec.intensity() * falloff * (0.18 + 0.82 * surface * surface)
                                + spec.hotSpot() * HOT_SPOT_GAIN * spot * spot;
                        originShare = surface * surface;
                        rimShare = 0.08;
                    } else {
                        // Exact legacy travelling front, with its annulus and displaced surface.
                        double taper = 1.0 - smoothstep(0.6 * reach, reach, f);
                        double near = Math.pow(Math.max(0.0, 1.0 - f / reach), 1.5);
                        double behind = f < spec.frontFraction() ? 0.45 : 0.15;
                        double spot = Math.max(0.0, 1.0 - f / (HOT_SPOT_SHARE * reach));
                        light = spec.intensity() * taper * (0.7 * front + behind * near + 0.5 * near * near)
                                + spec.hotSpot() * HOT_SPOT_GAIN * spot * spot;
                        originShare = near * near;
                        rimShare = 0.4;
                    }
                }
                case COLLAPSE -> {
                    // The whole bubble, brightest over the face that fell.
                    double toward = Math.max(0.0, dx * each.faceAxis().x() + dy * each.faceAxis().y()
                            + dz * each.faceAxis().z());
                    double weight = toward * toward;
                    light = spec.intensity() * (0.35 + 0.5 * weight + 0.5 * front);
                    originShare = 0.6 * weight;
                    rimShare = 1.0;
                }
                case RECOVERY -> {
                    light = spec.intensity() * (0.3 + 0.8 * front);
                    originShare = Math.max(0.0, 1.0 - 2.0 * f);
                    rimShare = 1.0;
                }
                case STRAIN -> {
                    double reach = Math.max(1e-6, spec.reachFraction());
                    light = spec.intensity() * (1.0 - smoothstep(0.3 * reach, reach, f));
                    originShare = 0.5;
                    rimShare = 0.6;
                }
                default -> throw new IllegalStateException("unknown bubble kind " + spec.kind());
            }
            light *= (1.0 - rimShare) + rimShare * (0.35 + RIM_GAIN * rim * rim);
            if (light <= 0.0) {
                continue;
            }
            int colour = mix(spec.fieldArgb(), spec.originArgb(), originShare);
            alpha += light;
            red += light * ((colour >> 16) & 0xFF);
            green += light * ((colour >> 8) & 0xFF);
            blue += light * (colour & 0xFF);
            if (spec.kind() != ShieldBubbleSpec.Kind.STRAIN
                    && !(plasma && spec.kind() == ShieldBubbleSpec.Kind.IMPACT)) {
                // The surface swells and sinks as the front goes over it.
                push += spec.intensity() * front * Math.cos(2.0 * Math.PI * fromFront / WAVELENGTH);
            }
        }
        if (push != 0.0) {
            double lift = amplitude * Math.max(-1.0, Math.min(1.0, push));
            world = shipToWorld.transformPosition(
                    scratch.world.set(x + normal.x * lift, y + normal.y * lift, z + normal.z * lift));
        }
        int rgb = 0;
        if (alpha > 0.0) {
            rgb = ((int) Math.round(red / alpha) << 16) | ((int) Math.round(green / alpha) << 8)
                    | (int) Math.round(blue / alpha);
        }
        alpha *= groundFade(world.y, groundWorldY);
        return new Sample((float) (world.x - viewpoint.x), (float) (world.y - viewpoint.y),
                (float) (world.z - viewpoint.z), (float) Math.min(MAX_ALPHA, alpha), rgb);
    }

    /** A point on one face of the unit cube: faces in {@link ShieldRegion} order, {@code u} and {@code v} across it. */
    static double[] cubePoint(int face, double u, double v) {
        ShieldRegion region = ShieldRegion.values()[face];
        return switch (region) {
            case FORWARD -> new double[] {u, v, 1.0};
            case AFT -> new double[] {-u, v, -1.0};
            case PORT -> new double[] {1.0, v, -u};
            case STARBOARD -> new double[] {-1.0, v, u};
            case DORSAL -> new double[] {u, 1.0, -v};
            case VENTRAL -> new double[] {u, -1.0, v};
        };
    }

    /** How much of the bubble shows at a world height, over the ground under a resting ship. */
    static double groundFade(double worldY, double groundWorldY) {
        if (groundWorldY == NO_GROUND) {
            return 1.0;
        }
        return smoothstep(groundWorldY + GROUND_FADE_FLOOR, groundWorldY + GROUND_FADE_FLOOR + GROUND_FADE_HEIGHT,
                worldY);
    }

    private static double smoothstep(double from, double to, double x) {
        if (to <= from) {
            return x >= to ? 1.0 : 0.0;
        }
        double t = Math.max(0.0, Math.min(1.0, (x - from) / (to - from)));
        return t * t * (3.0 - 2.0 * t);
    }

    private static int mix(int from, int to, double share) {
        double w = Math.max(0.0, Math.min(1.0, share));
        int r = (int) Math.round(((from >> 16) & 0xFF) * (1 - w) + ((to >> 16) & 0xFF) * w);
        int g = (int) Math.round(((from >> 8) & 0xFF) * (1 - w) + ((to >> 8) & 0xFF) * w);
        int b = (int) Math.round((from & 0xFF) * (1 - w) + (to & 0xFF) * w);
        return (r << 16) | (g << 8) | b;
    }

    private static int whiten(int argb) {
        int r = (argb >> 16) & 0xFF;
        int g = (argb >> 8) & 0xFF;
        int b = argb & 0xFF;
        return ((r + (255 - r) * 2 / 3) << 16) | ((g + (255 - g) * 2 / 3) << 8) | (b + (255 - b) * 2 / 3);
    }

    private static int withAlpha(int argb, double alpha) {
        int a = (int) Math.round(Math.max(0.0, Math.min(1.0, alpha)) * 255.0);
        return (a << 24) | (argb & 0xFFFFFF);
    }
}
