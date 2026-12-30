package dev.voidcraft.adapter.fabric.client.warp;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.PoseStack;
import dev.voidcraft.adapter.fabric.client.bridge.AccessibilityHolder;
import dev.voidcraft.adapter.fabric.client.render.RenderPass;
import dev.voidcraft.client.warp.TranswarpMotion;
import dev.voidcraft.client.warp.WarpMotion;
import dev.voidcraft.client.warp.WarpVisuals;
import dev.voidcraft.model.warp.Warp;
import java.util.Optional;
import net.minecraft.client.Minecraft;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.joml.Quaternionf;
import org.lwjgl.opengl.GL11;

/**
 * Her crew's sky in the bridge demo Movie's transwarp, in {@code voidcraft:space}'s sky pass, so that every window and
 * the forward viewscreen show it: space cracking into blocks ahead and torn open, the blocks dragged down the hole and
 * she after them; the tunnel; and the way out, with the blocks it is made of thrown out ahead of her. The holes are
 * where the Movie's bridge has them, so it is her own motion ({@link TranswarpMotion}) that brings them on.
 *
 * <p>As she twists in, and rolls out, her room stays still about her crew and all of the sky turns instead
 * ({@link #turn}).
 */
final class TranswarpSky {

    static final float[] MAGENTA = {1f, 0.28f, 0.85f};
    static final float[] HALO = {0.34f, 0.10f, 0.32f};
    static final float[] BURST = {1f, 0.7f, 0.97f};
    /** How hot the middle of the soft light round a hole is, 1 the lights' own. */
    static final double SOFT = 0.2;

    private static final long ZERO = System.nanoTime();

    private TranswarpSky() {
    }

    /** @return the shaders' clock, near zero as they hold it in a float; it crawls when motion is reduced */
    static double seconds(long now, boolean calm) {
        return (now - ZERO) / 1e9 * (calm ? 0.3 : 1);
    }

    /** @return whether transwarp has its shaders; without them the simple look stands in */
    static boolean ready() {
        return WarpShaders.tunnel != null && WarpShaders.hole != null && WarpShaders.blocks != null;
    }

    /** @return whether the player's own ship is on a transwarp now */
    static boolean on(long now) {
        WarpVisuals v = WarpClient.visuals();
        return v.way() == Warp.Kind.TRANSWARP && v.underWay(now);
    }

    /** @return how she is moving now, as her crew feel it */
    static TranswarpMotion.Pose pose(long now) {
        WarpVisuals v = WarpClient.visuals();
        boolean calm = AccessibilityHolder.get().motionReduced();
        double t = now / 1e9;
        double sway = WarpLook.sway();
        double k = v.snapClock(now);
        if (v.warpSpace(now) > 0) {
            return WarpStorm.thrown(TranswarpMotion.underWay(t, sway, calm), now);
        }
        double q = v.catchClock(now);
        return q >= 0 ? TranswarpMotion.arrival(q, t, sway, calm)
                : TranswarpMotion.departure(Double.isNaN(k) ? -TranswarpMotion.SPIN_UP_SECONDS : k, t, sway, calm);
    }

    /**
     * Turns the whole sky as she rolls and wanders, for those aboard her.
     *
     * @param poses the sky pass's poses, before anything is drawn with them
     */
    static void turn(PoseStack poses) {
        long now = System.nanoTime();
        if (!on(now) || !ready() || WarpCamera.on() && !RenderPass.secondary()
                || AccessibilityHolder.get().motionReduced()) {
            return;
        }
        double[] bow = WarpClient.aboardHeading().orElse(null);
        if (bow == null) {
            return;
        }
        WarpVisuals v = WarpClient.visuals();
        double t = now / 1e9;
        double amount = v.swayAmount(now) * WarpLook.sway();
        double roll = TranswarpMotion.bridgeRoll(pose(now), v.warpSpace(now) > 0);
        poses.mulPose(new Quaternionf().rotateAxis((float) (WarpMotion.wob(t * 0.4, 3) * 0.03 * amount), 0, 1, 0)
                .rotateAxis((float) (WarpMotion.wob(t * 0.35, 6) * 0.02 * amount), (float) -bow[1], 0, (float) bow[0])
                .rotateAxis((float) -roll, (float) bow[0], 0, (float) bow[1]));
    }

