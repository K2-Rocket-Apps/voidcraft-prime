package dev.voidcraft.adapter.fabric.client.warp;

import com.mojang.blaze3d.systems.RenderSystem;
import dev.voidcraft.client.warp.WarpMotion;
import java.util.Optional;
import net.minecraft.client.Minecraft;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;

/**
 * Her crew's sky in the bridge demo Movie's normal warp, with the warp's shaders, in {@code voidcraft:space}'s sky pass
 * (so every window shows it, and so does the bridge's forward viewscreen, whose nested pass draws the same sky): warp
 * space all round, per pixel, as the Movie's sky shader draws it; through the spin-up the bow of strings drawn round
 * her hull and tightening, snapping and whipping at the snap; and as she drops out the net ahead of her bow that
 * catches her, bulging, springing back and settling. Behind everything: her hull hides it, her windows show it.
 */
final class MovieSky {

    private static final float[] BOW_BLUE = {0.5f, 0.78f, 1f};
    private static final float[] BOW_AMBER = {1f, 0.55f, 0.2f};
    private static final float[] CATCH_BLUE = {0.55f, 0.8f, 1f};
    private static final float[] CATCH_AMBER = {1f, 0.62f, 0.3f};

    private static final float[] TRAIL = {1f, 0.78f, 0.5f};
    private static final float[] WHITE_BLUE = {0.8f, 0.9f, 1f};
    /**
     * How much closer a viewscreen looks at the warp than at the stars. Its picture is a wide one shown small; drawn as
     * wide, the strings and the streaks would be a miniature of what a window that size shows.
     */
    private static final float SCREEN_CLOSER = 1.65f;
    private static final double SCREEN_WIDTH = 1.4;

    private MovieSky() {
    }

    /** Draws something of the warp as a viewscreen shows it, when this is a viewscreen's pass. */
    static void closer(Runnable draw) {
        if (!dev.voidcraft.adapter.fabric.client.render.RenderPass.secondary()) {
            draw.run();
            return;
        }
        Matrix4f own = new Matrix4f(RenderSystem.getProjectionMatrix());
        com.mojang.blaze3d.vertex.VertexSorting sorting = RenderSystem.getVertexSorting();
        RenderSystem.setProjectionMatrix(new Matrix4f().scaling(SCREEN_CLOSER, SCREEN_CLOSER, 1).mul(own), sorting);
        try {
            draw.run();
        } finally {
            RenderSystem.setProjectionMatrix(own, sorting);
        }
    }

    /** A point off the camera on her axes, metres, and as much ahead as is asked. */
    static double[] off(WarpHull h, double[] by, double la) {
        double[] out = new double[3];
        for (int a = 0; a < 3; a++) {
            out[a] = (h.right()[a] * by[0] + h.up()[a] * by[1] + h.bow()[a] * by[2]) * la;
        }
        return out;
    }

    /**
     * @param pose the sky pass's pose
     * @param travel her heading, level (x, z)
     * @param space how much of the sky is warp space
     * @param snap seconds from the snap, NaN when no bow is drawn
     * @param caught seconds from the drop-out, NaN when no net is catching her
     * @param seconds the sky's clock
     * @param camera the camera this pass draws from
     * @param calm reduced motion: warp space crawls
     * @param sway how much of her slow roll and wander the sky shows, 1 the Movie's
     * @return whether it was drawn; false when the shaders are not loaded, and the CPU look must draw it
     */
    static boolean draw(Matrix4f pose, double[] travel, double space, double snap, double caught, double seconds,
            Vec3 camera, boolean calm, double sway) {
        boolean[] drew = new boolean[1];
        closer(() -> drew[0] = paint(pose, travel, space, snap, caught, seconds, camera, calm, sway));
        return drew[0];
    }

