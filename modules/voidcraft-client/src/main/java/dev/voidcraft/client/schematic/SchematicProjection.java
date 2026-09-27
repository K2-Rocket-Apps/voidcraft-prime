package dev.voidcraft.client.schematic;

import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.ModelVector;
import java.util.Objects;

/**
 * Where a ship-local point lands on the schematic panel: a three-quarter view from above, turned
 * about the ship's vertical, scaled so the whole of a box (normally the shield bubble's) stays
 * inside the panel at every turn.
 *
 * <p>An orthographic view, not a perspective one, because a schematic is read by comparing sizes
 * and positions across the ship; perspective would make the bow look bigger than the stern for no
 * reason but where the camera stood.
 *
 * <p>It is a rotation of the hull, never its mirror image. Ship-local space is right-handed with
 * {@code +Y} up (ADR-0006), so a viewer looking along {@code +Z} has {@code +X} on their left, and
 * that is where the display draws it: a console on a hull's {@code -X} side stands on the right of
 * the schematic seen from astern, as it does aboard.
 */
public final class SchematicProjection {

    private final ModelPoint centre;
    private final double panelCentreX;
    private final double panelCentreY;
    private final double scale;
    private final double cosYaw;
    private final double sinYaw;
    private final double cosPitch;
    private final double sinPitch;

    /**
     * @param centre the ship-local point drawn at the panel's centre
     * @param halfExtents half the box that must fit, on ship-local axes
     * @param panelX the panel's left edge, screen pixels
     * @param panelY its top edge
     * @param panelWidth its width
     * @param panelHeight its height
     * @param yaw the turn about the ship's vertical, radians; zero looks at her from dead astern
     * @param pitch how far above her the view is, radians, from 0 (level) to just under half pi
     */
    public SchematicProjection(ModelPoint centre, ModelVector halfExtents, double panelX, double panelY,
            double panelWidth, double panelHeight, double yaw, double pitch) {
        this.centre = Objects.requireNonNull(centre, "centre");
        Objects.requireNonNull(halfExtents, "halfExtents");
        if (!(panelWidth > 0 && panelHeight > 0)) {
            throw new IllegalArgumentException("the panel must have an area");
        }
        this.panelCentreX = panelX + panelWidth / 2.0;
        this.panelCentreY = panelY + panelHeight / 2.0;
        this.cosYaw = Math.cos(yaw);
        this.sinYaw = Math.sin(yaw);
        this.cosPitch = Math.cos(pitch);
        this.sinPitch = Math.sin(pitch);
        // At any turn the box's footprint spans at most its horizontal diagonal across the panel, and
        // its height plus that diagonal foreshortened by the pitch down it.
        double across = 2.0 * Math.hypot(halfExtents.x(), halfExtents.z());
        double down = 2.0 * halfExtents.y() * cosPitch + across * sinPitch;
        this.scale = FILL * Math.min(panelWidth / across, panelHeight / Math.max(down, 1.0e-9));
    }

    /** How much of the panel the fitted box may use. */
    static final double FILL = 0.94;

    /**
     * @param x a ship-local x
     * @param y its y
     * @param z its z
     * @return the screen x, the screen y (growing downward, as the GUI's does) and a depth that is
     *     larger the nearer the point is to the viewer
     */
    public double[] project(double x, double y, double z) {
        double[] out = new double[3];
        projectInto(x, y, z, out, 0);
        return out;
    }

    /**
     * {@link #project} without allocating: the three values are written to {@code out} from
     * {@code offset}, for the per-frame loops that project every face of a hull.
     *
     * @param x a ship-local x
     * @param y its y
     * @param z its z
     * @param out where to write the screen x, the screen y and the nearness
     * @param offset the first index written
     */
    public void projectInto(double x, double y, double z, double[] out, int offset) {
        double dx = x - centre.x();
        double dy = y - centre.y();
        double dz = z - centre.z();
        // The viewer looks along the turned +Z; in a right-handed frame their right is the turned -X.
        double across = dz * sinYaw - dx * cosYaw;
        double toward = dx * sinYaw + dz * cosYaw;
        double up = dy * cosPitch + toward * sinPitch;
        double depth = toward * cosPitch - dy * sinPitch;
        out[offset] = panelCentreX + scale * across;
        out[offset + 1] = panelCentreY - scale * up;
        out[offset + 2] = -depth;
    }

    /**
     * How squarely a surface faces the viewer.
     *
     * @param nx the surface's outward normal, ship-local x
     * @param ny y
     * @param nz z
     * @return the normal's component toward the viewer: 1 facing them, 0 edge-on, -1 facing away
     */
    public double facing(double nx, double ny, double nz) {
        return ny * sinPitch - (nx * sinYaw + nz * cosYaw) * cosPitch;
    }

    /** @return screen pixels per metre */
    public double scale() {
        return scale;
    }
}
