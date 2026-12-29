package dev.voidcraft.adapter.fabric.client.farhull;

import net.fabricmc.fabric.api.client.rendering.v1.WorldRenderContext;
import net.minecraft.world.phys.Vec3;

/**
 * What the warp draws of ships past the end of the view ({@link FarHullPass#look}): its light is drawn with the far
 * hulls, in their projection and over their depth, before that depth is cleared. So a hull and her own warp hide one
 * another as they should, and everything nearer hides both.
 */
public interface FarHullWarpLook {

    /**
     * What is done to one far hull as she goes through.
     *
     * @param through where the hole or the water she goes through is, camera-relative, or null when there is none
     * @param bow her bow, world, unit
     * @param ahead whether what is ahead of it is gone (she is going), rather than what is behind it still to come
     * @param lamp where the light that falls on her is, camera-relative
     * @param light that light, red, green, blue
     */
    record Passing(double[] through, double[] bow, boolean ahead, double[] lamp, float[] light) { }

    /**
     * @param eye where they watch from
     * @param viewFar the view's far plane, metres
     * @param nanos the clock
     * @return the nearest and farthest any of it is drawn, metres; null when there is nothing to draw
     */
    double[] range(Vec3 eye, double viewFar, long nanos);

    /** Draws it: the far hulls' projection is set, and their depth is there to test against. */
    void draw(WorldRenderContext context, double viewFar, long nanos);

    /** @return what is done to a far hull that is in a warp, or null */
    Passing passing(long id, Vec3 eye, long nanos);
}