    /**
     * @param pose the sky pass's pose
     * @param travel her heading, level (x, z)
     * @param space how much of the sky is the tunnel
     * @param camera the camera this pass draws from
     * @param outside whether it is the Warp camera, out in the tunnel with her: the holes are then drawn in the world
     * @return whether it was drawn; false when the shaders are not loaded
     */
    static boolean draw(Matrix4f pose, double[] travel, double space, Vec3 camera, boolean outside) {
        if (!ready()) {
            return false;
        }
        boolean[] drew = new boolean[1];
        MovieSky.closer(() -> drew[0] = paint(pose, travel, space, camera, outside));
        return drew[0];
    }

    private static boolean paint(Matrix4f pose, double[] travel, double space, Vec3 camera, boolean outside) {
        long now = System.nanoTime();
        WarpVisuals v = WarpClient.visuals();
        boolean calm = AccessibilityHolder.get().motionReduced();
        double t = seconds(now, calm);
        Minecraft client = Minecraft.getInstance();
        Optional<WarpHull> hull = client.player == null ? Optional.empty()
                : WarpHold.aboard(client.player).flatMap(id -> WarpHull.of(client.level, id, false));
        WarpHull h = hull.orElseGet(() -> new WarpHull(new double[] {camera.x, camera.y, camera.z},
                new double[] {travel[1], 0, -travel[0]}, new double[] {0, 1, 0}, new double[] {travel[0], 0, travel[1]},
                new double[] {20, 12, 60}));
        // Where the group is, is measured from where she really is, as the camera measures it.
        WarpHull rest = client.player == null ? h : WarpHold.aboard(client.player)
                .flatMap(id -> WarpHull.of(client.level, id, true)).orElse(h);
        double la = h.length();
        TranswarpMotion.Pose p = pose(now);
        try {
            if (space > 0 && outside && WarpBreach.outside(now)) {
                // Two tunnels seen from outside them: what lies round those is the ordinary warp's space.
                double[][] lean = WarpStorm.lean(MovieSky.lean(new double[] {-travel[1], 0, travel[0]},
                        new double[] {0, 1, 0}, new double[] {travel[0], 0, travel[1]}, now / 1e9,
                        calm ? 0 : WarpLook.sway()), now);
                return WarpStorm.sky(pose, lean, t, space, false, now)
                        || WarpGpu.sky(pose, lean[0], lean[1], lean[2], t, space);
            }
            if (space > 0) {
                dev.voidcraft.client.warp.WarpShots.Flock f = WarpMates.flock(rest, now);
                double wide = f.tunnel();
                // A group flies in one tunnel, wide enough for all of it; she is where in it her place is.
                double[] eye = outside ? inTunnel(h, camera, f)
                        : new double[] {(p.right() * la - f.centre()[0]) / wide, (p.up() * la - f.centre()[1]) / wide,
                            p.along() * la / wide};
                double end = TranswarpMotion.endLight(v.secondsToDropOut(now));
                return WarpBreachLook.tunnel(pose, h, p, f, camera, outside, t, end, space, now)
                        || WarpStorm.tunnel(pose, new double[][] {h.right(), h.up(), h.bow()}, eye, t, end, space, now)
                        || WarpGpu.tunnel(pose, h.right(), h.up(), h.bow(), eye, t, end, space);
            }
            if (outside) {
                return true;
            }
            double k = v.snapClock(now);
            double q = v.catchClock(now);
            boolean in = !(q >= 0);
            if (in && Double.isNaN(k)) {
                return true;
            }
            double[] at = MovieSky.off(h, new double[] {-p.right(), -p.up(), TranswarpMotion.fromBridge(
                    in ? TranswarpMotion.HOLE_AHEAD : TranswarpMotion.HOLE_BEHIND, p)}, la);
            WarpGpu.Lights lights = new WarpGpu.Lights();
            boolean solid = hole(pose, lights, h, at, la, in ? k : q, in, t, 1);
            lights.draw(pose);
            if (solid) {
                // The blocks hid each other by their depth; her hull and all the world are still to be drawn over them.
                RenderSystem.depthMask(true);
                RenderSystem.clear(GL11.GL_DEPTH_BUFFER_BIT, Minecraft.ON_OSX);
            }
            return true;
        } finally {
            RenderSystem.enableBlend();
            RenderSystem.defaultBlendFunc();
            RenderSystem.depthMask(false);
        }
    }

