package dev.voidcraft.adapter.fabric.client.terrain;

import com.mojang.blaze3d.shaders.FogShape;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.VertexBuffer;
import com.mojang.blaze3d.vertex.VertexFormat;
import dev.voidcraft.adapter.fabric.client.graphics.GraphicsSettingsHolder;
import dev.voidcraft.adapter.fabric.client.render.RenderPass;
import dev.voidcraft.adapter.fabric.terrain.IntegratedTerrainSnapshot;
import dev.voidcraft.client.graphics.TerrainLodSettings;
import dev.voidcraft.client.terrain.TerrainLodMesh;
import dev.voidcraft.client.terrain.TerrainLodPlan;
import dev.voidcraft.client.terrain.TerrainLodPlan.Tile;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Future;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLifecycleEvents;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.rendering.v1.CoreShaderRegistrationCallback;
import net.fabricmc.fabric.api.client.rendering.v1.WorldRenderContext;
import net.fabricmc.fabric.api.client.rendering.v1.WorldRenderEvents;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.ShaderInstance;
import net.minecraft.core.SectionPos;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.material.FogType;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL14;
import org.lwjgl.opengl.GL20;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Opaque terrain after vanilla block layers and before entities, with a render-thread-owned VBO cache. */
public final class TerrainLodPass {
    private static final Logger LOGGER = LoggerFactory.getLogger("voidcraft/terrain-lod");
    private static final TerrainLodPass PASS = new TerrainLodPass();
    private static final int MAX_PENDING = 32;
    private static final int GPU_BYTES_PER_VERTEX = 20;
    private static final float NEAR = 0.05f;
    private static ShaderInstance shader;

    private final ThreadPoolExecutor worker = new ThreadPoolExecutor(1, 1, 10, TimeUnit.SECONDS,
            new ArrayBlockingQueue<>(MAX_PENDING), runnable -> {
                Thread thread = new Thread(runnable, "voidcraft-terrain-lod");
                thread.setDaemon(true);
                thread.setPriority(Thread.NORM_PRIORITY - 1);
                return thread;
            });
    private final Map<Tile, Future<TerrainLodMesh>> pending = new LinkedHashMap<>();
    private final Map<Tile, GpuTile> cache = new LinkedHashMap<>();
    private final List<GpuTile> visible = new ArrayList<>();
    private final BufferBuilder builder = new BufferBuilder(TerrainLodMesh.MAX_VERTICES * 16);
    private final Matrix4f modelView = new Matrix4f();
    private final double[] depthRange = new double[2];
    private TerrainLodSettings settings = TerrainLodSettings.defaults();
    private ClientLevel level;
    private LocalTerrainSource source;
    private View view;
    private TerrainLodPlan plan;
    private Set<Tile> desired = Set.of();
    private Iterator<Tile> requests = List.<Tile>of().iterator();
    private final List<GpuTile> drawable = new ArrayList<>();
    private int gpuBytes;
    private boolean failed;

    private TerrainLodPass() {
        worker.allowCoreThreadTimeOut(true);
    }