    private static boolean paint(Matrix4f pose, double[] travel, double space, double snap, double caught,
            double seconds,
            Vec3 camera, boolean calm, double sway) {
        if (WarpShaders.sky == null || WarpShaders.net == null) {
            return false;
        }
        double[] ahead = {travel[0], 0, travel[1]};
        double[] up = {0, 1, 0};
        double[] right = {-travel[1], 0, travel[0]};
        try {
            long now = System.nanoTime();
            double[][] lean = WarpStorm.lean(lean(right, up, ahead, now / 1e9, sway), now);
            double clock = calm ? seconds * 0.25 : seconds;
            if (space > 0 && !WarpStorm.sky(pose, lean, clock, space, true, now)
                    && !WarpGpu.sky(pose, lean[0], lean[1], lean[2], clock, space)) {
                return false;
            }
            if (Double.isNaN(snap) && Double.isNaN(caught)) {
                return true;
            }
            Minecraft client = Minecraft.getInstance();
            Optional<WarpHull> hull = client.player == null ? Optional.empty()
                    : WarpHold.aboard(client.player)
                            .flatMap(id -> WarpHull.of(client.level, id, false));
            // Round her own hull, wherever the camera is aboard; a hull the size of the Movie's when hers is unknown.
            WarpHull h = hull.orElseGet(() -> new WarpHull(new double[] {camera.x, camera.y, camera.z}, right, up,
                    ahead, new double[] {20, 12, 60}));
            double la = h.length();
            double width = dev.voidcraft.adapter.fabric.client.render.RenderPass.secondary() ? SCREEN_WIDTH : 1;
            if (!Double.isNaN(snap) && snap > -2.8) {
                // Where the Movie's bridge has it, from wherever aboard they look: she crouches back from it, and at
                // the snap is thrown through it.
                double[] at = off(h, WarpMotion.bowFromBridge(snap, System.nanoTime() / 1e9, calm), la);
                WarpGpu.strings(pose, at, h.right(), h.up(), h.bow(), h.bowScale(), snap, WarpGpu.BOW,
                        WarpMotion.tension(snap), 0, 0.72 * (snap > 0 ? 0.75 : 1), width, BOW_BLUE, BOW_AMBER);
                if (snap > 0 && space <= 0 && !calm) {
                    thrown(pose, h, at, la, snap);
                }
            }
            if (!Double.isNaN(caught) && caught >= 0) {
                WarpGpu.strings(pose, off(h, new double[] {0, 0, WarpMotion.netFromBridge(caught, calm)}, la),
                        h.right(),
                        h.up(), h.bow(), la, caught, WarpGpu.NET, 0, calm ? 0 : WarpMotion.netZ(caught), 1, width,
                        CATCH_BLUE, CATCH_AMBER);
            }
            return true;
        } finally {
            RenderSystem.enableBlend();
            RenderSystem.defaultBlendFunc();
            RenderSystem.depthMask(false);
        }
    }

    /** The instant she is thrown: her trail and the light far down her lane, past and ahead of them. */
    private static void thrown(Matrix4f pose, WarpHull h, double[] at, double la, double k) {
        WarpGpu.Lights lights = new WarpGpu.Lights();
        double e = Math.exp(-k * 4)
                * (dev.voidcraft.adapter.fabric.client.bridge.AccessibilityHolder.get().flashReduced() ? 0.35 : 1);
        double[] far = plus(at, h.bow(), la * 70);
        lights.strip(plus(at, h.bow(), la * Math.min(60, k * 160)), far, la * 0.22, TRAIL, e * 0.7, e * 0.9);
        lights.strip(at, plus(at, h.bow(), la * 30), la * 0.06, WHITE_BLUE, e * 0.5, e * 0.7);
        lights.draw(pose);
    }

    private static double[] plus(double[] p, double[] v, double by) {
        return new double[] {p[0] + v[0] * by, p[1] + v[1] * by, p[2] + v[2] * by};
    }

    /**
     * Warp space as she sways in it: her crew's room stays still about them, so it is the sky that rolls and wanders,
     * by as much as the Movie rolls and turns its bridge.
     */
    static double[][] lean(double[] right, double[] up, double[] ahead, double t, double sway) {
        if (sway <= 0) {
            return new double[][] {right, up, ahead};
        }
        double roll = -0.8 * WarpMotion.sway(t, true)[3] * sway;
        org.joml.Quaterniond q = new org.joml.Quaterniond()
                .rotateAxis(WarpMotion.wob(t * 0.4, 3) * 0.03 * sway, up[0], up[1], up[2])
                .rotateAxis(WarpMotion.wob(t * 0.35, 6) * 0.02 * sway, right[0], right[1], right[2])
                .rotateAxis(roll, ahead[0], ahead[1], ahead[2]);
        double[][] out = new double[3][];
        double[][] in = {right, up, ahead};
        for (int a = 0; a < 3; a++) {
            org.joml.Vector3d v = q.transform(new org.joml.Vector3d(in[a][0], in[a][1], in[a][2]));
            out[a] = new double[] {v.x, v.y, v.z};
        }
        return out;
    }
}
