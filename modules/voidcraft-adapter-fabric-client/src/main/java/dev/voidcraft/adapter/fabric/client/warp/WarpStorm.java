package dev.voidcraft.adapter.fabric.client.warp;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.VertexBuffer;
import dev.voidcraft.adapter.fabric.client.bridge.AccessibilityHolder;
import dev.voidcraft.client.warp.RiptideMotion;
import dev.voidcraft.client.warp.TranswarpMotion;
import dev.voidcraft.client.warp.TurbulenceMotion;
import dev.voidcraft.client.warp.WarpMotion;
import dev.voidcraft.client.warp.WarpShots;
import net.minecraft.client.renderer.ShaderInstance;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;

/**
 * Turbulence as it looks, in each warp ({@link TurbulenceMotion} has its nine seconds): an ion storm across her lane in
 * the ordinary warp, a tunnel that buckles and cracks in transwarp, rapids in Riptide. Each of its skies is the calm
 * one while there is no storm in it, so the one takes the other's place without a jump. Three blows land on her bubble,
 * throw her about, and light her and the sparks they strike off it.
 */
final class WarpStorm {

    private static final float[] ION = {0.6f, 0.8f, 1f};
    private static final float[] SHARD = {1f, 0.6f, 0.9f};
    private static final float[] SPRAY = {0.7f, 0.92f, 1f};
    private static final int SPARKS = 90;
    /** The length of the ship the look was made with, metres. */
    private static final double MADE_FOR = 60;

    private WarpStorm() {
    }

    /** @return the turbulence now, {@link TurbulenceMotion.Frame#NONE} outside it */
    static TurbulenceMotion.Frame frame(long now) {
        return WarpClient.visuals().turbulence(now, AccessibilityHolder.get().motionReduced());
    }

    static boolean on(long now) {
        return frame(now) != TurbulenceMotion.Frame.NONE;
    }

    /** How bright the blows may be. */
    private static double bright() {
        return AccessibilityHolder.get().flashReduced() ? 0.3 : 1;
    }

    /** @return the light of the blows on the whole picture, 0 to about 0.3 */
    static double glare(long now) {
        return frame(now).flash() * 0.22 * bright();
    }

    /** @return how much wider the view is as she breaks out of it, degrees */
    static double rush(long now) {
        return AccessibilityHolder.get().motionReduced() ? 0 : 10 * frame(now).clear();
    }

    // ---------------------------------------------------------------------------------------------------------------
    // How she is thrown

    static WarpMotion.Pose thrown(WarpMotion.Pose p, long now) {
        TurbulenceMotion.Frame f = frame(now);
        return f == TurbulenceMotion.Frame.NONE ? p : new WarpMotion.Pose(p.along() + f.along(), p.right() + f.right(),
                p.up() + f.up(), p.stretch(), p.visible(), p.bubble(), p.reveal(), p.swell(),
                p.engines() + f.clear());
    }

    static TranswarpMotion.Pose thrown(TranswarpMotion.Pose p, long now) {
        TurbulenceMotion.Frame f = frame(now);
        return f == TurbulenceMotion.Frame.NONE ? p : new TranswarpMotion.Pose(p.along() + f.along(),
                p.right() + f.right(), p.up() + f.up(), p.stretch(), p.visible(), p.roll() + f.roll(), p.pull(),
                p.engines() + f.clear());
    }

    static RiptideMotion.Pose thrown(RiptideMotion.Pose p, long now) {
        TurbulenceMotion.Frame f = frame(now);
        return f == TurbulenceMotion.Frame.NONE ? p : new RiptideMotion.Pose(p.along() + f.along(),
                p.right() + f.right(), p.up() + f.up(), p.stretch(), p.visible(), p.roll() + f.roll(), p.light(),
                p.reveal(), p.engines() + f.clear());
    }

    /** The Warp camera is shaken with her: moves its eye and what it looks at, metres on her axes. */
    static void shake(WarpShots.Shot shot, double la, long now) {
        TurbulenceMotion.Frame f = frame(now);
        if (f == TurbulenceMotion.Frame.NONE || AccessibilityHolder.get().motionReduced()) {
            return;
        }
        double t = now / 1e9;
        double k = (f.strain() * 0.16 + f.flash() * 0.9) * la / MADE_FOR;
        shot.eye()[0] += WarpMotion.jolt(t, 2) * k;
        shot.eye()[1] += WarpMotion.jolt(t, 5) * k;
        shot.at()[0] += WarpMotion.jolt(t, 8) * k * 1.6;
        shot.at()[1] += WarpMotion.jolt(t, 9) * k * 1.6;
    }

