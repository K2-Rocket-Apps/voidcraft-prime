package dev.voidcraft.client.schematic.hologram;

import dev.voidcraft.client.schematic.SystemsDisplayLayout.Rect;
import dev.voidcraft.model.space.ModelPoint;
import java.util.Objects;

/**
 * The hologram's camera: one slight perspective view of the ship, the same for the hull the GPU draws
 * and for every overlay the CPU places over it (ADR-0084).
 *
 * <p>The view turns about the ship's vertical ({@code yaw}; zero looks at her from dead astern) and
 * tips down over her ({@code pitch}), and stands a fixed number of scene radii back, so the perspective
 * is always the same gentle one — the bow a little larger than the stern when she comes toward you —
 * and zooming narrows the lens rather than walking the camera into the hull. The scale at the ship's
 * centre is the one the orthographic display used to fit her to the stage, so each mode's framing is
 * unchanged.
 *
 * <p>It is a rotation of the hull, never its mirror image. Ship-local space is right-handed with
 * {@code +Y} up (ADR-0006), so a viewer looking along {@code +Z} has {@code +X} on their left, and that
 * is where it is drawn: a console on a hull's {@code -X} side stands on the right seen from astern, as
 * it does aboard.
 *
 * <p><b>One matrix, two users.</b> {@link #modelView} and {@link #projection} are what the hull's
 * vertex buffers are drawn with; {@link #project} is the same arithmetic on the CPU, returning the
 * GUI pixel and the normalised depth, so a mark placed with it lands exactly on the hull the GPU drew
 * and is depth-tested against it. The projection is off-centre: it covers the whole viewport the
 * hologram may draw in, with the ship's centre at the middle of the stage.
 */
public final class HoloCamera {

    /** How much of the stage the fitted box may use. */
    public static final double FILL = 0.94;

    /** How far the camera stands from the ship's centre, in scene radii: the strength of the perspective. */
    public static final double DISTANCE = 4.0;

    /** The scene's radius as a multiple of the bubble's largest: room for the sensor ring and its labels. */
    public static final double SCENE = 1.45;

    private final double centreX;
    private final double centreY;
    private final double centreZ;
    private final double cosYaw;
    private final double sinYaw;
    private final double cosPitch;
    private final double sinPitch;
    private final double distance;
    private final double near;
    private final double far;
    private final double focal;
    private final double scale;
    private final double stageX;
    private final double stageY;
    private final Rect viewport;

    /**
     * @param centre the ship-local point drawn at the stage's centre: the bubble's centre
     * @param reach the bubble's horizontal radius, blocks
     * @param radiusY its vertical radius
     * @param fit how much of the stage the bubble's horizontal radius fills, zoom included
     * @param yaw the turn about the ship's vertical, radians
     * @param pitch how far above her the view is, radians, from level to just under straight down
     * @param viewport where the hologram may draw, GUI pixels
     * @param stage where it is fitted, GUI pixels, inside the viewport
     */
    public HoloCamera(ModelPoint centre, double reach, double radiusY, double fit, double yaw, double pitch,
            Rect viewport, Rect stage) {
        Objects.requireNonNull(centre, "centre");
        this.viewport = Objects.requireNonNull(viewport, "viewport");
        Objects.requireNonNull(stage, "stage");
        if (!(reach > 0 && radiusY > 0 && fit > 0)) {
            throw new IllegalArgumentException("a camera needs a bubble and a fit");
        }
        if (viewport.width() <= 0 || viewport.height() <= 0 || stage.width() <= 0 || stage.height() <= 0) {
            throw new IllegalArgumentException("the viewport and the stage must have an area");
        }
        this.centreX = centre.x();
        this.centreY = centre.y();
        this.centreZ = centre.z();
        this.cosYaw = Math.cos(yaw);
        this.sinYaw = Math.sin(yaw);
        this.cosPitch = Math.cos(pitch);
        this.sinPitch = Math.sin(pitch);
        this.stageX = stage.x() + stage.width() / 2.0;
        this.stageY = stage.y() + stage.height() / 2.0;
        double radius = SCENE * Math.max(reach, radiusY);
        this.distance = DISTANCE * radius;
        this.near = distance - radius;
        this.far = distance + radius;
        // The fit the orthographic display used: at any turn the bubble's plan spans its diameter across
        // the stage, and its height plus that diameter foreshortened by the pitch down it.
        double fitted = reach * fit;
        double across = 2.0 * fitted;
        double down = 2.0 * radiusY * Math.min(1.0, fit) * cosPitch + across * sinPitch;
        double ortho = FILL * Math.min(stage.width() / across, stage.height() / Math.max(down, 1.0e-9));
        // A sphere seen in perspective looks larger than its orthographic self by D / sqrt(D^2 - r^2):
        // scaled down by that, the fitted bubble keeps the margin it had.
        double r = Math.min(fitted, 0.99 * distance);
        this.scale = ortho * Math.sqrt(distance * distance - r * r) / distance;
        this.focal = scale * distance;
    }

