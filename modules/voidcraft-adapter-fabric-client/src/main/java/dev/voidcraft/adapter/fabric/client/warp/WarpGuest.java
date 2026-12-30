package dev.voidcraft.adapter.fabric.client.warp;

import dev.voidcraft.model.space.BlockCell;
import java.util.Optional;
import org.joml.Matrix4d;

/**
 * Where a ship of a break-in is drawn from her own outside blocks (ADR-0182 Amendment 2) while the engine does not hold
 * her: the film gives her middle and her three axes, as long as they are to be drawn. Pure.
 */
final class WarpGuest {

    private WarpGuest() {
    }

    /**
     * @param centre her middle, world
     * @param axes her right, up and bow, world, as much longer or shorter than one as she is drawn
     * @param low the lowest cell of her blocks, ship-local
     * @param high the highest
     * @return what takes a place among her blocks to the world
     */
    static Matrix4d place(double[] centre, double[][] axes, BlockCell low, BlockCell high) {
        return new Matrix4d(axes[0][0], axes[0][1], axes[0][2], 0, axes[1][0], axes[1][1], axes[1][2], 0,
                axes[2][0], axes[2][1], axes[2][2], 0, centre[0], centre[1], centre[2], 1)
                .translate(-(low.x() + high.x() + 1) / 2.0, -(low.y() + high.y() + 1) / 2.0,
                        -(low.z() + high.z() + 1) / 2.0);
    }

    /** @return her hull as it is drawn, not stretched; {@code size} is her own */
    static WarpHull hull(double[] centre, double[][] axes, double[] size) {
        double k = length(axes[0]);
        return new WarpHull(centre, unit(axes[0]), unit(axes[1]), unit(axes[2]), scaled(size, k));
    }

    /** @return how much she is drawn out along her bow */
    static double stretch(double[][] axes) {
        return length(axes[2]) / Math.max(1e-9, length(axes[0]));
    }

    /** @return a light on her, its flash as much nearer her as she is drawn smaller */
    static WarpLight.HullLight light(WarpLight.HullLight full, double[][] axes) {
        return new WarpLight.HullLight(full.amount(), full.key(), full.side(), full.rim(),
                scaled(full.shockAt(), length(axes[0])), full.shock());
    }

    /**
     * @param low the lowest cell of her blocks, ship-local
     * @param high the highest
     * @param yardLow the lowest cell of the hull the engine has of her, in the shipyard
     * @param yardHigh the highest
     * @return how far the one is from the other, empty when they are not of a size: she has changed since
     */
    static Optional<double[]> yard(BlockCell low, BlockCell high, BlockCell yardLow, BlockCell yardHigh) {
        double[] d = {yardLow.x() - low.x(), yardLow.y() - low.y(), yardLow.z() - low.z()};
        boolean same = yardHigh.x() - high.x() == d[0] && yardHigh.y() - high.y() == d[1]
                && yardHigh.z() - high.z() == d[2];
        return same ? Optional.of(d) : Optional.empty();
    }

    private static double length(double[] v) {
        return Math.sqrt(v[0] * v[0] + v[1] * v[1] + v[2] * v[2]);
    }

    private static double[] unit(double[] v) {
        return scaled(v, 1 / Math.max(1e-9, length(v)));
    }

    private static double[] scaled(double[] v, double k) {
        return new double[] {v[0] * k, v[1] * k, v[2] * k};
    }
}