    public static void register() {
        CoreShaderRegistrationCallback.EVENT.register(context -> {
            shader = null;
            try {
                context.register(new ResourceLocation("voidcraft", "terrain_lod"),
                        DefaultVertexFormat.POSITION_COLOR, loaded -> shader = loaded);
            } catch (Exception | LinkageError failure) {
                LOGGER.warn("Distant terrain is disabled because its shader failed to load", failure);
            }
        });
        ClientTickEvents.END_CLIENT_TICK.register(PASS::tick);
        ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> PASS.reset());
        ClientLifecycleEvents.CLIENT_STOPPING.register(client -> {
            PASS.reset();
            PASS.worker.shutdownNow();
        });
        WorldRenderEvents.BEFORE_ENTITIES.register(PASS::render);
    }

    private void tick(Minecraft client) {
        TerrainLodSettings next = GraphicsSettingsHolder.get().terrainLod();
        if (level != client.level || !next.equals(settings)) {
            reset();
            settings = next;
            level = client.level;
        }
        if (failed) {
            return;
        }
        if (!eligible(client)) {
            if (source != null) {
                reset();
                level = client.level;
            }
            return;
        }
        if (source == null) {
            var snapshot = IntegratedTerrainSnapshot.forServer(client.getSingleplayerServer());
            if (snapshot != null) {
                source = new LocalTerrainSource(snapshot, settings.samplingDutyPercent());
            }
        }
    }

    private boolean eligible(Minecraft client) {
        return settings.chunks() > client.options.getEffectiveRenderDistance() + 2 && level != null
                && level == client.level && level.dimension() == Level.OVERWORLD && client.isLocalServer()
                && !GraphicsSettingsHolder.effective().shaderFallback() && !Minecraft.useShaderTransparency();
    }

    private static boolean active(Camera camera) {
        Minecraft client = Minecraft.getInstance();
        return shader != null && PASS.source != null && !PASS.failed && !RenderPass.secondary()
                && PASS.eligible(client) && camera.isInitialized() && camera.getFluidInCamera() == FogType.NONE
                && !PASS.level.effects().isFoggyAt(camera.getBlockPosition().getX(), camera.getBlockPosition().getZ())
                && !client.gui.getBossOverlay().shouldCreateWorldFog()
                && !(camera.getEntity() instanceof LivingEntity living
                        && (living.hasEffect(MobEffects.BLINDNESS) || living.hasEffect(MobEffects.DARKNESS)));
    }

    /** Changes only the main world projection's far depth, preserving FOV, handedness and the near plane. */
    public static Matrix4f extendProjection(Matrix4f projection, Camera camera, double eyeY) {
        if (!active(camera)) {
            return projection;
        }
        double height = Math.max(Math.abs(eyeY - PASS.level.getMinBuildHeight()),
                Math.abs(eyeY - PASS.level.getMaxBuildHeight()));
        double radius = PASS.settings.chunks() * TerrainLodPlan.CHUNK;
        float far = (float) Math.hypot(radius + 512.0, height + 128.0);
        if (far > projection.perspectiveFar()) {
            projection.m22(-(far + NEAR) / (far - NEAR));
            projection.m32(-(2 * far * NEAR) / (far - NEAR));
        }
        return projection;
    }

    /** Use matching air fog across the terrain handoff. Water, lava, blindness and biome fog use vanilla. */
    public static void extendFog(Camera camera, boolean thickFog) {
        if (thickFog || !active(camera)) {
            return;
        }
        float radius = PASS.settings.chunks() * TerrainLodPlan.CHUNK;
        float aboveTerrain = (float) (camera.getPosition().y - PASS.level.getMinBuildHeight());
        float end = Math.max(radius, aboveTerrain + 128);
        RenderSystem.setShaderFogStart(end * 0.8f);
        RenderSystem.setShaderFogEnd(end);
        RenderSystem.setShaderFogShape(FogShape.CYLINDER);
    }

    private void render(WorldRenderContext context) {
        if (!active(context.camera()) || context.frustum() == null || context.matrixStack() == null) {
            return;
        }
        var profiler = Minecraft.getInstance().getProfiler();
        profiler.push("voidcraftTerrainLod");
        try {
            Vec3 eye = context.camera().getPosition();
            View next = new View(SectionPos.blockToSectionCoord(eye.x), SectionPos.blockToSectionCoord(eye.z),
                    Minecraft.getInstance().options.getEffectiveRenderDistance());
            updatePlan(next);
            profiler.push("upload");
            try {
                uploadReady();
                requestTiles();
            } finally {
                profiler.pop();
            }
            profiler.push("draw");
            try {
                draw(context, eye);
            } finally {
                profiler.pop();
            }
        } catch (RuntimeException failure) {
            disable(failure);
        } finally {
            profiler.pop();
        }
    }

    private void updatePlan(View next) {
        if (next.equals(view)) {
            return;
        }
        view = next;
        plan = TerrainLodPlan.around(view.x(), view.z(), view.vanillaChunks(), settings.chunks());
        desired = new HashSet<>(plan.requests());
        requests = plan.requests().iterator();
        selectDrawable();
        pending.entrySet().removeIf(entry -> {
            if (desired.contains(entry.getKey())) {
                return false;
            }
            entry.getValue().cancel(true);
            return true;
        });
        worker.purge();
    }

    private void requestTiles() {
        LocalTerrainSource captured = source;
        while (pending.size() < settings.pendingMeshes() && requests.hasNext()) {
            Tile tile = requests.next();
            if (!cache.containsKey(tile) && !pending.containsKey(tile)) {
                pending.put(tile, worker.submit(() -> TerrainLodMesh.build(tile, captured)));
            }
        }
    }

    private void uploadReady() {
        int remaining = settings.uploadsPerFrame();
        boolean changed = false;
        Iterator<Map.Entry<Tile, Future<TerrainLodMesh>>> entries = pending.entrySet().iterator();
        while (remaining > 0 && entries.hasNext()) {
            var entry = entries.next();
            if (!entry.getValue().isDone()) {
                continue;
            }
            Tile tile = entry.getKey();
            Future<TerrainLodMesh> result = entry.getValue();
            entries.remove();
            try {
                TerrainLodMesh mesh = result.get();
                int size = mesh.count() * GPU_BYTES_PER_VERTEX;
                if (reserve(size)) {
                    upload(tile, mesh, size);
                    changed = true;
                }
            } catch (InterruptedException failure) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException("terrain upload interrupted", failure);
            } catch (ExecutionException failure) {
                throw new IllegalStateException("terrain mesh generation failed", failure.getCause());
            }
            remaining--;
        }
        if (changed) {
            selectDrawable();
        }
    }

    private void selectDrawable() {
        drawable.clear();
        for (TerrainLodPlan.Region region : plan.regions()) {
            GpuTile parent = cache.get(region.root());
            boolean complete = region.leaves().stream().allMatch(cache::containsKey);
            if (!complete && parent != null) {
                drawable.add(parent);
            } else {
                for (Tile leaf : region.leaves()) {
                    GpuTile tile = cache.get(leaf);
                    if (tile != null) {
                        drawable.add(tile);
                    }
                }
            }
        }
    }

    private boolean reserve(int bytes) {
        int limit = settings.gpuMiB() * 1024 * 1024;
        Iterator<GpuTile> iterator = cache.values().iterator();
        while (gpuBytes + bytes > limit && iterator.hasNext()) {
            GpuTile candidate = iterator.next();
            if (!desired.contains(candidate.tile())) {
                iterator.remove();
                candidate.buffer().close();
                gpuBytes -= candidate.bytes();
            }
        }
        return gpuBytes + bytes <= limit;
    }

    private void upload(Tile tile, TerrainLodMesh mesh, int bytes) {
        builder.begin(VertexFormat.Mode.TRIANGLES, DefaultVertexFormat.POSITION_COLOR);
        mesh.visit(vertex -> builder.vertex(vertex.x(), vertex.y(), vertex.z())
                .color(vertex.rgb() >> 16 & 255, vertex.rgb() >> 8 & 255, vertex.rgb() & 255, 255).endVertex());
        VertexBuffer buffer = new VertexBuffer(VertexBuffer.Usage.STATIC);
        try {
            buffer.bind();
            buffer.upload(builder.end());
            AABB bounds = new AABB(tile.x(), mesh.bottom(), tile.z(),
                    tile.x() + tile.blocks(), mesh.top() + 0.01, tile.z() + tile.blocks());
            cache.put(tile, new GpuTile(tile, bounds, buffer, bytes));
            gpuBytes += bytes;
        } catch (RuntimeException failure) {
            buffer.close();
            throw failure;
        } finally {
            VertexBuffer.unbind();
        }
    }

    private void draw(WorldRenderContext context, Vec3 eye) {
        visible.clear();
        for (GpuTile gpu : drawable) {
            if (context.frustum().isVisible(gpu.bounds())) {
                visible.add(gpu);
                if (visible.size() >= settings.drawsPerFrame()) {
                    break;
                }
            }
        }
        if (visible.isEmpty()) {
            return;
        }
        ShaderInstance program = shader;
        float light = context.world().getSkyDarken(context.tickDelta());
        program.safeGetUniform("TerrainRadius").set(settings.chunks() * (float) TerrainLodPlan.CHUNK);
        int centreX = view.x() * TerrainLodPlan.CHUNK + TerrainLodPlan.CHUNK / 2;
        int centreZ = view.z() * TerrainLodPlan.CHUNK + TerrainLodPlan.CHUNK / 2;
        GL11.glGetDoublev(GL11.GL_DEPTH_RANGE, depthRange);
        boolean depthTest = GL11.glIsEnabled(GL11.GL_DEPTH_TEST);
        boolean depthWrite = GL11.glGetBoolean(GL11.GL_DEPTH_WRITEMASK);
        boolean blending = GL11.glIsEnabled(GL11.GL_BLEND);
        int sourceRgb = GL11.glGetInteger(GL14.GL_BLEND_SRC_RGB);
        int targetRgb = GL11.glGetInteger(GL14.GL_BLEND_DST_RGB);
        int sourceAlpha = GL11.glGetInteger(GL14.GL_BLEND_SRC_ALPHA);
        int targetAlpha = GL11.glGetInteger(GL14.GL_BLEND_DST_ALPHA);
        int blendEquation = GL11.glGetInteger(GL20.GL_BLEND_EQUATION_RGB);
        int depthFunction = GL11.glGetInteger(GL11.GL_DEPTH_FUNC);
        RenderSystem.enableDepthTest();
        RenderSystem.depthFunc(GL11.GL_LEQUAL);
        RenderSystem.depthMask(true);
        try {
            program.safeGetUniform("ProjMat").set(RenderSystem.getProjectionMatrix());
            program.safeGetUniform("ColorModulator").set(light, light, light, 1);
            program.safeGetUniform("FogColor").set(RenderSystem.getShaderFogColor());
            program.apply();
            RenderSystem.enableBlend();
            RenderSystem.defaultBlendFunc();
            RenderSystem.blendEquation(GL14.GL_FUNC_ADD);
            for (GpuTile tile : visible) {
                if (tile.tile().distance(centreX, centreZ) >= plan.overlap()) {
                    drawTile(context, eye, program, tile);
                }
            }
            // The handoff belt fills uncovered pixels behind native opaque geometry. It cannot
            // paint over vanilla blocks or a ship, even where its sampled surface is higher.
            GL11.glDepthRange(1.0, 1.0);
            RenderSystem.depthMask(false);
            for (int i = visible.size() - 1; i >= 0; i--) {
                GpuTile tile = visible.get(i);
                if (tile.tile().distance(centreX, centreZ) < plan.overlap()) {
                    drawTile(context, eye, program, tile);
                }
            }
        } finally {
            program.clear();
            VertexBuffer.unbind();
            GL11.glDepthRange(depthRange[0], depthRange[1]);
            RenderSystem.depthMask(depthWrite);
            RenderSystem.depthFunc(depthFunction);
            if (!depthTest) {
                RenderSystem.disableDepthTest();
            }
            RenderSystem.blendFuncSeparate(sourceRgb, targetRgb, sourceAlpha, targetAlpha);
            RenderSystem.blendEquation(blendEquation);
            if (blending) {
                RenderSystem.enableBlend();
            } else {
                RenderSystem.disableBlend();
            }
        }
    }

    private void drawTile(WorldRenderContext context, Vec3 eye, ShaderInstance program, GpuTile gpu) {
        float dx = (float) (gpu.tile().x() - eye.x);
        float dz = (float) (gpu.tile().z() - eye.z);
        modelView.set(context.matrixStack().last().pose()).translate(dx, (float) -eye.y, dz);
        var offset = program.getUniform("TerrainOffset");
        var transform = program.getUniform("ModelViewMat");
        offset.set(dx, dz);
        offset.upload();
        transform.set(modelView);
        transform.upload();
        gpu.buffer().bind();
        gpu.buffer().draw();
    }

    private void disable(RuntimeException failure) {
        LOGGER.warn("Distant terrain failed and is disabled until the world or its settings change", failure);
        reset();
        level = Minecraft.getInstance().level;
        failed = true;
    }

    private void reset() {
        for (Future<TerrainLodMesh> future : pending.values()) {
            future.cancel(true);
        }
        pending.clear();
        worker.purge();
        for (GpuTile gpu : cache.values()) {
            gpu.buffer().close();
        }
        cache.clear();
        visible.clear();
        drawable.clear();
        requests = List.<Tile>of().iterator();
        gpuBytes = 0;
        desired = Set.of();
        plan = null;
        view = null;
        source = null;
        level = null;
        failed = false;
    }

    private record View(int x, int z, int vanillaChunks) {
    }

    private record GpuTile(Tile tile, AABB bounds, VertexBuffer buffer, int bytes) {
    }
}
