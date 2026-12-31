package dev.voidcraft.adapter.fabric.client.warp;

import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.pipeline.TextureTarget;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.BufferUploader;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.Tesselator;
import com.mojang.blaze3d.vertex.VertexFormat;
import dev.voidcraft.adapter.fabric.client.render.RenderPass;
import dev.voidcraft.adapter.fabric.client.ship.ClientShips;
import dev.voidcraft.adapter.fabric.client.space.SpaceVisualSettings;
import dev.voidcraft.client.warp.RiptideMotion;
import dev.voidcraft.client.warp.WarpMotion;
import dev.voidcraft.client.warp.WarpVisuals;
import net.fabricmc.fabric.api.client.rendering.v1.WorldRenderContext;
import net.minecraft.client.GraphicsStatus;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.ShaderInstance;
import org.joml.Matrix4f;
import org.joml.Vector4f;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL30;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The warp's two passes over the finished picture, both the bridge demo Movie's: the light on a warping ship's hull, or
 * on the room about her crew ({@code warp_hull}), and the lens that pulls the picture at the snap and the catch
 * ({@code warp_lens}). Each reads a copy of the picture and its depth, so neither needs a normal or a light from the
 * world's own renderer.
 *
 * <p>Main view only: a viewscreen's nested picture is left alone. Neither runs under a shader pack, which owns the
 * frame, and the lens not under fast graphics. A failure is logged once and the pass left out until the next reload.
 * Render thread only.
 */
public final class WarpLight {

    private static final Logger LOGGER = LoggerFactory.getLogger("voidcraft/warp-light");
    /** The Movie's ship length, which its light's distances are measured in. */
    private static final double MOVIE_LENGTH = 48;

    private static RenderTarget copy;
    /**
     * The strongest pull asked for this frame: x, y across the picture, and how hard; then how far round it the tiles
     * reach and their clock, when it breaks the picture into tiles instead (transwarp), or no more.
     */
    private static float[] bend;
    /** How dark the corners are this frame, 1 the Movie's. */
    private static double corners;
    /** How much of the whole picture's glow a warp seen from outside asks for. */
    private static double glow;
    /** The sky as it was before any hull was drawn, for the part of a hull that has gone through a hole. */
    private static RenderTarget bare;
    private static boolean kept;
    private static WarpHull aboard;
    /** This frame's viewscreens, each two opposite corners in the view's space, the biggest first; two at most. */
    private static final java.util.List<org.joml.Vector3f[]> SCREENS = new java.util.ArrayList<>();
    /** A viewscreen's picture, copied to be pulled. */
    private static RenderTarget screen;
    /**
     * The hull this frame's warp light is on, so that the sunlight leaves her alone; null when none. Of several it is
     * the nearest, the one that fills most of the picture: the sunlight pass can leave out one.
     */
    private static Lit lit;

    /** A hull lit by the warp: her box, camera-relative, and how much of her light is the warp's. */
    record Lit(double[] centre, WarpHull hull, double stretch, double amount) {
    }

    /**
     * One hull's light.
     *
     * @param amount how much of her light is the warp's, 0 to 1
     * @param key the light over her shoulder
     * @param side the light running along her
     * @param rim her edge's colour
     * @param shockAt where the flash is, metres right, up and ahead of her
     * @param shock the flash's colour and strength
     */
    record HullLight(double amount, float[] key, float[] side, float[] rim, double[] shockAt, float[] shock) {
    }

    /** The Movie's light in open space, and under warp. */
    static final float[] KEY_SPACE = {0.95f, 0.88f, 0.78f};
    static final float[] SIDE_SPACE = {0.015f, 0.02f, 0.03f};
    static final float[] KEY_WARP = {0.30f, 0.374f, 0.468f};
    static final float[] SIDE_WARP = {0.2f, 0.5f, 1f};
    static final float[] RIM = {0.85f, 0.4f, 0.1f};
    static final float[] NO_LIGHT = {0, 0, 0};

    private WarpLight() {
    }

    /** @return whether the picture passes can run: their shaders are loaded and no shader pack owns the frame */
    static boolean ready() {
        return WarpShaders.hull != null && WarpShaders.lens != null && !SpaceVisualSettings.shaderPackActive();
    }

