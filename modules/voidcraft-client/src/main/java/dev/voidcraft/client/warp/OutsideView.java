package dev.voidcraft.client.warp;

import dev.voidcraft.client.warp.WarpOutsideConductor.Frame;

/**
 * How a picture of a ship going to warp lies in one view of the world (Issue #43, Boreshot): the eye and the way to the
 * screen in that ship's own frame, which is the one the shaders think in.
 *
 * <p>Large ships put their door kilometres ahead, past what the game draws at all. What lies past half that distance
 * is drawn nearer than it is, in its true order and at its true place on the screen, so nothing is cut off. One
 * instance is used again for every picture. It names no Minecraft type.
 */
public final class OutsideView {

    /** How far off a block of the cage may be before the coarse cage does: the pixels it is wide. */
    private static final double FINE_PIXELS = 3;
    /**
     * The furthest the far plane is believed, metres. The engine moves it out to the furthest ship it holds, and one
     * that has just gone is held in the corridor, millions of blocks off, for a frame or two. No depth buffer tells
     * anything apart that far off, and a float not even the plane from the end of the world.
     */
    private static final double FURTHEST = 8_192;

    /** {@code uEye}: the eye in the ship's frame. */
    public final float[] eye = new float[3];
    /** {@code uRowX}, {@code uRowY}, {@code uRowW}: from a point less the eye to the screen. */
    public final float[] rowX = new float[4];
    public final float[] rowY = new float[4];
    public final float[] rowW = new float[4];
    /**
     * {@code uDepth}: a distance {@code w} has the depth {@code [0] + [1] / w}; past {@code [2]} it is drawn nearer,
     * and never as far as {@code [3]}.
     */
    public final float[] depth = new float[4];
    /** {@code uRight} and {@code uUp}: the screen's own axes in the ship's frame. */
    public final float[] right = new float[3];
    public final float[] up = new float[3];
    /** {@code uBackX}, {@code uBackY}, {@code uBackW}: the way back, from the screen to a point less the eye. */
    public final float[] backX = new float[3];
    public final float[] backY = new float[3];
    public final float[] backW = new float[3];
    /** {@code uSunD}: toward the star, in the ship's frame. */
    public final float[] sun = new float[3];
    /** {@code uPixW}: how large a pixel is at a distance of 1. */
    public float pixel;

    private final double[] axes = new double[9];
    private double scale;

    /**
     * Reads one view.
     *
     * @param frame the picture
     * @param clip the matrix from a world point less the camera to clip space, column by column, 16 numbers
     * @param cameraX the camera in the world
     * @param cameraY the same
     * @param cameraZ the same
     * @param height the picture's height, pixels
     * @return whether it can be drawn; a view whose projection is not one an eye has cannot
     */
    public boolean look(Frame frame, float[] clip, double cameraX, double cameraY, double cameraZ, int height) {
        double x = frame.attitude[0];
        double y = frame.attitude[1];
        double z = frame.attitude[2];
        double w = frame.attitude[3];
        // Column by column: where her port side, her top and her bow point.
        axes[0] = 1 - 2 * (y * y + z * z);
        axes[1] = 2 * (x * y + w * z);
        axes[2] = 2 * (x * z - w * y);
        axes[3] = 2 * (x * y - w * z);
        axes[4] = 1 - 2 * (x * x + z * z);
        axes[5] = 2 * (y * z + w * x);
        axes[6] = 2 * (x * z + w * y);
        axes[7] = 2 * (y * z - w * x);
        axes[8] = 1 - 2 * (x * x + y * y);
        scale = frame.scale;
        double dx = (cameraX - frame.x) / scale;
        double dy = (cameraY - frame.y) / scale;
        double dz = (cameraZ - frame.z) / scale;
        double ahead = Math.sqrt(square(clip[3]) + square(clip[7]) + square(clip[11]));
        double wide = Math.sqrt(square(clip[0]) + square(clip[4]) + square(clip[8]));
        double high = Math.sqrt(square(clip[1]) + square(clip[5]) + square(clip[9]));
        // The game's far plane, out of the projection itself: a mod may have moved it.
        double a = (clip[2] * clip[3] + clip[6] * clip[7] + clip[10] * clip[11]) / square(ahead);
        double b = clip[14] - a * clip[15];
        double far = a - 1 > -b / FURTHEST ? b / (1 - a) : FURTHEST;
        if (!(scale > 0) || !(ahead > 1e-9) || !(wide > 1e-9) || !(high > 1e-9) || !(b < 0) || !(far > 1)
                || height <= 0 || !Double.isFinite(a) || !Double.isFinite(far) || !Double.isFinite(dx + dy + dz)) {
            return false;
        }
        for (int i = 0; i < 3; i++) {
            double ax = axes[i * 3];
            double ay = axes[i * 3 + 1];
            double az = axes[i * 3 + 2];
            eye[i] = (float) (dx * ax + dy * ay + dz * az);
            double toX = clip[0] * ax + clip[4] * ay + clip[8] * az;
            double toY = clip[1] * ax + clip[5] * ay + clip[9] * az;
            rowX[i] = (float) (toX * scale);
            rowY[i] = (float) (toY * scale);
            rowW[i] = (float) ((clip[3] * ax + clip[7] * ay + clip[11] * az) * scale);
            right[i] = (float) (toX / wide);
            up[i] = (float) (toY / high);
        }
        rowX[3] = clip[12];
        rowY[3] = clip[13];
        rowW[3] = clip[15];
        double volume = across(rowY, rowW, 1, backX) * rowX[0] + backX[1] * rowX[1] + backX[2] * rowX[2];
        if (!(Math.abs(volume) > 1e-18)) {
            return false;
        }
        across(rowY, rowW, 1 / volume, backX);
        across(rowW, rowX, 1 / volume, backY);
        across(rowX, rowY, 1 / volume, backW);
        depth[0] = (float) a;
        depth[1] = (float) b;
        depth[2] = (float) (far * .5);
        depth[3] = (float) (far * .98);
        pixel = (float) (2 / (high * height));
        return true;
    }