    /**
     * Her crew's view of warp space as she is thrown: it heels over and swings the other way.
     *
     * @param axes her right, up and ahead, as the sky has them
     * @return the same, turned
     */
    static double[][] lean(double[][] axes, long now) {
        TurbulenceMotion.Frame f = frame(now);
        if (f == TurbulenceMotion.Frame.NONE || WarpCamera.on()
                && !dev.voidcraft.adapter.fabric.client.render.RenderPass.secondary()) {
            return WarpBreach.lean(axes, now);
        }
        org.joml.Quaterniond q = new org.joml.Quaterniond()
                .rotateAxis(f.yaw(), axes[1][0], axes[1][1], axes[1][2])
                .rotateAxis(f.pitch(), axes[0][0], axes[0][1], axes[0][2])
                .rotateAxis(-0.55 * f.roll(), axes[2][0], axes[2][1], axes[2][2]);
        double[][] out = new double[3][];
        for (int a = 0; a < 3; a++) {
            org.joml.Vector3d v = q.transform(new org.joml.Vector3d(axes[a][0], axes[a][1], axes[a][2]));
            out[a] = new double[] {v.x, v.y, v.z};
        }
        return WarpBreach.lean(out, now);
    }

    /** How far the lane is bent from her, across and up. */
    private static double[] bend(TurbulenceMotion.Frame f, long now) {
        double t = now / 1e9;
        double loose = AccessibilityHolder.get().motionReduced() ? 0 : f.storm();
        return new double[] {-f.right() * 1.6 + loose * 0.16 * WarpMotion.wob(t * 1.5, 4),
            -f.up() * 1.6 + loose * 0.14 * WarpMotion.wob(t * 1.4, 7)};
    }

    private static void storm(ShaderInstance shader, double storm, double front, double flash, double clear) {
        shader.safeGetUniform("Storm").set((float) storm);
        shader.safeGetUniform("Front").set((float) front);
        if (!Double.isNaN(flash)) {
            shader.safeGetUniform("Flash").set((float) (flash * bright()));
        }
        shader.safeGetUniform("Clear").set((float) clear);
    }

    // ---------------------------------------------------------------------------------------------------------------
    // The skies

    /**
     * Warp space with the ion storm in it. The sky's right is her left ({@link MovieSky}), so the bend goes the other
     * way across.
     *
     * @param ion whether the storm itself is in it, or only the light of the blows (in Riptide, behind the water)
     * @return whether it was drawn
     */
    static boolean sky(Matrix4f pose, double[][] axes, double seconds, double alpha, boolean ion, long now) {
        ShaderInstance shader = WarpShaders.storm;
        TurbulenceMotion.Frame f = frame(now);
        if (shader == null || f == TurbulenceMotion.Frame.NONE) {
            return false;
        }
        double[] bend = bend(f, now);
        return all(shader, pose, axes, seconds, alpha, () -> {
            storm(shader, ion ? f.storm() : 0, ion ? f.front() : 2, ion ? f.flash() : f.flash() * 0.3, f.clear());
            shader.safeGetUniform("Bend").set((float) -bend[0], (float) bend[1]);
            WarpGpu.declareBlend();
            RenderSystem.enableBlend();
            RenderSystem.defaultBlendFunc();
        });
    }

    /** The transwarp tunnel as it buckles; the arguments are {@link WarpGpu#tunnel}'s. */
    static boolean tunnel(Matrix4f pose, double[][] axes, double[] eye, double seconds, double end, double alpha,
            long now) {
        ShaderInstance shader = WarpShaders.buckled;
        TurbulenceMotion.Frame f = frame(now);
        if (shader == null || f == TurbulenceMotion.Frame.NONE) {
            return false;
        }
        double[] bend = bend(f, now);
        return all(shader, pose, axes, seconds, alpha, () -> {
            storm(shader, f.storm(), f.front(), f.flash(), f.clear());
            WarpGpu.vector(shader, "Eye", eye);
            shader.safeGetUniform("Winding").set((float) (Math.sin(seconds * 0.37) + bend[0] * 2),
                    (float) (Math.cos(seconds * 0.29) * 0.7 + bend[1] * 2));
            shader.safeGetUniform("End").set((float) end);
            WarpGpu.declareBlend();
            RenderSystem.enableBlend();
            RenderSystem.defaultBlendFunc();
        });
    }