    /** The first thing a frame does: nothing is pulled, darkened or lit yet. */
    static void begin() {
        WarpHullModel.begin();
        bend = null;
        corners = 0;
        glow = 0;
        kept = false;
        aboard = null;
        lit = null;
        SCREENS.clear();
    }

    /**
     * A viewscreen is drawn: the warp's light on the room is not to fall on its picture.
     *
     * @param matrix the pose it is drawn with
     * @param corner one corner of its face
     * @param opposite the corner opposite
     */
    public static void screenAt(Matrix4f matrix, float[] corner, float[] opposite) {
        if (RenderPass.secondary() || !WarpClient.visuals().underWay(WarpFrame.now())) {
            return;
        }
        SCREENS.add(new org.joml.Vector3f[] {matrix.transformPosition(corner[0], corner[1], corner[2],
                new org.joml.Vector3f()),
                matrix.transformPosition(opposite[0], opposite[1], opposite[2], new org.joml.Vector3f())});
        SCREENS.sort(java.util.Comparator.comparingDouble(s -> -s[0].distanceSquared(s[1])));
        if (SCREENS.size() > 2) {
            SCREENS.remove(2);
        }
    }

    /**
     * How near the view begins. From the Warp camera nothing is close, and she may be a thousand metres off: begun a
     * few metres out, the depth buffer tells her plates apart there, where from the eye it is a metre and more a step.
     *
     * @param own where the view would begin, metres
     * @return where it begins
     */
    public static float near(float own) {
        if (!WarpCamera.on() || RenderPass.secondary()) {
            return own;
        }
        return WarpCamera.watched().map(hull -> (float) Math.max(own, Math.min(4, hull.length() * 0.008))).orElse(own);
    }

    /** Tells the room's light where the viewscreens are, in her own frame, as boxes a little thicker than they are. */
    private static void screens(ShaderInstance shader, WorldRenderContext context, WarpHull hull, double[] centre) {
        Matrix4f back = new Matrix4f(context.matrixStack().last().pose()).invert();
        for (int i = 0; i < 2; i++) {
            float[] low = {1, 1, 1};
            float[] high = {-1, -1, -1};
            if (i < SCREENS.size()) {
                double[][] axes = {hull.right(), hull.up(), hull.bow()};
                org.joml.Vector3f a = back.transformPosition(SCREENS.get(i)[0], new org.joml.Vector3f());
                org.joml.Vector3f b = back.transformPosition(SCREENS.get(i)[1], new org.joml.Vector3f());
                for (int n = 0; n < 3; n++) {
                    double p = (a.x - centre[0]) * axes[n][0] + (a.y - centre[1]) * axes[n][1]
                            + (a.z - centre[2]) * axes[n][2];
                    double q = (b.x - centre[0]) * axes[n][0] + (b.y - centre[1]) * axes[n][1]
                            + (b.z - centre[2]) * axes[n][2];
                    low[n] = (float) Math.min(p, q) - 0.04f;
                    high[n] = (float) Math.max(p, q) + 0.04f;
                }
            }
            colour(shader, "ScreenLow" + i, low);
            colour(shader, "ScreenHigh" + i, high);
        }
    }

    /** @return the hull the warp is lighting this frame, or null */
    static Lit lit() {
        return lit;
    }

    /**
     * Lights a hull seen from outside.
     *
     * @param context the frame
     * @param ship the ship, null when this client has no hull of hers
     * @param hull her hull at rest
     * @param centre her middle where she is drawn, camera-relative
     * @param stretch how long she is drawn
     * @param seconds the clock
     * @param light her light
     */
    static void hull(WorldRenderContext context, Long ship, WarpHull hull, double[] centre, double stretch,
            double seconds, HullLight light) {
        hull(context, ship, hull, centre, stretch, seconds, light, Double.NaN, 0);
    }