    /** The cross product of two rows times a number, and the first part of it again. */
    private static double across(float[] a, float[] b, double times, float[] out) {
        out[0] = (float) (((double) a[1] * b[2] - (double) a[2] * b[1]) * times);
        out[1] = (float) (((double) a[2] * b[0] - (double) a[0] * b[2]) * times);
        out[2] = (float) (((double) a[0] * b[1] - (double) a[1] * b[0]) * times);
        return out[0];
    }

    private static double square(double x) {
        return x * x;
    }

    /** Points {@link #sun} along a world direction. */
    public void light(double x, double y, double z) {
        for (int i = 0; i < 3; i++) {
            sun[i] = (float) (x * axes[i * 3] + y * axes[i * 3 + 1] + z * axes[i * 3 + 2]);
        }
    }

    /**
     * @param distance how far off something is, metres
     * @return how far off it is drawn: the same up to half of what the game draws, and always less than all of it
     */
    public double shown(double distance) {
        double from = depth[2];
        double to = depth[3];
        return distance <= from ? distance : from + (to - from) * (distance - from) / (distance - 2 * from + to);
    }

    /**
     * Whether any block of the cage can be on the screen. The door's light is seen from much further round, so this is
     * for the blocks alone.
     *
     * @param frame the picture this looked at last
     * @return false when none can be
     */
    public boolean cageInView(Frame frame) {
        // The collars reach from a length and a half astern to seven ahead, or from five astern when she comes; struck
        // blocks fly some ten half beams further.
        double ahead = frame.arriving > .5 ? -1.5 * frame.size[2] : 2.6 * frame.size[2];
        double reach = (frame.arriving > .5 ? 3.5 : 4.6) * frame.size[2] + 12 * frame.size[0];
        double x = -eye[0];
        double y = -eye[1];
        double z = ahead - eye[2];
        for (int plane = 0; plane < 5; plane++) {
            float[] row = plane < 2 ? rowX : rowY;
            double sign = plane == 4 ? 0 : (plane & 1) == 0 ? 1 : -1;
            double a = rowW[0] + sign * row[0];
            double b = rowW[1] + sign * row[1];
            double c = rowW[2] + sign * row[2];
            double at = a * x + b * y + c * z + rowW[3] + sign * row[3];
            if (at < -reach * Math.sqrt(a * a + b * b + c * c)) {
                return false;
            }
        }
        return true;
    }

    /**
     * @param frame the picture this looked at last
     * @return whether its blocks are large enough on the screen to be worth all of them
     */
    public boolean fine(Frame frame) {
        double nearest = Math.max(0, Math.sqrt(square(eye[0]) + square(eye[1]) + square(eye[2])) - 2 * frame.size[2]);
        return frame.size[0] * .215 >= FINE_PIXELS * pixel * nearest;
    }

    /**
     * Where a point of the ship's frame is drawn, for whoever draws without the shaders.
     *
     * @param x the point
     * @param y the same
     * @param z the same
     * @param out metres from the camera along the world's axes
     */
    void place(double x, double y, double z, double[] out) {
        double dx = (x - eye[0]) * scale;
        double dy = (y - eye[1]) * scale;
        double dz = (z - eye[2]) * scale;
        double far = Math.sqrt(dx * dx + dy * dy + dz * dz);
        double nearer = far > depth[2] ? shown(far) / far : 1;
        for (int i = 0; i < 3; i++) {
            out[i] = (dx * axes[i] + dy * axes[3 + i] + dz * axes[6 + i]) * nearer;
        }
    }
}
