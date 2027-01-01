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
    private static FarHullWarpLook look;
    /** Whether the warp's look failed: it is no longer asked for anything, and the warp draws its light itself. */
    private static boolean lookFailed;

    /**
     * One hull to draw: at rest by her pose, or (with {@code moved}) by a warp's matrix ({@link FarHullWarps}).
     *
     * @param radius her bounding sphere's: her own, or her moved, stretched hull's
     */
    private record Planned(FarHullStore.Hull hull, FarHullPose pose, double distance, double radius, int level,
            FarHullLevel shape, org.joml.Matrix4d moved) {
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

    /** @param warp what the warp draws of ships past the end of the view */
    public static void look(FarHullWarpLook warp) {
        look = warp;
        lookFailed = false;
    }

    /**
     * How far the view goes for the warp's light, as this pass sees it: the warp leaves what is past 95% of it to this
     * pass's {@link FarHullWarpLook#draw}, and draws everything else itself. Nought when this pass will not draw the
     * look this frame (far hulls off, a shader pack, a failure of the pass or of the look, the warp corridor), so that
     * the warp then draws all of it, as it did before far hulls drew it: the light is never left to nobody.
     *
     * @param context the frame
     * @return the view's far plane, metres, or 0
     */
    public static double beyondFar(WorldRenderContext context) {
        if (look == null || lookFailed || !active() || context.camera() == null || context.matrixStack() == null
                || context.projectionMatrix() == null) {
            return 0;
        }
        Vec3 camera = context.camera().getPosition();
        if (WarpCorridorView.blind(context.world() == null ? null : context.world().dimension(), camera.x,
                camera.z)) {
            return 0;
        }
        return context.projectionMatrix().perspectiveFar();
    }

    private static void lookFailed(RuntimeException failure) {
        lookFailed = true;
        LOG.error("the warp's light past the end of the view failed; the warp draws it itself from now on, and far"
                + " hulls go on", failure);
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

    /**
     * @return whether a break-in's hulls ({@link BreachHulls}) can be drawn: the pass has not failed, no shader pack,
     *     and a level; the far-hull setting does not matter, as they are no distant ships
     */
    static boolean usable() {
        return !failed && !GraphicsSettingsHolder.effective().shaderFallback() && Minecraft.getInstance().level != null;
    }

    /** @return what draws far hulls */
    static FarHullRenderer renderer() {
        return renderer;
    }

    /**
     * A break-in's hull's mesh of one level, uploaded now if the frame's budget still allows it (the one the far
     * hulls share), and marked used this frame.
     *
     * @param shape the level
     * @return its mesh, or null when it is not up and cannot go up this frame
     */
    static FarHullRenderer.Mesh breachMesh(FarHullLevel shape) {
        FarHullRenderer.Mesh mesh = MESHES.mesh(shape);
        if (mesh == null || mesh.stale()) {
            if (MESHES.affords(shape.quadCount())) {
                MESHES.put(shape, renderer.upload(shape), shape.quadCount());
                mesh = MESHES.mesh(shape);
            }
        }
        if (mesh != null) {
            MESHES.used(shape, frame);
        }
        return mesh;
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
        int crossing = 0;
        FarHullWarps warps = FarHullWarp.warps();
        long nanos = System.nanoTime();
        for (FarHullStore.Hull hull : FarHullClient.store().hulls()) {
            if (FarHullClient.owner(hull.id()) != Owner.FAR || !hull.ready(now) || warps.skips(hull, nanos)) {
                continue;
            }
            FarHullPose pose = hull.motion().at(now);
            double dx = pose.worldAnchor().x() - eye.x;
            double dy = pose.worldAnchor().y() - eye.y;
            double dz = pose.worldAnchor().z() - eye.z;
            double distance = Math.sqrt(dx * dx + dy * dy + dz * dz);
            if (!drawnIn(distance - hull.radius(), distance + hull.radius(), viewFar, beyond)) {
                continue;
            }
            Planned each = plan(hull, pose, distance, hull.radius(), null, pixels, main);
            if (each != null) {
                planned.add(each);
                nearest = Math.min(nearest, start(distance - hull.radius(), viewFar, beyond));
                crossing += beyond && !wholly(distance - hull.radius(), viewFar) ? 1 : 0;
                farthest = Math.max(farthest, distance + hull.radius());
            }
        }
        // Far hulls in a warp: moved, stretched, and held through her jump, by the engine's own transform. Their range
        // and their projection's near and far are their moved, stretched hull's, which can be fifty times her length.
        for (FarHullWarps.Moving m : warps.frame(nanos, frame)) {
            org.joml.Matrix4d moved = FarHullWarps.toWorld(m.pose(), m.offsets(), new org.joml.Matrix4d());
            double[] sphere = FarHullWarps.bounds(moved, m.shape(), new double[4]);
            double dx = sphere[0] - eye.x;
            double dy = sphere[1] - eye.y;
            double dz = sphere[2] - eye.z;
            double distance = Math.sqrt(dx * dx + dy * dy + dz * dz);
            // Her range is the one she is in at rest, and her warp's light is put in the same one
            // (FarHullWarp.nearest): drawn out toward the eye in the view's own range, she would be cut off at its far
            // plane.
            double rest = FarHullWarps.rest(m.pose(), m.shape(), eye.x, eye.y, eye.z);
            if (!drawnIn(rest, distance + sphere[3], viewFar, beyond)) {
                continue;
            }
            boolean crosses = beyond && !wholly(rest, viewFar);
            Planned each = plan(m.shape(), m.pose(), distance, sphere[3], moved, pixels, main);
            if (each != null) {
                planned.add(each);
                nearest = Math.min(nearest, crosses ? start(0, viewFar, true)
                        : Math.max(distance - sphere[3], rest * 0.05));
                crossing += crosses ? 1 : 0;
                farthest = Math.max(farthest, distance + sphere[3]);
            }
        }
        if (main && beyond) {
            drawnLastFrame = 0;
        }
        double[] lights = beyond ? lookRange(eye, viewFar, nanos) : null;
        if (lights != null) {
            nearest = Math.min(nearest, lights[0]);
            farthest = Math.max(farthest, lights[1]);
        }
        if (planned.isEmpty() && lights == null) {
            return;
        }
        Matrix4f drawProjection = projection;
        if (beyond) {
            float[] range = depthRange(nearest, farthest, corner(projection));
            float near = range[0];
            float far = range[1];
            drawProjection = new Matrix4f(projection);
            drawProjection.m22(-(far + near) / (far - near));
            drawProjection.m32(-(2 * far * near) / (far - near));
        }
        Matrix4f view = context.matrixStack().last().pose();
        boolean space = Minecraft.getInstance().level.dimension().location().toString().equals("voidcraft:space");
        float[] fog = RenderSystem.getShaderFogColor();
        try {
            drawPlanned(context, planned, drawProjection, view, eye, space, fog, main, beyond, nanos);
            if (lights != null && !lookFailed) {
                Matrix4f own = new Matrix4f(RenderSystem.getProjectionMatrix());
                com.mojang.blaze3d.vertex.VertexSorting sorting = RenderSystem.getVertexSorting();
                RenderSystem.setProjectionMatrix(drawProjection, sorting);
                try {
                    look.draw(context, viewFar, nanos);
                } catch (RuntimeException failure) {
                    lookFailed(failure);
                } finally {
                    RenderSystem.setProjectionMatrix(own, sorting);
                }
            }
        } finally {
            if (beyond) {
                // The far hulls' depth is in their own range; what is drawn next is nearer and uses the view's. Cleared
                // even after a failure, or the world would be depth-tested against it this frame.
                RenderSystem.clear(GL11.GL_DEPTH_BUFFER_BIT, Minecraft.ON_OSX);
            }
        }
        if (main) {
            drawnLastFrame += planned.size() - crossing;
        }
    }

    private static void drawPlanned(WorldRenderContext context, List<Planned> planned, Matrix4f drawProjection,
            Matrix4f view, Vec3 eye, boolean space, float[] fog, boolean main, boolean beyond, long nanos) {
        renderer.begin(new FarHullRenderer.Frame(drawProjection, space, new Vector3f(fog[0], fog[1], fog[2]),
                sun(Minecraft.getInstance().level, view, space, context.tickDelta()), !main,
                FarHullRenderer.Lighting.of(space, !main, beyond, SpaceSunlightPass.lights())));
        try {
            for (Planned each : planned) {
                FarHullPose pose = each.pose();
                if (each.moved() != null) {
                    // T(-eye) M T(origin), in doubles so a hull far out keeps her precision, then the view's.
                    org.joml.Matrix4d local = new org.joml.Matrix4d().translation(-eye.x, -eye.y, -eye.z)
                            .mul(each.moved()).translate(each.shape().origin().x(), each.shape().origin().y(),
                                    each.shape().origin().z());
                    renderer.draw(MESHES.mesh(each.shape()), new FarHullRenderer.Draw(each.hull().id(), each.level(),
                            each.distance(), each.radius(), new Matrix4f(view).mul(new Matrix4f(local)), 1f,
                            beyond ? passing(lookPassing(each.hull().id(), eye, nanos), view) : null));
                    continue;
                }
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
                        each.distance(), each.radius(), modelView, 1f));
            }
        } finally {
            renderer.end();
        }
    }

    /** The warp's light's range past the end of the view, or null when there is none or the look failed. */
    private static double[] lookRange(Vec3 eye, double viewFar, long nanos) {
        if (look == null || lookFailed) {
            return null;
        }
        try {
            return look.range(eye, viewFar, nanos);
        } catch (RuntimeException failure) {
            lookFailed(failure);
            return null;
        }
    }

    /** What the warp does to one far hull past the end of the view, or null. */
    private static FarHullWarpLook.Passing lookPassing(long id, Vec3 eye, long nanos) {
        if (look == null || lookFailed) {
            return null;
        }
        try {
            return look.passing(id, eye, nanos);
        } catch (RuntimeException failure) {
            lookFailed(failure);
            return null;
        }
    }

    /** What the warp does to her, from the world onto the view. */
    static FarHullRenderer.Passing passing(FarHullWarpLook.Passing p, Matrix4f view) {
        if (p == null) {
            return null;
        }
        org.joml.Vector4f cut = new org.joml.Vector4f(0, 0, 0, -1);
        if (p.through() != null) {
            Vector3f out = view.transformDirection(new Vector3f((float) p.bow()[0], (float) p.bow()[1],
                    (float) p.bow()[2])).normalize(p.ahead() ? 1 : -1);
            cut.set(out, -out.dot(view.transformPosition(new Vector3f((float) p.through()[0], (float) p.through()[1],
                    (float) p.through()[2]))));
        }
        return new FarHullRenderer.Passing(cut, view.transformPosition(new Vector3f((float) p.lamp()[0],
                (float) p.lamp()[1], (float) p.lamp()[2])), new Vector3f(p.light()));
    }

    /**
     * Chooses her level, and uploads its mesh within the frame's budget.
     *
     * @return what to draw, or null when nothing of her can be drawn this frame
     */
    private static Planned plan(FarHullStore.Hull hull, FarHullPose pose, double distance, double radius,
            org.joml.Matrix4d moved, double pixels, boolean main) {
        int level = FarHullLevels.choose(hull.cellSizes(), distance, pixels, hull.drawnLevel());
        if (level < 0) {
            return null;
        }
        FarHullLevel shape = hull.drawable(level);
        FarHullRenderer.Mesh mesh = MESHES.mesh(shape);
        if (mesh == null) {
            if (!MESHES.affords(shape.quadCount())) {
                level = coarserHeld(hull, level);
                shape = level < 0 ? null : hull.drawable(level);
                mesh = shape == null ? null : MESHES.mesh(shape);
                if (mesh == null) {
                    return null;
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
        return new Planned(hull, pose, distance, radius, level, shape, moved);
    }

    /**
     * The near and far of the projection fitted to the hulls drawn beyond the view's far plane.
     *
     * @param nearest the least distance of any of their spheres from the eye
     * @param farthest the greatest
     * @param corner the cosine of the widest angle from the axis in the picture ({@link #corner})
     * @return {near, far}
     */
    static float[] depthRange(double nearest, double farthest, double corner) {
        float near = (float) Math.max(1.0, nearest * 0.9 * corner);
        float far = (float) Math.max(near + 1, farthest * 1.05);
        return new float[] {near, far};
    }

    /**
     * @param nearest the nearest her sphere comes to the eye
     * @param viewFar the view's far plane
     * @return whether she is wholly beyond 95% of it, and drawn in the range fitted to the far hulls
     */
    /**
     * How deep along the view's axis the farthest corner of the picture looks, for each metre straight out: a hull
     * there is nearer to the projection's near plane than she is to the eye.
     *
     * @param projection the view's projection
     * @return the cosine of the angle from the axis to a corner
     */
    static double corner(Matrix4f projection) {
        double across = 1 / projection.m00();
        double up = 1 / projection.m11();
        return 1 / Math.sqrt(1 + across * across + up * up);
    }

    /**
     * Where a hull begins in a range: of one across the end of the view, only what is past it is the far range's.
     *
     * @param nearest how near she comes to the eye
     * @param viewFar the view's far plane
     * @param beyond the range past the end of the view, or the view's own
     * @return metres from the eye
     */
    static double start(double nearest, double viewFar, boolean beyond) {
        return beyond ? Math.max(nearest, 0.95 * viewFar) : nearest;
    }

    static boolean wholly(double nearest, double viewFar) {
        return nearest > 0.95 * viewFar;
    }

    /**
     * Whether a hull is drawn in a range. One that lies across the end of the view is drawn in both: the view's own
     * projection cuts her off at its far plane, and the range past it, drawn first, holds the rest of her.
     *
     * @param rest how near she comes to the eye, at rest when a warp moves her
     * @param farthest how far off her farthest point is
     * @param viewFar the view's far plane
     * @param beyond the range past the end of the view, or the view's own
     * @return whether she is drawn in it
     */
    static boolean drawnIn(double rest, double farthest, double viewFar, boolean beyond) {
        return wholly(rest, viewFar) == beyond || beyond && farthest > viewFar;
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
        for (FarHullStore.Hull hull : FarHullClient.breachStore().hulls()) {
            // A break-in's hulls keep theirs while held; once the server lets one go, so are they freed.
            for (int level = 0; level < 3; level++) {
                FarHullLevel shape = hull.drawable(level);
                if (shape != null) {
                    live.put(shape, Boolean.TRUE);
                }
            }
        }
        FarHullWarp.warps().forEachShape(hull -> {
            // A hull a warp holds after the store let her go keeps her meshes.
            for (int level = 0; level < 3; level++) {
                FarHullLevel shape = hull.drawable(level);
                if (shape != null) {
                    live.put(shape, Boolean.TRUE);
                }
            }
        });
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