    /**
     * Riptide's rapids, over its sky: the walls of water, and the waves that break over her.
     *
     * @param eye where the camera is from the middle of the stream, across her sky's right and up, her lengths
     */
    static void rapids(Matrix4f pose, double[][] axes, double[] eye, double alpha, long now) {
        ShaderInstance shader = WarpShaders.rapids;
        TurbulenceMotion.Frame f = frame(now);
        if (shader == null || f == TurbulenceMotion.Frame.NONE) {
            return;
        }
        double next = 40;
        double broke = -1;
        double hard = 0;
        for (int i = 0; i < TurbulenceMotion.blows(); i++) {
            TurbulenceMotion.Blow blow = WarpClient.visuals().blow(i, now);
            if (blow.age() >= 0) {
                broke = blow.age();
                hard = blow.power();
            }
            if (blow.age() < 0.45 && next > 39) {
                next = -blow.age() * (blow.age() < 0 ? 10.5 : 14);
            }
        }
        double wave = next;
        double[] last = {broke, hard};
        double[] bend = bend(f, now);
        double off = Math.hypot(eye[0], eye[1]) * 0.52;
        double in = off > 0.55 ? 0.55 / off : 1;
        // Its own clock, from the first wave: it is a short one, and a float holds it finely.
        double clock = WarpClient.visuals().blow(0, now).age() + 6;
        all(shader, pose, axes, clock, alpha, () -> {
            storm(shader, f.storm(), f.front(), Double.NaN, f.clear());
            WarpGpu.vector(shader, "Eye", new double[] {eye[0] * 0.52 * in, eye[1] * 0.52 * in, 0});
            shader.safeGetUniform("Bend").set((float) -bend[0], (float) bend[1]);
            shader.safeGetUniform("Broke").set((float) last[0], (float) last[1]);
            shader.safeGetUniform("Next").set((float) wave);
            // Its colour is already multiplied by its alpha, and its shader says so; the draw applies it.
            RenderSystem.enableBlend();
        });
        RenderSystem.defaultBlendFunc();
    }

    /** One shader all round the camera. */
    private static boolean all(ShaderInstance shader, Matrix4f pose, double[][] axes, double seconds, double alpha,
            Runnable set) {
        try {
            WarpGpu.vector(shader, "Right", axes[0]);
            WarpGpu.vector(shader, "Up", axes[1]);
            WarpGpu.vector(shader, "Ahead", axes[2]);
            shader.safeGetUniform("Time").set((float) (seconds % 1000));
            shader.safeGetUniform("Alpha").set((float) Math.min(1, alpha));
            RenderSystem.disableCull();
            RenderSystem.depthMask(false);
            set.run();
            WarpGpu.draw(WarpGpu.ball(), new Matrix4f(pose).scale(90), shader);
            return true;
        } catch (RuntimeException | LinkageError failure) {
            VertexBuffer.unbind();
            WarpShaders.failed(shader, failure);
            return false;
        }
    }

    // ---------------------------------------------------------------------------------------------------------------
    // Her bubble, her hull and the sparks

    /** Her bubble, struck; the arguments are {@link WarpGpu#wall}'s. @return whether it was drawn */
    static boolean wall(Matrix4f pose, double[] centre, double[][] axes, double seconds, double alpha, double inside,
            float[] colour, long now) {
        ShaderInstance shader = WarpShaders.struck;
        TurbulenceMotion.Frame f = frame(now);
        if (shader == null || f == TurbulenceMotion.Frame.NONE) {
            return false;
        }
        try {
            WarpGpu.vector(shader, "Center", centre);
            WarpGpu.vector(shader, "AxisX", axes[0]);
            WarpGpu.vector(shader, "AxisY", axes[1]);
            WarpGpu.vector(shader, "AxisZ", axes[2]);
            shader.safeGetUniform("Time").set((float) (seconds % 1000));
            shader.safeGetUniform("Alpha").set((float) alpha);
            shader.safeGetUniform("Inside").set((float) inside);
            shader.safeGetUniform("Col").set(colour[0], colour[1], colour[2]);
            shader.safeGetUniform("Storm").set((float) (f.storm() * (0.4 + 0.6 * bright())));
            float[] power = new float[3];
            for (int i = 0; i < 3; i++) {
                TurbulenceMotion.Blow blow = WarpClient.visuals().blow(i, now);
                double x = Math.sin(blow.side()) * 0.8;
                double y = Math.cos(blow.side()) * 0.8;
                shader.safeGetUniform("Blow" + i).set((float) x, (float) y, 0.6f, (float) blow.age());
                power[i] = (float) (blow.power() * bright());
            }
            shader.safeGetUniform("Power").set(power[0], power[1], power[2]);
            WarpGpu.additive();
            WarpGpu.draw(WarpGpu.ball(), pose, shader);
            return true;
        } catch (RuntimeException | LinkageError failure) {
            VertexBuffer.unbind();
            WarpShaders.failed(shader, failure);
            return false;
        } finally {
            WarpGpu.unclamp();
        }
    }