    /**
     * As above, and glowing where a hole's plane, {@code cut} metres ahead of her middle, cuts her; NaN when none does.
     * {@code gone} is 1 when what is ahead of it has gone, -1 when what is behind it is still to come.
     */
    static void hull(WorldRenderContext context, Long ship, WarpHull hull, double[] centre, double stretch,
            double seconds, HullLight light, double cut, int gone) {
        if (light.amount() <= 0.004 || RenderPass.secondary() || !ready()
                || ship != null && ClientShips.engine().hides(ship)) {
            return;
        }
        ShaderInstance shader = WarpShaders.hull;
        box(shader, context, hull, centre, stretch);
        light(shader, hull, seconds, light, cut);
        shader.safeGetUniform("Amount").set((float) Math.min(1, light.amount()));
        shader.safeGetUniform("Dark").set(unlit());
        shader.safeGetUniform("Room").set(0f);
        if (picture(shader, true)) {
            keep(new Lit(centre, hull, stretch, light.amount()));
            // Her own faces over it, once they are ready: what a picture's depth cannot say of her from far off.
            WarpHullModel.draw(context, ship, model -> {
                colour(model, "Center", new float[] {(float) centre[0], (float) centre[1], (float) centre[2]});
                axis(model, "AxisX", hull.right());
                axis(model, "AxisY", hull.up());
                axis(model, "AxisZ", hull.bow());
                light(model, hull, seconds, light, cut);
                model.safeGetUniform("Gone").set(Double.isNaN(cut) ? 0f : (float) gone);
            }, light.amount());
        }
    }

    /**
     * Lights the room about her crew: the windows' light, falling off with distance from them.
     *
     * @param context the frame
     * @param hull her hull
     * @param centre her middle, camera-relative
     * @param window where the light comes from, metres right, up and ahead of her middle
     * @param amount how much of it there is, 0 to 1
     * @param tint what the room's own lamps are tinted to
     * @param sky the light of the sky outside
     * @param flash the flash of the snap or the catch
     */
    static void room(WorldRenderContext context, WarpHull hull, double[] centre, double[] window, double amount,
            float[] tint, float[] sky, float[] flash) {
        if (amount <= 0.004 || RenderPass.secondary() || !ready()) {
            return;
        }
        ShaderInstance shader = WarpShaders.hull;
        box(shader, context, hull, centre, 1);
        shader.safeGetUniform("Amount").set((float) Math.min(1, amount));
        colour(shader, "Key", tint);
        shader.safeGetUniform("ShockAt").set((float) window[0], (float) window[1], (float) window[2]);
        colour(shader, "Sky", sky);
        colour(shader, "Flash", flash);
        shader.safeGetUniform("Room").set(1f);
        screens(shader, context, hull, centre);
        if (picture(shader, true)) {
            keep(new Lit(centre, hull, 1, amount));
        }
    }

    /**
     * Draws and lights a ship of a break-in that the engine does not hold yet, from the blocks the server sent of her.
     *
     * @param context the frame
     * @param id the ship
     * @param centre her middle, world
     * @param axes her right, up and bow, world, as long as she is drawn
     * @param size her own size, metres
     * @param light the light on her, its flash in her own metres
     * @return whether she was drawn: false while she is not ready
     */
    static boolean guest(WorldRenderContext context, long id, double[] centre, double[][] axes, double[] size,
            HullLight light) {
        if (RenderPass.secondary() || !ready()) {
            return false;
        }
        WarpHull hull = WarpGuest.hull(centre, axes, size);
        HullLight on = WarpGuest.light(light, axes);
        double[] at = hull.at(context.camera().getPosition(), 0, 0, 0);
        copyDepth();
        boolean drawn = WarpHullModel.guest(context, id, centre, axes, model -> {
            colour(model, "Center", new float[] {(float) at[0], (float) at[1], (float) at[2]});
            axis(model, "AxisX", hull.right());
            axis(model, "AxisY", hull.up());
            axis(model, "AxisZ", hull.bow());
            light(model, hull, WarpFrame.now() / 1e9, on, Double.NaN);
            model.safeGetUniform("Gone").set(0f);
        });
        if (drawn) {
            keep(new Lit(at, hull, WarpGuest.stretch(axes), on.amount()));
        }
        return drawn;
    }