    /**
     * Where a ship-local point lands.
     *
     * @param x a ship-local x
     * @param y its y
     * @param z its z
     * @param out where to write the GUI x, the GUI y (growing downward) and the normalised depth, from
     *     -1 at the near plane to 1 at the far one
     * @param offset the first index written
     */
    public void project(double x, double y, double z, double[] out, int offset) {
        double dx = x - centreX;
        double dy = y - centreY;
        double dz = z - centreZ;
        double ex = -cosYaw * dx + sinYaw * dz;
        double toward = sinYaw * dx + cosYaw * dz;
        double ey = cosPitch * dy + sinPitch * toward;
        double ez = -(cosPitch * toward - sinPitch * dy) - distance;
        double w = -ez;
        out[offset] = stageX + focal * ex / w;
        out[offset + 1] = stageY - focal * ey / w;
        out[offset + 2] = ((-(far + near) / (far - near)) * ez - 2.0 * far * near / (far - near)) / w;
    }

    /**
     * The ray from the eye through a GUI point, in ship-local space (plan section 6.8: a double click focuses on the
     * hull point under the cursor).
     *
     * @param guiX a GUI x
     * @param guiY a GUI y
     * @return the eye's ship-local x, y and z, then the ray's direction (not normalised)
     */
    public double[] ray(double guiX, double guiY) {
        double a = (guiX - stageX) / focal;
        double b = -(guiY - stageY) / focal;
        double[] eye = back(0.0, 0.0, distance);
        double[] direction = back(a, b, -1.0);
        return new double[] {centreX + eye[0], centreY + eye[1], centreZ + eye[2], direction[0], direction[1],
            direction[2]};
    }

    /** @return the view's right in ship-local space, a unit vector */
    public double[] right() {
        return back(1.0, 0.0, 0.0);
    }

    /** @return the view's up in ship-local space, a unit vector */
    public double[] up() {
        return back(0.0, 1.0, 0.0);
    }

    /** @return the ship-local point at the stage's centre */
    public double[] centre() {
        return new double[] {centreX, centreY, centreZ};
    }

    /** The view's rotation undone: a vector in eye axes back into ship-local axes. */
    private double[] back(double ex, double ey, double ez) {
        return new double[] {
            -cosYaw * ex + sinPitch * sinYaw * ey - cosPitch * sinYaw * ez,
            cosPitch * ey + sinPitch * ez,
            sinYaw * ex + sinPitch * cosYaw * ey - cosPitch * cosYaw * ez};
    }

    /**
     * @param x a ship-local x
     * @param y its y
     * @param z its z
     * @return the GUI x, the GUI y and the normalised depth
     */
    public double[] project(double x, double y, double z) {
        double[] out = new double[3];
        project(x, y, z, out, 0);
        return out;
    }