    /** Where a blow lands on her bubble, metres on her axes from her middle. */
    private static double[] struck(WarpHull h, TurbulenceMotion.Blow blow) {
        double[] r = new double[3];
        double[][] axes = h.bubbleAxes(1, 1);
        for (int a = 0; a < 3; a++) {
            r[a] = Math.sqrt(axes[a][0] * axes[a][0] + axes[a][1] * axes[a][1] + axes[a][2] * axes[a][2]);
        }
        return new double[] {Math.sin(blow.side()) * r[0] * 0.87, Math.cos(blow.side()) * r[1] * 0.85, r[2] * 0.46};
    }

    /** The light a blow throws on her hull. @return the light as it was while nothing strikes her */
    static WarpLight.HullLight lit(WarpLight.HullLight still, WarpHull h, float[] colour, long now) {
        WarpLight.HullLight calm = WarpBreach.lit(still, h, now);
        TurbulenceMotion.Blow last = null;
        for (int i = 0; i < TurbulenceMotion.blows(); i++) {
            TurbulenceMotion.Blow blow = WarpClient.visuals().blow(i, now);
            last = blow.age() >= 0 ? blow : last;
        }
        if (last == null || last.age() > 1.2 || !on(now)) {
            return calm;
        }
        float k = (float) (3.2 * last.power() * Math.exp(-last.age() * 5.5) * bright());
        return new WarpLight.HullLight(calm.amount(), calm.key(), calm.side(), calm.rim(), struck(h, last),
                new float[] {colour[0] * k, colour[1] * k, colour[2] * k});
    }

    static float[] ion() {
        return ION.clone();
    }

    static float[] shard() {
        return SHARD.clone();
    }

    static float[] spray() {
        return SPRAY.clone();
    }

    /**
     * The flash where each blow lands, and the sparks it strikes off, carried back past her.
     *
     * @param o where she is drawn from her place, metres on her axes
     * @param aboard whether it is seen from aboard: the sparks only
     */
    static void sparks(WarpGpu.Lights lights, WarpHull h, Vec3 camera, double[] o, boolean aboard, float[] colour,
            long now) {
        if (!on(now) || WarpMates.drawing()) {
            // The others are struck with her; the sparks are kept to the ship they watch.
            return;
        }
        double la = h.length();
        for (int i = 0; i < TurbulenceMotion.blows(); i++) {
            TurbulenceMotion.Blow blow = WarpClient.visuals().blow(i, now);
            double age = blow.age();
            if (age < 0 || age > 1.6) {
                continue;
            }
            double[] at = struck(h, blow);
            for (int a = 0; a < 3; a++) {
                at[a] += o[a];
            }
            if (!aboard) {
                lights.dot(h.at(camera, at[0], at[1], at[2]), la * (0.5 + 1.4 * (1 - Math.exp(-age * 9))), colour,
                        Math.min(1, Math.exp(-age * 7) * blow.power() * bright()));
            }
            double out = la * 1.25 * (1 - Math.exp(-age * 3)) * blow.power();
            for (int j = 0; j < SPARKS; j++) {
                int n = j + i * 100;
                double left = 1 - age / (0.5 + 1.1 * chance(n, 3));
                if (left <= 0) {
                    continue;
                }
                double x = at[0] + (chance(n, 0) - 0.5 + Math.sin(blow.side()) * 0.5) * out;
                double y = at[1] + (chance(n, 1) - 0.5 + Math.cos(blow.side()) * 0.5) * out;
                double z = at[2] - (1.6 * chance(n, 2) + 0.2) * out;
                lights.dot(h.at(camera, x, y, z), (0.35 + chance(j, 4) * 0.9) * (0.4 + left) * la / MADE_FOR, colour,
                        left);
            }
        }
    }

    private static double chance(int i, int k) {
        double z = Math.sin(i * 91.7 + (k + 1) * 37.3) * 43758.5453;
        return z - Math.floor(z);
    }
}
