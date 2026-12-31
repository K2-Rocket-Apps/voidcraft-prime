package dev.voidcraft.adapter.fabric.client.warp;

import dev.voidcraft.adapter.vs.client.shield.VsClientShipTransforms;
import dev.voidcraft.adapter.vs.client.warp.VsWarpRenderMotion;
import dev.voidcraft.client.warp.WarpMotion;
import java.util.Optional;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4dc;
import org.joml.Vector3d;

/**
 * One hull as the warp draws round her: her middle in the world, her own three axes (right, up, and her bow, her model
 * {@code +z}), her size on each, one of her lengths (the Movie's {@code La}) and her bubble's radii.
 *
 * @param centre her middle, world
 * @param right her model x, world, unit
 * @param up her model y, world, unit
 * @param bow her model z, world, unit
 * @param size her breadth, height and length, metres
 */
record WarpHull(double[] centre, double[] right, double[] up, double[] bow, double[] size) {

    /** @return one of her lengths, metres */
    double length() {
        return WarpMotion.shipLength(size[0], size[1], size[2]);
    }

    /** @return her bubble's radii across, up and along her */
    double[] radii() {
        return WarpMotion.bubbleRadii(size[0], size[1], size[2]);
    }

    /** @return the bow net's scale round her */
    double bowScale() {
        return WarpMotion.bowScale(size[0], size[1], size[2]);
    }

    /**
     * @param camera the camera
     * @param right metres to her right
     * @param up metres up
     * @param along metres toward her bow
     * @return that point, camera-relative
     */
    double[] at(Vec3 camera, double right, double up, double along) {
        return new double[] {
            centre[0] + this.right[0] * right + this.up[0] * up + bow[0] * along - camera.x,
            centre[1] + this.right[1] * right + this.up[1] * up + bow[1] * along - camera.y,
            centre[2] + this.right[2] * right + this.up[2] * up + bow[2] * along - camera.z};
    }

    /** @return her hull, metres to her right, up and toward her bow from where it is */
    WarpHull moved(double right, double up, double along) {
        return new WarpHull(at(Vec3.ZERO, right, up, along), this.right, this.up, bow, size);
    }

    /**
     * Her bubble's three half-axes.
     *
     * @param swell how much bigger than its own size
     * @param stretch her stretch along her bow
     * @return across, up and along
     */
    double[][] bubbleAxes(double swell, double stretch) {
        double[] r = radii();
        double along = WarpMotion.bubbleLength(r[2], stretch) * swell;
        return new double[][] {scaled(right, r[0] * swell), scaled(up, r[1] * swell), scaled(bow, along)};
    }

    private static double[] scaled(double[] v, double k) {
        return new double[] {v[0] * k, v[1] * k, v[2] * k};
    }

    /**
     * A hull where a warp event happened, for when her own is not loaded: the event's point, its heading as her bow,
     * and a hull of the event's radius.
     */
    static WarpHull ofEvent(dev.voidcraft.model.warp.Warp.Event e) {
        double r = e.radius();
        return new WarpHull(new double[] {e.x(), e.y(), e.z()}, new double[] {e.headingZ(), 0, -e.headingX()},
                new double[] {0, 1, 0}, new double[] {e.headingX(), 0, e.headingZ()},
                new double[] {r * 0.5, r * 0.35, r * 1.4});
    }

    /** A far hull's, which is all this client has of a ship kilometres off. */
    static WarpHull of(dev.voidcraft.adapter.fabric.client.farhull.FarHullWarp.Hull h) {
        return new WarpHull(h.centre(), h.right(), h.up(), h.bow(), h.size());
    }

    /** @return whether an event happened where she is: two hulls cannot share a place */
    boolean near(dev.voidcraft.model.warp.Warp.Event e) {
        double r = Math.max(8, e.radius() * 0.5);
        double x = e.x() - centre[0];
        double y = e.y() - centre[1];
        double z = e.z() - centre[2];
        return x * x + y * y + z * z <= r * r;
    }

    /**
     * An event of hers, as the server would tell it.
     *
     * @param kind what happens
     * @param lane the way she goes, level (x, z); her bow's when unknown
     * @param way which kind of warp she goes by
     * @return the event
     */
    dev.voidcraft.model.warp.Warp.Event event(dev.voidcraft.model.warp.Warp.EventKind kind, Optional<double[]> lane,
            dev.voidcraft.model.warp.Warp.Kind way) {
        double[] to = lane.orElseGet(() -> new double[] {bow[0], bow[2]});
        double flat = Math.hypot(to[0], to[1]);
        double x = flat < 1e-6 ? 0 : to[0] / flat;
        double z = flat < 1e-6 ? 1 : to[1] / flat;
        double r = Math.max(size[0], Math.max(size[1], size[2])) / 2 + 4;
        return new dev.voidcraft.model.warp.Warp.Event(kind, centre[0], centre[1], centre[2],
                (float) Math.max(1, Math.min(512, r)), (float) x, (float) z, way);
    }

    /**
     * @param level the client level
     * @param id the ship
     * @param eye where someone looks from, world
     * @return whether her own blocks are over them, so they are in a room of hers rather than out on her hull
     */
    static boolean roofed(Level level, long id, Vec3 eye) {
        Optional<Matrix4dc> toWorld = VsClientShipTransforms.tickShipToWorld(level, id);
        if (toWorld.isEmpty()) {
            return false;
        }
        Vector3d p = toWorld.get().invert(new org.joml.Matrix4d()).transformPosition(new Vector3d(eye.x, eye.y,
                eye.z));
        net.minecraft.core.BlockPos.MutableBlockPos at = new net.minecraft.core.BlockPos.MutableBlockPos();
        for (int up = 1; up <= 24; up++) {
            if (!level.getBlockState(at.set(p.x, p.y + up, p.z)).isAir()) {
                return true;
            }
        }
        return false;
    }

    /**
     * One loaded ship's hull.
     *
     * @param level the client level
     * @param id the ship
     * @param rest where she really is this frame, without what her motion does to her, rather than as she is drawn
     * @return her hull, empty when she is not loaded or has no blocks
     */
    static Optional<WarpHull> of(Level level, long id, boolean rest) {
        Optional<Matrix4dc> toWorld = rest ? VsWarpRenderMotion.restShipToWorld(level, id)
                : VsClientShipTransforms.renderShipToWorld(level, id);
        var extent = VsClientShipTransforms.blockExtent(level, id);
        if (toWorld.isEmpty() || extent.isEmpty()) {
            return Optional.empty();
        }
        var min = extent.get().min();
        var max = extent.get().max();
        double sx = max.x() - min.x() + 1;
        double sy = max.y() - min.y() + 1;
        double sz = max.z() - min.z() + 1;
        Vector3d c = toWorld.get().transformPosition(new Vector3d(min.x() + sx / 2, min.y() + sy / 2,
                min.z() + sz / 2));
        double[][] axes = new double[3][];
        double[][] unit = {{1, 0, 0}, {0, 1, 0}, {0, 0, 1}};
        for (int a = 0; a < 3; a++) {
            Vector3d d = toWorld.get().transformDirection(new Vector3d(unit[a][0], unit[a][1], unit[a][2]));
            double l = d.length();
            if (!(l > 1e-9)) {
                return Optional.empty();
            }
            axes[a] = new double[] {d.x / l, d.y / l, d.z / l};
        }
        return Optional.of(new WarpHull(new double[] {c.x, c.y, c.z}, axes[0], axes[1], axes[2],
                new double[] {sx, sy, sz}));
    }
}