    /** Takes the picture's depth as it is now: what may stand in front of a ship laid over it. */
    private static void copyDepth() {
        RenderTarget main = Minecraft.getInstance().getMainRenderTarget();
        RenderTarget to = sizedCopy();
        GL30.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, main.frameBufferId);
        GL30.glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, to.frameBufferId);
        GL30.glBlitFramebuffer(0, 0, to.width, to.height, 0, 0, to.width, to.height, GL11.GL_DEPTH_BUFFER_BIT,
                GL11.GL_NEAREST);
        main.bindWrite(true);
    }

    /** The warp's light, the same on the picture of her and on her own faces. */
    private static void light(ShaderInstance shader, WarpHull hull, double seconds, HullLight light, double cut) {
        shader.safeGetUniform("Unit").set((float) (MOVIE_LENGTH / hull.length()));
        shader.safeGetUniform("Time").set((float) (seconds % 1000));
        colour(shader, "Key", light.key());
        colour(shader, "Side", light.side());
        colour(shader, "Rim", light.rim());
        shader.safeGetUniform("ShockAt").set((float) light.shockAt()[0], (float) light.shockAt()[1],
                (float) light.shockAt()[2]);
        colour(shader, "Shock", light.shock());
        shader.safeGetUniform("Cut").set(Double.isNaN(cut) ? 0f : (float) cut, Double.isNaN(cut) ? 0f : 1f);
    }

    /** @return the depth of the picture as it was when it was last lit */
    static int depthCopy() {
        return copy.getDepthTextureId();
    }

    private static void keep(Lit one) {
        if (lit == null || far(one.centre()) < far(lit.centre())) {
            lit = one;
        }
    }

    private static double far(double[] at) {
        return at[0] * at[0] + at[1] * at[1] + at[2] * at[2];
    }

    /**
     * Asks for the Movie's pull toward a point: before the snap the picture is drawn in to it, after it rings. Only the
     * strongest asked for in a frame is drawn, as in the Movie.
     *
     * @param context the frame
     * @param at the point, camera-relative
     * @param size its size, metres
     * @param strength how strong it is, 1 the Movie's
     * @param q seconds from the snap or the catch
     */
    static void pull(WorldRenderContext context, double[] at, double size, double strength, double q) {
        if (RenderPass.secondary()) {
            return;
        }
        double a = strength(q) * strength
                * Math.min(1, size * 5 / Math.max(1e-3, Math.sqrt(at[0] * at[0] + at[1] * at[1] + at[2] * at[2])));
        if (Math.abs(a) <= 0.004 || bend != null && Math.abs(bend[2]) >= Math.abs(a)) {
            return;
        }
        Vector4f p = clip(context).transform(new Vector4f((float) at[0], (float) at[1], (float) at[2], 1));
        double far = Math.sqrt(at[0] * at[0] + at[1] * at[1] + at[2] * at[2]);
        if (p.w < far * 0.12) {
            return;
        }
        bend = new float[] {p.x / p.w * aspect(), p.y / p.w, (float) a};
    }

    /**
     * Asks for the Movie's transwarp blow: the picture round a point broken into tiles, each thrown aside.
     *
     * @param context the frame
     * @param at the point, camera-relative
     * @param size its size, metres
     * @param thrown how far they are thrown, as {@link dev.voidcraft.client.warp.TranswarpMotion.Blow#thrown}
     * @param clock seconds since it
     */
    static void tiles(WorldRenderContext context, double[] at, double size, double thrown, double clock) {
        if (RenderPass.secondary()) {
            return;
        }
        double far = Math.sqrt(at[0] * at[0] + at[1] * at[1] + at[2] * at[2]);
        double a = thrown * Math.min(1, size * 5 / Math.max(1e-3, far));
        if (Math.abs(a) <= 0.004 || bend != null && Math.abs(bend[2]) >= Math.abs(a)) {
            return;
        }
        Vector4f p = clip(context).transform(new Vector4f((float) at[0], (float) at[1], (float) at[2], 1));
        if (p.w < far * 0.12) {
            return;
        }
        bend = new float[] {p.x / p.w * aspect(), p.y / p.w, (float) a,
            (float) (0.55 + size * context.projectionMatrix().m11() / p.w), (float) clock, 1};
    }

    /**
     * Asks for the Movie's Riptide blow: a ring of ripples running out over the picture from where the water is broken.
     *
     * @param context the frame
     * @param at the point, camera-relative
     * @param la one of her lengths, metres
     * @param strength how strong, 1 the Movie's
     * @param clock seconds since it
     */
    static void ripple(WorldRenderContext context, double[] at, double la, double strength, double clock) {
        if (RenderPass.secondary()) {
            return;
        }
        double far = Math.sqrt(at[0] * at[0] + at[1] * at[1] + at[2] * at[2]);
        double a = strength * RiptideMotion.ripple(clock) * Math.min(1, la * 8 / Math.max(1e-3, far));
        if (Math.abs(a) <= 0.004 || bend != null && Math.abs(bend[2]) >= Math.abs(a)) {
            return;
        }
        Vector4f p = clip(context).transform(new Vector4f((float) at[0], (float) at[1], (float) at[2], 1));
        if (p.w < far * 0.12) {
            return;
        }
        bend = new float[] {p.x / p.w * aspect(), p.y / p.w, (float) a,
            (float) Math.min(2.2, clock * 1.9 * la * context.projectionMatrix().m11() / p.w), (float) clock, 2};
    }

    /**
     * How much of a warp's hold on the whole picture (its corners, its glow) a ship has from where they watch: all of
     * it near her, none for one so far off that she is a light among the stars.
     *
     * @param at the ship, camera-relative
     * @param la one of her lengths, metres
     * @return 0 to 1
     */
    static double nearness(double[] at, double la) {
        double far = Math.sqrt(at[0] * at[0] + at[1] * at[1] + at[2] * at[2]);
        return 1 - dev.voidcraft.client.warp.WarpMotion.ease(14, 40, far / Math.max(1e-3, la));
    }

    /** Asks for the Movie's glow over the whole picture this frame, as her crew have it. */
    static void glow(double amount) {
        if (!RenderPass.secondary()) {
            glow = Math.max(glow, amount);
        }
    }

    /**
     * Keeps the picture as it is before anything but the sky is drawn, on a frame when a ship is part way through a
     * hole.
     */
    static void keepSky() {
        if (RenderPass.secondary() || !ready() || WarpShaders.cut == null) {
            return;
        }
        RenderTarget main = Minecraft.getInstance().getMainRenderTarget();
        if (bare == null) {
            bare = new TextureTarget(main.width, main.height, false, Minecraft.ON_OSX);
        } else if (bare.width != main.width || bare.height != main.height) {
            bare.resize(main.width, main.height, Minecraft.ON_OSX);
        }
        GL30.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, main.frameBufferId);
        GL30.glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, bare.frameBufferId);
        GL30.glBlitFramebuffer(0, 0, main.width, main.height, 0, 0, main.width, main.height, GL11.GL_COLOR_BUFFER_BIT,
                GL11.GL_NEAREST);
        main.bindWrite(true);
        kept = true;
    }

    /**
     * Ends a hull at a hole's plane: what is past it is in the tunnel and is not seen here.
     *
     * @param context the frame
     * @param hull her hull, on the axes she is drawn on
     * @param centre her middle where she is drawn, camera-relative
     * @param stretch how long she is drawn
     * @param plane where the hole is, metres ahead of her middle
     * @param side 1 when what is ahead of it has gone, -1 when what is behind it is still to come
     */
    static void cut(WorldRenderContext context, WarpHull hull, double[] centre, double stretch, double plane,
            double side) {
        ShaderInstance shader = WarpShaders.cut;
        if (!kept || shader == null || RenderPass.secondary()) {
            return;
        }
        box(shader, context, hull, centre, stretch);
        shader.safeGetUniform("Cut").set((float) plane, (float) side);
        redraw(shader, true, Minecraft.getInstance().getMainRenderTarget(), sizedCopy(), true, bare);
    }

    /** The Movie's pull over time: drawn in before the moment, ringing after it. */
    static double strength(double q) {
        if (q < 0) {
            double e = WarpMotion.ease(-1.3, 0, q);
            return -0.07 * e * e;
        }
        return 0.26 * Math.exp(-q * 3.2) * Math.cos(q * 13);
    }

    /** How far ahead of her crew's eyes the Movie's ripples spread from, her lengths. */
    static final double RIPPLE_AHEAD = 2.45;

    /** Lights other ships than her own: the corners and the whole picture's glow stay as her own warp has them. */
    static void apart(Runnable others) {
        double dark = corners;
        double bright = glow;
        try {
            others.run();
        } finally {
            corners = dark;
            glow = bright;
        }
    }

    /** Darkens the picture's corners this frame. */
    static void corners(double amount) {
        if (!RenderPass.secondary()) {
            corners = Math.max(corners, amount);
        }
    }

    /** The camera is in her: her own room is not pulled. */
    static void aboard(WarpHull hull) {
        aboard = hull;
    }

    /**
     * The Movie's pull on a viewscreen's finished picture, which the pull of the player's own view leaves alone with
     * the rest of the room: everything on it is outside.
     *
     * @param target the picture's target, whose lower left corner it fills
     * @param forward where the hull camera looks
     * @param up its up
     * @param fovDegrees its vertical field of view
     * @return whether it was drawn, and left the target bound
     */
    public static boolean screen(RenderTarget target, double[] forward, double[] up, double fovDegrees) {
        long now = WarpFrame.now();
        WarpVisuals visuals = WarpClient.visuals();
        double snap = visuals.snapClock(now);
        double caught = visuals.catchClock(now);
        double q = !Double.isNaN(caught) && caught >= 0 ? caught : snap;
        boolean tiles = TranswarpSky.on(now);
        dev.voidcraft.client.warp.TranswarpMotion.Blow blow = !tiles ? null
                : dev.voidcraft.client.warp.TranswarpMotion.blow(snap, caught, true);
        if (tiles && blow == null) {
            return false;
        }
        double[] bow = Double.isNaN(q) ? null : WarpClient.aboardHeading().orElse(null);
        if (bow == null || !ready() || dev.voidcraft.adapter.fabric.client.bridge.AccessibilityHolder.get()
                .motionReduced()
                || Minecraft.getInstance().options.graphicsMode().get() == GraphicsStatus.FAST) {
            return false;
        }
        boolean water = RiptideSky.on(now);
        double a = (tiles ? blow.thrown() : water ? RiptideMotion.ripple(q) : strength(q)) * 0.7 * WarpLook.pull();
        double ahead = bow[0] * forward[0] + bow[1] * forward[2];
        if (Math.abs(a) <= 0.004 || ahead < 0.12) {
            return false;
        }
        double[] right = {forward[1] * up[2] - forward[2] * up[1], 0, forward[0] * up[1] - forward[1] * up[0]};
        double ty = Math.tan(Math.toRadians(fovDegrees) / 2) * ahead;
        ShaderInstance shader = WarpShaders.lens;
        shader.safeGetUniform("Half").set(0f, 0f, 0f);
        shader.safeGetUniform("Aboard").set(0f);
        shader.safeGetUniform("Bend").set((float) ((bow[0] * right[0] + bow[1] * right[2]) / ty),
                (float) ((bow[0] * up[0] + bow[1] * up[2]) / ty), (float) a);
        shader.safeGetUniform("Aspect").set(target.viewWidth / (float) Math.max(1, target.viewHeight));
        shader.safeGetUniform("Corners").set(0f);
        shader.safeGetUniform("Tiles").set(tiles ? 1f : water ? 2f : 0f);
        if (water) {
            shader.safeGetUniform("Reach").set((float) Math.min(2.2, q * 1.9 / (RIPPLE_AHEAD * ty)));
            shader.safeGetUniform("Clock").set((float) q);
        }
        if (tiles) {
            shader.safeGetUniform("Reach").set((float) (0.55 + blow.size() / (Math.max(0.5, blow.along()) * ty)));
            shader.safeGetUniform("Clock").set((float) blow.clock());
        }
        if (screen == null) {
            screen = new TextureTarget(target.viewWidth, target.viewHeight, false, Minecraft.ON_OSX);
        } else if (screen.width != target.viewWidth || screen.height != target.viewHeight) {
            screen.resize(target.viewWidth, target.viewHeight, Minecraft.ON_OSX);
        }
        return redraw(shader, false, target, screen, false);
    }

    /** Draws the pull and the corners over the finished picture. The last thing the world's drawing does. */
    static void finish(WorldRenderContext context) {
        if (aboard != null && !RenderPass.secondary() && ready()) {
            // The Movie's glow is over its whole picture: what is outside spills its light into the room.
            long now = WarpFrame.now();
            WarpGpu.glowPicture(WarpClient.visuals().swayAmount(now), WarpClient.visuals().flash(now,
                    dev.voidcraft.adapter.fabric.client.bridge.AccessibilityHolder.get().flashReduced()));
        }
        if (aboard == null && glow > 0 && !RenderPass.secondary() && ready()) {
            WarpGpu.glowPicture(glow, 0);
        }
        if (bend == null && corners <= 0.004 || RenderPass.secondary() || !ready()
                || Minecraft.getInstance().options.graphicsMode().get() == GraphicsStatus.FAST) {
            return;
        }
        ShaderInstance shader = WarpShaders.lens;
        boolean inside = aboard != null;
        if (inside) {
            net.minecraft.world.phys.Vec3 camera = context.camera().getPosition();
            box(shader, context, aboard, aboard.at(camera, 0, 0, 0), 1);
        } else {
            shader.safeGetUniform("Half").set(0f, 0f, 0f);
        }
        shader.safeGetUniform("Aboard").set(inside ? 1f : 0f);
        shader.safeGetUniform("Bend").set(bend == null ? 0 : bend[0], bend == null ? 0 : bend[1],
                bend == null ? 0 : bend[2]);
        shader.safeGetUniform("Aspect").set(aspect());
        shader.safeGetUniform("Corners").set((float) Math.min(1, corners));
        boolean tiles = bend != null && bend.length > 3;
        shader.safeGetUniform("Tiles").set(tiles ? bend[5] : 0f);
        if (tiles) {
            shader.safeGetUniform("Reach").set(bend[3]);
            shader.safeGetUniform("Clock").set(bend[4]);
        }
        picture(shader, false);
    }

    // ---------------------------------------------------------------------------------------------------------------

    /**
     * How much of a block's own colour the world draws where no lamp reaches it: the darkest step of the game's own
     * light map, worked out as {@code LightTexture} does for a dimension with no sky light. The Movie lights a hull
     * from her blocks' own colours, so this is taken back out first.
     */
    private static float unlit() {
        Minecraft client = Minecraft.getInstance();
        if (client.level == null || client.player == null
                || client.player.hasEffect(net.minecraft.world.effect.MobEffects.NIGHT_VISION)) {
            return 1;
        }
        double v = client.level.effects().forceBrightLightmap() ? 0.25 : 0;
        double bright = 1 - Math.pow(1 - v, 4);
        v += (bright - v) * client.options.gamma().get();
        v += (0.75 - v) * 0.04;
        return (float) Math.max(0.2, Math.min(1, v));
    }

    private static Matrix4f clip(WorldRenderContext context) {
        return new Matrix4f(context.projectionMatrix()).mul(RenderSystem.getModelViewMatrix())
                .mul(context.matrixStack().last().pose());
    }

    private static float aspect() {
        RenderTarget main = Minecraft.getInstance().getMainRenderTarget();
        return main.width / (float) Math.max(1, main.height);
    }

    private static void box(ShaderInstance shader, WorldRenderContext context, WarpHull hull, double[] centre,
            double stretch) {
        shader.safeGetUniform("ToWorld").set(clip(context).invert());
        shader.safeGetUniform("Center").set((float) centre[0], (float) centre[1], (float) centre[2]);
        axis(shader, "AxisX", hull.right());
        axis(shader, "AxisY", hull.up());
        axis(shader, "AxisZ", hull.bow());
        // A little over her own size: her rounded edges, and what stands on them.
        shader.safeGetUniform("Half").set((float) (hull.size()[0] / 2 + 1), (float) (hull.size()[1] / 2 + 1),
                (float) ((hull.size()[2] / 2 + 1) * Math.max(1, stretch)));
    }

    private static void axis(ShaderInstance shader, String name, double[] v) {
        shader.safeGetUniform(name).set((float) v[0], (float) v[1], (float) v[2]);
    }

    private static void colour(ShaderInstance shader, String name, float[] v) {
        shader.safeGetUniform(name).set(v[0], v[1], v[2]);
    }

    /**
     * Copies the picture, then draws it back through a shader.
     *
     * @param blended whether the shader's alpha says how much of it to keep; the lens replaces the picture
     * @return whether it was drawn
     */
    private static boolean picture(ShaderInstance shader, boolean blended) {
        return redraw(shader, blended, Minecraft.getInstance().getMainRenderTarget(), sizedCopy(), true);
    }

    private static RenderTarget sizedCopy() {
        RenderTarget main = Minecraft.getInstance().getMainRenderTarget();
        if (copy == null) {
            copy = new TextureTarget(main.width, main.height, true, Minecraft.ON_OSX);
        } else if (copy.width != main.width || copy.height != main.height) {
            copy.resize(main.width, main.height, Minecraft.ON_OSX);
        }
        return copy;
    }

    /** Copies the picture in the lower left of {@code main} to {@code copy}, then draws it back through a shader. */
    private static boolean redraw(ShaderInstance shader, boolean blended, RenderTarget main, RenderTarget copy,
            boolean depth) {
        return redraw(shader, blended, main, copy, depth, null);
    }

    /** As above; with {@code from}, its picture is what the shader reads, and the depth it writes is kept. */
    private static boolean redraw(ShaderInstance shader, boolean blended, RenderTarget main, RenderTarget copy,
            boolean depth, RenderTarget from) {
        try {
            copy.setFilterMode(blended ? GL11.GL_NEAREST : GL11.GL_LINEAR);
            GL30.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, main.frameBufferId);
            GL30.glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, copy.frameBufferId);
            GL30.glBlitFramebuffer(0, 0, copy.width, copy.height, 0, 0, copy.width, copy.height,
                    GL11.GL_COLOR_BUFFER_BIT | (depth ? GL11.GL_DEPTH_BUFFER_BIT : 0), GL11.GL_NEAREST);
            main.bindWrite(true);
            shader.setSampler("Picture", (from == null ? copy : from).getColorTextureId());
            shader.setSampler("Depth", depth ? copy.getDepthTextureId() : copy.getColorTextureId());
            shader.safeGetUniform("Texel").set(1f / main.width, 1f / main.height);
            if (from == null) {
                RenderSystem.disableDepthTest();
                RenderSystem.depthMask(false);
            } else {
                RenderSystem.enableDepthTest();
                RenderSystem.depthFunc(GL11.GL_ALWAYS);
                RenderSystem.depthMask(true);
            }
            RenderSystem.disableCull();
            WarpGpu.declareBlend();
            RenderSystem.enableBlend();
            RenderSystem.defaultBlendFunc();
            RenderSystem.setShader(() -> shader);
            BufferBuilder buffer = Tesselator.getInstance().getBuilder();
            buffer.begin(VertexFormat.Mode.TRIANGLES, DefaultVertexFormat.POSITION);
            buffer.vertex(-1, -1, 0).endVertex();
            buffer.vertex(3, -1, 0).endVertex();
            buffer.vertex(-1, 3, 0).endVertex();
            BufferUploader.drawWithShader(buffer.end());
            return true;
        } catch (RuntimeException | LinkageError failure) {
            LOGGER.error("Warp picture pass {} failed; left out until reload", shader.getName(), failure);
            WarpShaders.failed(shader, failure);
            main.bindWrite(true);
            return false;
        } finally {
            RenderSystem.depthFunc(GL11.GL_LEQUAL);
            RenderSystem.depthMask(true);
            RenderSystem.enableDepthTest();
            RenderSystem.enableCull();
            RenderSystem.defaultBlendFunc();
            RenderSystem.disableBlend();
        }
    }
}