    /** Where the Warp camera is in the tunnel, in its radii, never outside its wall. */
    static double[] inTunnel(WarpHull h, Vec3 camera, dev.voidcraft.client.warp.WarpShots.Flock f) {
        double[] middle = h.at(camera, f.centre()[0], f.centre()[1], f.centre()[2]);
        double[][] axes = {h.right(), h.up(), h.bow()};
        double[] eye = new double[3];
        for (int a = 0; a < 3; a++) {
            eye[a] = -(middle[0] * axes[a][0] + middle[1] * axes[a][1] + middle[2] * axes[a][2])
                    / f.tunnel();
        }
        double off = Math.hypot(eye[0], eye[1]);
        if (off > 0.86) {
            eye[0] *= 0.86 / off;
            eye[1] *= 0.86 / off;
        }
        return eye;
    }

    /**
     * One hole with its blocks and its light: the same from her bridge and from outside.
     *
     * @param pose the pose
     * @param lights where its soft lights are gathered
     * @param h the hull whose axes it lies on
     * @param at its middle, camera-relative
     * @param la one of her lengths, metres
     * @param clock seconds from the jump (the way in) or the drop-out (the way out)
     * @param in whether it is the way in
     * @param t the shaders' clock
     * @param bright how bright its burst may be: less with reduced flash
     * @return whether any blocks were drawn, which write their depth
     */
    static boolean hole(Matrix4f pose, WarpGpu.Lights lights, WarpHull h, double[] at, double la, double clock,
            boolean in, double t, double bright) {
        double size = la * TranswarpMotion.HOLE_RADIUS;
        double radius = size / 1.05;
        TranswarpMotion.Hole hole = in ? TranswarpMotion.wayIn(clock) : TranswarpMotion.wayOut(clock);
        if (hole.seen()) {
            WarpGpu.hole(pose, at, h.right(), h.up(), h.bow(), size, in ? 1 : -1, t, hole);
        }
        boolean solid = false;
        TranswarpMotion.Run moving = in ? TranswarpMotion.draggedIn(clock) : TranswarpMotion.blownOut(clock);
        if (moving != null) {
            WarpGpu.blocks(pose, at, h.right(), h.up(), h.bow(), size, moving, in ? hole.open() : 1.05);
            solid = true;
        }
        TranswarpMotion.Run back = TranswarpMotion.backInPlace(clock, in);
        if (back != null) {
            // They come from the side she is not on.
            double way = in ? 1 : -1;
            WarpGpu.blocks(pose, at, scaled(h.right(), way), h.up(), scaled(h.bow(), way), size, back, 1);
            solid = true;
        }
        lights.dot(at, radius * 1.5 * hole.open(), HALO, 1, SOFT);
        lights.dot(at, radius * 0.5 * TranswarpMotion.burst(clock, in), BURST, bright);
        return solid;
    }

    private static double[] scaled(double[] v, double k) {
        return new double[] {v[0] * k, v[1] * k, v[2] * k};
    }
}
