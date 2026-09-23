package dev.voidcraft.client.hud;

import java.util.Objects;

/**
 * The conformal overlay's one coordinate conversion: a believed world position, or a world
 * direction, into a view's own space and onto its pixels.
 *
 * <p>Every mark the overlay places goes through {@link #toView} or {@link #directionToView} and
 * nothing else, so there is exactly one place where "where the crew believes the contact is" becomes
 * "where on the glass to draw it". View space is the view's own basis: {@code right}, {@code up},
 * and {@code depth} along the look direction. Pixels run from the viewport's top-left corner,
 * {@code x} to the right and {@code y} downwards, as every engine screen does.
 *
 * <p>A point behind the eye, or level with it, has no position on the glass: {@link ViewPoint#inFront}
 * is false and its pixel coordinates are not meaningful. The overlay then points at it from the edge
 * of the view instead ({@code TacticalOverlay.placeChevron}), using the view-space offsets, which remain valid
 * behind the eye.
 *
 * <p>Nothing here allocates: the result is written into a caller-owned {@link ViewPoint}.
 */
public final class ViewProjection {

    /**
     * The nearest depth that still projects, in the offset's own units. Anything closer is treated as
     * level with the eye: dividing by a vanishing depth would throw it to infinity. For a position that
     * is five centimetres; for a unit direction (a bearing) it means more than about 87° off the look
     * axis, where a direction's projection is already far outside any field of view the game allows.
     */
    public static final double NEAR_METRES = 0.05;

    private ViewProjection() {
    }

    /**
     * Converts a believed world position into view space and onto the view's pixels.
     *
     * @param pose the view
     * @param worldX metres east
     * @param worldY metres up
     * @param worldZ metres south
     * @param out receives the result
     * @return whether the point is in front of the eye and inside the viewport
     */
    public static boolean toView(ViewPose pose, double worldX, double worldY, double worldZ, ViewPoint out) {
        return directionToView(pose, worldX - pose.eyeX(), worldY - pose.eyeY(), worldZ - pose.eyeZ(), out);
    }

    /**
     * Converts a world-space offset from the eye into view space and onto the view's pixels.
     *
     * <p>A direction is an offset of any length: a bearing, which says which way but not how far, is
     * projected as a unit offset along it.
     *
     * @param pose the view
     * @param offsetX metres east of the eye
     * @param offsetY metres above the eye
     * @param offsetZ metres south of the eye
     * @param out receives the result
     * @return whether the offset is in front of the eye and inside the viewport
     */
    public static boolean directionToView(
            ViewPose pose, double offsetX, double offsetY, double offsetZ, ViewPoint out) {
        Objects.requireNonNull(pose, "pose");
        Objects.requireNonNull(out, "out");
        double right = ViewPose.dot(offsetX, offsetY, offsetZ, pose.rightX(), pose.rightY(), pose.rightZ());
        double up = ViewPose.dot(offsetX, offsetY, offsetZ, pose.upX(), pose.upY(), pose.upZ());
        double depth = ViewPose.dot(offsetX, offsetY, offsetZ, pose.forwardX(), pose.forwardY(), pose.forwardZ());
        out.right = right;
        out.up = up;
        out.depth = depth;
        out.inFront = depth > NEAR_METRES;
        if (out.inFront) {
            double focal = pose.focalPixels();
            out.screenX = pose.width() / 2.0 + right / depth * focal;
            out.screenY = pose.height() / 2.0 - up / depth * focal;
        } else {
            out.screenX = Double.NaN;
            out.screenY = Double.NaN;
        }
        out.onScreen = out.inFront
                && out.screenX >= 0.0 && out.screenX <= pose.width()
                && out.screenY >= 0.0 && out.screenY <= pose.height();
        return out.onScreen;
    }

    /**
     * How many pixels a length at a given depth spans on the glass.
     *
     * @param pose the view
     * @param metres the length, across the line of sight
     * @param depth how far in front of the eye it is; at or behind {@link #NEAR_METRES} there is no
     *     answer
     * @return the pixel span, or NaN when the depth does not project
     */
    public static double pixelsAt(ViewPose pose, double metres, double depth) {
        Objects.requireNonNull(pose, "pose");
        if (!(depth > NEAR_METRES)) {
            return Double.NaN;
        }
        return metres / depth * pose.focalPixels();
    }

    /**
     * One point after conversion: a mutable holder, so the overlay's per-frame loop never allocates.
     */
    public static final class ViewPoint {

        double right;
        double up;
        double depth;
        double screenX;
        double screenY;
        boolean inFront;
        boolean onScreen;

        /** @return metres to the right of the eye, along the view's right axis */
        public double right() {
            return right;
        }

        /** @return metres above the eye, along the view's up axis */
        public double up() {
            return up;
        }

        /** @return metres in front of the eye, along the look direction; negative behind it */
        public double depth() {
            return depth;
        }

        /** @return pixels from the viewport's left edge; NaN when not {@link #inFront} */
        public double screenX() {
            return screenX;
        }

        /** @return pixels from the viewport's top edge; NaN when not {@link #inFront} */
        public double screenY() {
            return screenY;
        }

        /** @return whether the point lies in front of the eye */
        public boolean inFront() {
            return inFront;
        }

        /** @return whether the point lies in front of the eye and inside the viewport */
        public boolean onScreen() {
            return onScreen;
        }
    }
}
