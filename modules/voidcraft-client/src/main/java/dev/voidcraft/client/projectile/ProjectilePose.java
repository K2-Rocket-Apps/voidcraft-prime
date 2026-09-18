package dev.voidcraft.client.projectile;

/**
 * Where a renderer should draw one guided round this frame, and which way its nose points.
 *
 * <p>Deliberately mutable and caller-owned: {@link ProjectileTracks#sample} writes into one of
 * these rather than returning a fresh value, so drawing every live track every frame allocates
 * nothing — Issue #152's performance constraint. A renderer keeps one instance and reuses it.
 *
 * <p>The heading is a unit vector in world space. It is presentation only: it is the direction
 * the round is being <em>drawn</em> as travelling, interpolated between two authoritative
 * velocities, and decides nothing.
 */
public final class ProjectilePose {

    private double worldX;
    private double worldY;
    private double worldZ;
    private double headingX;
    private double headingY;
    private double headingZ = 1.0;

    /** A pose at the origin, pointing along +z. */
    public ProjectilePose() {
    }

    /**
     * The world-space x to draw at.
     *
     * @return the world-space x
     */
    public double worldX() {
        return worldX;
    }

    /**
     * The world-space y to draw at.
     *
     * @return the world-space y
     */
    public double worldY() {
        return worldY;
    }

    /**
     * The world-space z to draw at.
     *
     * @return the world-space z
     */
    public double worldZ() {
        return worldZ;
    }

    /**
     * The x component of the unit heading.
     *
     * @return the heading's x
     */
    public double headingX() {
        return headingX;
    }

    /**
     * The y component of the unit heading.
     *
     * @return the heading's y
     */
    public double headingY() {
        return headingY;
    }

    /**
     * The z component of the unit heading.
     *
     * @return the heading's z
     */
    public double headingZ() {
        return headingZ;
    }

    /**
     * Sets the position to draw at.
     *
     * @param x the world-space x
     * @param y the world-space y
     * @param z the world-space z
     */
    void setPosition(double x, double y, double z) {
        this.worldX = x;
        this.worldY = y;
        this.worldZ = z;
    }

    /**
     * Sets the heading from any non-zero vector, normalising it.
     *
     * @param x the x of the direction, any length
     * @param y the y of the direction, any length
     * @param z the z of the direction, any length
     * @return true when the heading was set; false for a zero vector, which leaves it as it was
     */
    boolean setHeading(double x, double y, double z) {
        double length = Math.sqrt(x * x + y * y + z * z);
        if (!(length > 0.0) || !Double.isFinite(length)) {
            return false;
        }
        this.headingX = x / length;
        this.headingY = y / length;
        this.headingZ = z / length;
        return true;
    }

    @Override
    public String toString() {
        return "ProjectilePose[at=(" + worldX + ", " + worldY + ", " + worldZ + "), heading=("
                + headingX + ", " + headingY + ", " + headingZ + ")]";
    }
}