    /**
     * How squarely a surface faces the viewer, taking the view straight down the camera's axis.
     *
     * @param nx the surface's outward normal, ship-local x
     * @param ny y
     * @param nz z
     * @return 1 facing them, 0 edge-on, -1 facing away
     */
    public double facing(double nx, double ny, double nz) {
        return -cosPitch * sinYaw * nx + sinPitch * ny - cosPitch * cosYaw * nz;
    }

    /**
     * The GUI pixels one block spans at a point, along the screen.
     *
     * @param x a ship-local x
     * @param y its y
     * @param z its z
     * @return pixels per block there: larger nearer the viewer
     */
    public double pixelsPerBlockAt(double x, double y, double z) {
        double dx = x - centreX;
        double dy = y - centreY;
        double dz = z - centreZ;
        double toward = sinYaw * dx + cosYaw * dz;
        double w = cosPitch * toward - sinPitch * dy + distance;
        return focal / w;
    }

    /** @return GUI pixels per block at the ship's centre */
    public double scale() {
        return scale;
    }

    /**
     * The model-view matrix for vertices given relative to an origin, which keeps a shipyard position
     * tens of millions of blocks out exact in the floats the GPU is given.
     *
     * @param originX the ship-local x the vertices are measured from
     * @param originY y
     * @param originZ z
     * @return the matrix, column-major, as OpenGL takes it
     */
    public float[] modelView(double originX, double originY, double originZ) {
        double[][] r = {
            {-cosYaw, 0.0, sinYaw},
            {sinPitch * sinYaw, cosPitch, sinPitch * cosYaw},
            {-cosPitch * sinYaw, sinPitch, -cosPitch * cosYaw},
        };
        double ox = originX - centreX;
        double oy = originY - centreY;
        double oz = originZ - centreZ;
        float[] m = new float[16];
        for (int row = 0; row < 3; row++) {
            m[row] = (float) r[row][0];
            m[4 + row] = (float) r[row][1];
            m[8 + row] = (float) r[row][2];
            double t = r[row][0] * ox + r[row][1] * oy + r[row][2] * oz - (row == 2 ? distance : 0.0);
            m[12 + row] = (float) t;
        }
        m[15] = 1.0f;
        return m;
    }

    /**
     * The perspective projection over the viewport, off-centre so the ship's centre is the stage's.
     *
     * @return the matrix, column-major
     */
    public float[] projection() {
        double vw = viewport.width();
        double vh = viewport.height();
        float[] m = new float[16];
        m[0] = (float) (2.0 * focal / vw);
        m[5] = (float) (2.0 * focal / vh);
        m[8] = (float) (1.0 - 2.0 * (stageX - viewport.x()) / vw);
        m[9] = (float) (2.0 * (stageY - viewport.y()) / vh - 1.0);
        m[10] = (float) (-(far + near) / (far - near));
        m[11] = -1.0f;
        m[14] = (float) (-2.0 * far * near / (far - near));
        return m;
    }

    /**
     * The projection for marks already placed with {@link #project}: GUI pixels over the viewport to
     * normalised coordinates, the depth passed through, so they are depth-tested against the hull.
     *
     * @return the matrix, column-major
     */
    public float[] overlayProjection() {
        double vw = viewport.width();
        double vh = viewport.height();
        float[] m = new float[16];
        m[0] = (float) (2.0 / vw);
        m[5] = (float) (-2.0 / vh);
        m[10] = 1.0f;
        m[12] = (float) (-1.0 - 2.0 * viewport.x() / vw);
        m[13] = (float) (1.0 + 2.0 * viewport.y() / vh);
        m[15] = 1.0f;
        return m;
    }

    /** @return the viewport the projections cover */
    public Rect viewport() {
        return viewport;
    }

    /** @return how far the camera stands from the ship's centre, blocks */
    public double distance() {
        return distance;
    }
}
