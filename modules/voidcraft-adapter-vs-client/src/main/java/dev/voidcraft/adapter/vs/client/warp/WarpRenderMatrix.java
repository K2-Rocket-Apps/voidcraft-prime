package dev.voidcraft.adapter.vs.client.warp;

import dev.voidcraft.contract.warp.WarpRenderMotion;
import org.joml.Matrix4d;
import org.joml.Quaterniond;
import org.joml.Quaterniondc;
import org.joml.Vector3d;
import org.joml.Vector3dc;

/**
 * The one transform a warp render motion gives a hull ({@link WarpRenderMotion#at}'s numbers), in plain
 * JOML: shared by the engine's own ships ({@link VsWarpRenderMotion}, through Valkyrien Skies' transform) and by the
 * far hulls of Issue #999, so the two draw a warping ship the same way.
 *
 * <p>A body placed at {@code position}, turned by {@code rotation} and scaled by {@code scaling} about its model point
 * {@code pivot} ({@code T(position) R S T(-pivot)}, the engine's ship-to-world) is drawn, under offsets
 * {@code o = {port, up, bow, stretch, shown, roll}}, with
 * <pre>T(position + R (S o)) R Rz(roll) S' Sz(stretch) T(-pivot)</pre>
 * where {@code S'} is {@code S}, or {@code S} shrunk to a ten-thousandth when she is hidden, and {@code Sz} stretches
 * along her model {@code z} (her bow) about the pivot, or about her middle when that is told, only while she is shown
 * and the stretch differs from 1. The offsets are metres along her model axes before her scale; the stretch is at least
 * 0.05.
 */
public final class WarpRenderMatrix {

    /** How small a hidden hull is shrunk to. */
    static final double HIDDEN_SCALE = 1e-4;

    private WarpRenderMatrix() {
    }

    /** @return whether the offsets draw her: {@code o[4] > 0.5}, or no such entry */
    public static boolean shown(double[] o) {
        return WarpRenderMotion.shown(o);
    }

    /** @return her stretch along her bow, at least 0.05 */
    public static double stretch(double[] o) {
        return Math.max(0.05, o[3]);
    }

    /** @return whether a stretch is applied at all: she is shown and it differs from 1 */
    public static boolean stretched(double[] o) {
        return shown(o) && Math.abs(stretch(o) - 1) > 1e-4;
    }

    /**
     * @param dest receives {@code position + R (S o)}
     * @return {@code dest}
     */
    public static Vector3d position(Vector3dc position, Quaterniondc rotation, Vector3dc scaling, double[] o,
            Vector3d dest) {
        Vector3d offset = new Vector3d(o[0] * scaling.x(), o[1] * scaling.y(), o[2] * scaling.z());
        rotation.transform(offset);
        return dest.set(position).add(offset);
    }

    /**
     * As above, for one whose bow is swung about her middle: the engine turns her about her pivot, so she is moved by
     * what that would carry her middle away.
     *
     * @param pivot her model point the transform turns about
     * @param o the offsets; with eleven, her middle in her model is {@code o[8], o[9], o[10]}
     * @param dest receives the position
     * @return {@code dest}
     */
    public static Vector3d position(Vector3dc position, Vector3dc pivot, Quaterniondc rotation, Vector3dc scaling,
            double[] o, Vector3d dest) {
        position(position, rotation, scaling, o, dest);
        if (o.length <= 10) {
            return dest;
        }
        Vector3d arm = new Vector3d(o[8], o[9], o[10]).sub(pivot).mul(scaling);
        return dest.add(rotation.transform(arm, new Vector3d())).sub(rotation(rotation, o).transform(arm,
                new Vector3d()));
    }

    /**
     * @return her rotation turned by her roll about her bow, or {@code rotation} itself with no roll; with eight
     *     offsets her bow is first swung by {@code o[6]} toward her model {@code x} and then up by {@code o[7]},
     *     radians
     */
    public static Quaterniondc rotation(Quaterniondc rotation, double[] o) {
        if (o.length > 7 && (o[6] != 0 || o[7] != 0)) {
            return new Quaterniond(rotation).rotateY(o[6]).rotateX(-o[7]).rotateZ(o[5]);
        }
        return o.length > 5 && o[5] != 0 ? new Quaterniond(rotation).rotateZ(o[5]) : rotation;
    }

    /**
     * @param dest receives her scale: {@code scaling}, or shrunk to nothing while hidden
     * @return {@code dest}
     */
    public static Vector3d scaling(Vector3dc scaling, double[] o, Vector3d dest) {
        dest.set(scaling);
        return shown(o) ? dest : dest.mul(HIDDEN_SCALE);
    }

    /**
     * Stretches a ship-to-world matrix along her model {@code z} about her pivot, in place.
     *
     * @param toWorld her matrix, unstretched
     * @param pivot her model point the stretch is about ({@link #about})
     * @param stretch how much
     * @return {@code toWorld}
     */
    public static Matrix4d stretch(Matrix4d toWorld, Vector3dc pivot, double stretch) {
        return toWorld.translate(pivot.x(), pivot.y(), pivot.z())
                .scale(1, 1, stretch)
                .translate(-pivot.x(), -pivot.y(), -pivot.z());
    }

    /**
     * The whole matrix she is drawn with.
     *
     * @param position where her pivot stands in the world, unmoved
     * @param pivot her model point the transform turns and stretches about (the engine's position in ship)
     * @param rotation model axes onto world axes
     * @param scaling her scale (1 for a far hull)
     * @param o the motion's offsets this frame
     * @param dest receives the matrix
     * @return {@code dest}
     */
    public static Matrix4d toWorld(Vector3dc position, Vector3dc pivot, Quaterniondc rotation, Vector3dc scaling,
            double[] o, Matrix4d dest) {
        Vector3d at = position(position, pivot, rotation, scaling, o, new Vector3d());
        Vector3d scale = scaling(scaling, o, new Vector3d());
        dest.translation(at).rotate(rotation(rotation, o)).scale(scale)
                .translate(-pivot.x(), -pivot.y(), -pivot.z());
        return stretched(o) ? stretch(dest, about(pivot, o), stretch(o)) : dest;
    }

    /** @return her model point she is stretched about: her middle when it is told, as she is then turned about it */
    static Vector3dc about(Vector3dc pivot, double[] o) {
        return o.length > 10 ? new Vector3d(o[8], o[9], o[10]) : pivot;
    }
}
