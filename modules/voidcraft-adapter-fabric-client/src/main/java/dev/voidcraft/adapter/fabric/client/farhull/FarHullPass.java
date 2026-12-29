package dev.voidcraft.adapter.fabric.client.farhull;

import com.mojang.blaze3d.systems.RenderSystem;
import dev.voidcraft.adapter.fabric.client.bridge.AccessibilityHolder;
import dev.voidcraft.adapter.fabric.client.graphics.GraphicsSettingsHolder;
import dev.voidcraft.adapter.fabric.client.render.RenderPass;
import dev.voidcraft.adapter.fabric.client.space.SkyProjectionClientState;
import dev.voidcraft.adapter.fabric.client.space.SpaceSunlightPass;
import dev.voidcraft.adapter.fabric.client.warp.WarpCorridorView;
import dev.voidcraft.client.farhull.FarHullLevels;
import dev.voidcraft.client.farhull.FarHullOwnership.Owner;
import dev.voidcraft.client.farhull.FarHullPose;
import dev.voidcraft.client.farhull.FarHullStore;
import dev.voidcraft.client.space.SunVisibility;
import dev.voidcraft.model.farhull.FarHullLevel;
import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLifecycleEvents;
import net.fabricmc.fabric.api.client.rendering.v1.WorldRenderContext;
import net.fabricmc.fabric.api.client.rendering.v1.WorldRenderEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.DimensionSpecialEffects;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.joml.Quaternionf;
import org.joml.Vector3f;
import org.lwjgl.opengl.GL11;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Draws the far hulls {@link FarHullClient} has decided are the far pass's (Issue #999), in every view of the level
 * (the main view, viewscreens and other secondary views), each at the level her size on that view calls for.
 *
 * <p><b>Depth.</b> A hull beyond the view's far plane cannot be drawn with the view's projection, so the hulls are
 * drawn in two ranges:
 * <ul>
 *   <li>those wholly beyond 95% of the far plane at {@code AFTER_SETUP} (after the sky, which writes no depth, and
 *       before any terrain), with a projection fitted to their own near and far, and the depth buffer cleared after
 *       them: everything nearer the eye (all terrain, which the terrain LOD keeps inside the far plane, and near
 *       ships) is then drawn over them, as it is in front of them;</li>
 *   <li>the others at {@code BEFORE_ENTITIES} with the view's own projection, against the terrain's depth.</li>
 * </ul>
 * Planets and stars are drawn in the sky with no depth, so a far hull is drawn over them; a hull behind a planet is
 * not hidden by it (a named limit).
 *
 * <p>Off under a shader pack (whose pipeline this does not join), and while the setting is off. Meshes are uploaded
 * on the render thread at most {@link #UPLOAD_QUADS_PER_FRAME} quads a frame, over every group and every view of it,
 * and freed when a level is no longer drawable. A mesh the renderer says is {@link FarHullRenderer.Mesh#stale} is
 * uploaded again inside the same budget, and drawn as it is until then.
 */
public final class FarHullPass {
    private static final Logger LOG = LoggerFactory.getLogger("voidcraft/far-hull");
    /** The most quads uploaded in one frame (about two megabytes of vertices). */
    static final int UPLOAD_QUADS_PER_FRAME = 40_000;
    /** Frames a mesh is kept unused before it is freed. */
    static final int KEEP_FRAMES = 600;

    private static FarHullRenderer renderer = new LitFarHullRenderer();
    private static final FarHullMeshes<FarHullLevel> MESHES = new FarHullMeshes<>(UPLOAD_QUADS_PER_FRAME,
            KEEP_FRAMES);
    private static long frame;
    private static long drawnLastFrame;
    private static boolean failed;

    private record Planned(FarHullStore.Hull hull, FarHullPose pose, double distance, int level, FarHullLevel shape) {
    }

    private FarHullPass() {
    }

    /**
     * Replaces the renderer (Opus 5.6's seam): every mesh of the old one is freed first.
     *
     * @param next the renderer
     */
    public static void use(FarHullRenderer next) {
        RenderSystem.assertOnRenderThread();
        forgetMeshes();
        renderer = Objects.requireNonNull(next, "next");
        failed = false;
    }

    static void register() {
        LitFarHullRenderer.register();
        WorldRenderEvents.AFTER_SETUP.register(context -> draw(context, true));
        WorldRenderEvents.BEFORE_ENTITIES.register(context -> draw(context, false));
        WorldRenderEvents.END.register(context -> {
            if (!RenderPass.secondary()) {
                frame++;
                release();
            }
        });
        ClientLifecycleEvents.CLIENT_STOPPING.register(client -> forgetMeshes());
    }

    /** Frees every mesh: a reset, a renderer change, or the client stopping. */
    static void forgetMeshes() {
        if (!RenderSystem.isOnRenderThread()) {
            RenderSystem.recordRenderCall(FarHullPass::forgetMeshes);
            return;
        }
        MESHES.clear();
    }

    /**
     * @return whether the pass draws far hulls this frame: on, not under a shader pack, not stopped by a failure, and
     *     the camera not in the warp corridor
     */
    static boolean drawing() {
        if (!active()) {
            return false;
        }
        // In the warp corridor the pass draws nothing, so no engine ship may be hidden as drawn by it.
        Minecraft minecraft = Minecraft.getInstance();
        Vec3 camera = minecraft.gameRenderer.getMainCamera().getPosition();
        return !WarpCorridorView.blind(minecraft.level.dimension(), camera.x, camera.z);
    }

    private static boolean active() {
        return !failed && ShipLodSettingsStore.get().enabled() && !GraphicsSettingsHolder.effective().shaderFallback()
                && Minecraft.getInstance().level != null;
    }

    private static void draw(WorldRenderContext context, boolean beyond) {
        if (!active() || context.camera() == null || context.matrixStack() == null
                || context.projectionMatrix() == null) {
            return;
        }
        Vec3 camera = context.camera().getPosition();
        if (WarpCorridorView.blind(context.world() == null ? null : context.world().dimension(), camera.x,
                camera.z)) {
            return; // in the warp corridor: nothing of ordinary space is drawn
        }
        var profiler = Minecraft.getInstance().getProfiler();
        profiler.push("voidcraftFarHulls");
        try {
            drawRange(context, beyond);
        } catch (RuntimeException failure) {
            failed = true;
            LOG.error("far hulls stopped drawing after a failure; they stay off until the renderer is replaced or the"
                    + " game restarts", failure);
        } finally {
            profiler.pop();
        }
    }

    private static void drawRange(WorldRenderContext context, boolean beyond) {
        Matrix4f projection = context.projectionMatrix();
        double viewFar = projection.perspectiveFar();
        Vec3 eye = context.camera().getPosition();
        double now = FarHullClient.now();
        double pixels = FarHullLevels.pixelsPerRadian(2 * Math.atan(1 / projection.m11()),
                RenderPass.viewportHeightPixels());
        boolean main = !RenderPass.secondary();
        List<Planned> planned = new ArrayList<>();
        double nearest = Double.POSITIVE_INFINITY;
        double farthest = 0;
        for (FarHullStore.Hull hull : FarHullClient.store().hulls()) {
            if (FarHullClient.owner(hull.id()) != Owner.FAR || !hull.ready(now)) {
                continue;
            }
            FarHullPose pose = hull.motion().at(now);
            double dx = pose.worldAnchor().x() - eye.x;
            double dy = pose.worldAnchor().y() - eye.y;
            double dz = pose.worldAnchor().z() - eye.z;
            double distance = Math.sqrt(dx * dx + dy * dy + dz * dz);
            boolean isBeyond = distance - hull.radius() > 0.95 * viewFar;
            if (isBeyond != beyond) {
                continue;
            }
            int level = FarHullLevels.choose(hull.cellSizes(), distance, pixels, hull.drawnLevel());
            if (level < 0) {
                continue;
            }
            FarHullLevel shape = hull.drawable(level);
            FarHullRenderer.Mesh mesh = MESHES.mesh(shape);
            if (mesh == null) {
                if (!MESHES.affords(shape.quadCount())) {
                    level = coarserHeld(hull, level);
                    shape = level < 0 ? null : hull.drawable(level);
                    mesh = shape == null ? null : MESHES.mesh(shape);
                    if (mesh == null) {
                        continue;
                    }
                } else {
                    MESHES.put(shape, renderer.upload(shape), shape.quadCount());
                }
            } else if (mesh.stale() && MESHES.affords(shape.quadCount())) {
                MESHES.put(shape, renderer.upload(shape), shape.quadCount());
            }
            MESHES.used(shape, frame);
            if (main) {
                hull.drawnLevel(level);
            }
            planned.add(new Planned(hull, pose, distance, level, shape));
            nearest = Math.min(nearest, distance - hull.radius());
            farthest = Math.max(farthest, distance + hull.radius());
        }
        if (main && beyond) {
            drawnLastFrame = 0;
        }
        if (planned.isEmpty()) {
            return;
        }
        Matrix4f drawProjection = projection;
        if (beyond) {
            float near = (float) Math.max(1.0, nearest * 0.9);
            float far = (float) Math.max(near + 1, farthest * 1.05);
            drawProjection = new Matrix4f(projection);
            drawProjection.m22(-(far + near) / (far - near));
            drawProjection.m32(-(2 * far * near) / (far - near));
        }
        Matrix4f view = context.matrixStack().last().pose();
        boolean space = Minecraft.getInstance().level.dimension().location().toString().equals("voidcraft:space");
        float[] fog = RenderSystem.getShaderFogColor();
        renderer.begin(new FarHullRenderer.Frame(drawProjection, space, new Vector3f(fog[0], fog[1], fog[2]),
                sun(Minecraft.getInstance().level, view, space, context.tickDelta()), !main,
                FarHullRenderer.Lighting.of(space, !main, beyond, SpaceSunlightPass.lights())));
        try {
            for (Planned each : planned) {
                FarHullPose pose = each.pose();
                Matrix4f modelView = new Matrix4f(view)
                        .translate((float) (pose.worldAnchor().x() - eye.x), (float) (pose.worldAnchor().y() - eye.y),
                                (float) (pose.worldAnchor().z() - eye.z))
                        .rotate(new Quaternionf((float) pose.rotation().x(), (float) pose.rotation().y(),
                                (float) pose.rotation().z(), (float) pose.rotation().w()))
                        .translate((float) (each.shape().origin().x() - pose.modelAnchor().x()),
                                (float) (each.shape().origin().y() - pose.modelAnchor().y()),
                                (float) (each.shape().origin().z() - pose.modelAnchor().z()));
                // Always opaque: a fade would show a see-through hull at a handover from the engine's renderer.
                renderer.draw(MESHES.mesh(each.shape()), new FarHullRenderer.Draw(each.hull().id(), each.level(),
                        each.distance(), each.hull().radius(), modelView, 1f));
            }
        } finally {
            renderer.end();
        }
        if (beyond) {
            // The far hulls' depth is in their own range; what is drawn next is nearer and uses the view's.
            RenderSystem.clear(GL11.GL_DEPTH_BUFFER_BIT, Minecraft.ON_OSX);
        }
        if (main) {
            drawnLastFrame += planned.size();
        }
    }

    /**
     * The star the near ships are lit by, with the colours {@code SpaceSunlightPass} gives it, or the sun of the day.
     */
    private static FarHullRenderer.Sun sun(ClientLevel level, Matrix4f view, boolean space, float partialTick) {
        if (space) {
            return SunVisibility.of(SkyProjectionClientState.current(), AccessibilityHolder.get().colorSafePalette())
                    .map(star -> new FarHullRenderer.Sun(toView(view, star.direction().x(), star.direction().y(),
                            star.direction().z()), new Vector3f(tint(star.rgb() >> 16), tint(star.rgb() >> 8),
                                    tint(star.rgb())), (float) star.visible(), 1f))
                    .orElseGet(() -> new FarHullRenderer.Sun(new Vector3f(), new Vector3f(1f), 0f, 1f));
        }
        FarHullRenderer.Sun sun = daySun(level.getTimeOfDay(partialTick), hasSun(level.effects().skyType()),
                level.getRainLevel(partialTick), level.getSkyDarken(partialTick));
        Vector3f to = sun.direction();
        return new FarHullRenderer.Sun(to.lengthSquared() == 0f ? to : toView(view, to.x, to.y, to.z), sun.colour(),
                sun.visible(), sun.day());
    }

    /** Whether a sky of this kind has a sun in it: the End's stands still at noon and has none, the Nether none. */
    static boolean hasSun(DimensionSpecialEffects.SkyType sky) {
        return sky == DimensionSpecialEffects.SkyType.NORMAL;
    }

    /**
     * The sun of the day outside space, in the world, where vanilla's sky draws it.
     *
     * @param timeOfDay {@code ClientLevel.getTimeOfDay}: 0 at noon, 0.5 at midnight
     * @param sunInSky whether the sky has a sun ({@link #hasSun})
     * @param rain how hard it rains, 0 to 1
     * @param skyDarken {@code ClientLevel.getSkyDarken}: how light the sky makes everything
     * @return the sun; with none in the sky, zero, showing not at all
     */
    static FarHullRenderer.Sun daySun(float timeOfDay, boolean sunInSky, float rain, float skyDarken) {
        Vector3f colour = new Vector3f(1f, 0.96f, 0.88f);
        if (!sunInSky) {
            return new FarHullRenderer.Sun(new Vector3f(), colour, 0f, skyDarken);
        }
        double angle = timeOfDay * 2.0 * Math.PI;
        float up = (float) Math.cos(angle);
        float shows = Math.min(1f, Math.max(0f, up * 5f + 0.4f)) * (1f - Math.min(1f, Math.max(0f, rain)));
        return new FarHullRenderer.Sun(new Vector3f((float) -Math.sin(angle), up, 0f), colour, shows, skyDarken);
    }

    private static Vector3f toView(Matrix4f view, double x, double y, double z) {
        return view.transformDirection(new Vector3f((float) x, (float) y, (float) z)).normalize();
    }

    private static float tint(int channel) {
        return 0.55f + 0.45f * (channel & 255) / 255f;
    }

    private static int coarserHeld(FarHullStore.Hull hull, int level) {
        for (int coarser = level + 1; coarser < 3; coarser++) {
            if (hull.drawable(coarser) != null && MESHES.mesh(hull.drawable(coarser)) != null) {
                return coarser;
            }
        }
        return -1;
    }

    /** Frees meshes of levels no longer held, and of levels nothing has drawn for a while. */
    private static void release() {
        Map<FarHullLevel, Boolean> live = new IdentityHashMap<>();
        for (FarHullStore.Hull hull : FarHullClient.store().hulls()) {
            for (int level = 0; level < 3; level++) {
                FarHullLevel shape = hull.drawable(level);
                if (shape != null) {
                    live.put(shape, Boolean.TRUE);
                }
            }
        }
        MESHES.endFrame(frame, live::containsKey);
    }

    /** @return whether the pass stopped after a failure */
    static boolean failed() {
        return failed;
    }

    /** @return the pass's counters, for {@code /voidcraftfar} */
    static String describe() {
        return "pass: " + (failed ? "FAILED" : active() ? "on" : "off") + " renderer="
                + renderer.getClass().getSimpleName() + " meshes=" + MESHES.size() + " gpuBytes=" + MESHES.bytes()
                + " drawnLastFrame=" + drawnLastFrame + (GraphicsSettingsHolder.effective().shaderFallback()
                ? " (off under a shader pack)" : "");
    }
}
