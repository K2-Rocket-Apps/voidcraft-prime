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
import dev.voidcraft.adapter.vs.client.shield.VsClientShipTransforms;
import dev.voidcraft.client.graphics.LodFrameBudget;
import dev.voidcraft.client.graphics.TerrainLodSettings;
import dev.voidcraft.client.terrain.TerrainFlightPrediction;
import dev.voidcraft.client.terrain.TerrainFlightPrediction.Point;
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
import net.minecraft.world.inventory.InventoryMenu;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.material.FogType;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.joml.Vector3dc;
import org.joml.Vector4f;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL14;
import org.lwjgl.opengl.GL20;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Opaque terrain after vanilla block layers and before entities, with a render-thread-owned VBO cache. */
public final class TerrainLodPass {
    private static final Logger LOGGER = LoggerFactory.getLogger("voidcraft/terrain-lod");
    private static final int MAX_PENDING = 32;
    private static final int QUEUED_LOOKAHEAD = 3;
    private static final int MAX_SPECULATIVE_PENDING = 2;
    private static final int COVERAGE_RESERVE = 2 * 1024 * 1024;
    private static final long UPLOAD_WINDOW_NS = 2_000_000;
    private static final VertexFormat VERTEX_FORMAT = DefaultVertexFormat.POSITION_COLOR_TEX;
    private static final int GPU_BYTES_PER_VERTEX = VERTEX_FORMAT.getVertexSize() + Integer.BYTES;
    private static final List<ResourceLocation> MATERIAL_SPRITES = List.of(
            new ResourceLocation("block/grass_block_top"), new ResourceLocation("block/oak_leaves"),
            new ResourceLocation("block/spruce_leaves"), new ResourceLocation("block/water_still"),
            new ResourceLocation("block/sand"), new ResourceLocation("block/stone"),
            new ResourceLocation("block/snow"), new ResourceLocation("block/red_terracotta"));
    private static final TerrainLodPass PASS = new TerrainLodPass();
    private static ShaderInstance shader;

    private final ThreadPoolExecutor worker = new ThreadPoolExecutor(1, 1, 10, TimeUnit.SECONDS,
            new ArrayBlockingQueue<>(MAX_PENDING), runnable -> {
                Thread thread = new Thread(runnable, "voidcraft-terrain-lod");
                thread.setDaemon(true);
                thread.setPriority(Thread.NORM_PRIORITY - 1);
                return thread;
            });
    private final Map<Tile, MeshRequest> pending = new LinkedHashMap<>();
    private final Map<Tile, GpuTile> cache = new LinkedHashMap<>(64, 0.75f, true);
    private final TerrainFlightPrediction flight = new TerrainFlightPrediction();
    private final LodFrameBudget frameBudget = new LodFrameBudget();
    private final LodGpuTimer gpuTimer = new LodGpuTimer();
    private LodFrameBudget.Decision budget = frameBudget.reset();
    private long frameStart;
    private final List<GpuTile> visible = new ArrayList<>();
    private final BufferBuilder builder =
            new BufferBuilder(TerrainLodMesh.MAX_VERTICES * VERTEX_FORMAT.getVertexSize());
    private final Matrix4f modelView = new Matrix4f();
    private final double[] depthRange = new double[2];
    private TerrainLodSettings settings = TerrainLodSettings.defaults();
    private ClientLevel level;
    private TerrainSource source;
    private View view;
    private TerrainLodPlan plan;
    private Set<Tile> desired = Set.of();
    private List<Tile> forecast = List.of();
    private final Set<Tile> forecastRefused = new HashSet<>();
    private long nextMotionSample;
    private double secondsPerRoot = 0.18;
    private int demandSinceForecast;
    private int speculativeQueued;
    private int speculativeCancelled;
    private int forecastHits;
    private int peakPending;
    private int peakGpuBytes;
    private final Set<Tile> outdated = new HashSet<>();
    private final Set<Tile> prefetched = new HashSet<>();
    private final Map<Tile, GpuTile> replacements = new LinkedHashMap<>();
    private final Set<Tile> affectedNew = new HashSet<>();
    private long sourceRevision;
    private Future<Map<Tile, Long>> savedAudit;
    private long nextSavedAudit;
    private Iterator<Tile> requests = List.<Tile>of().iterator();
    private final List<GpuTile> drawable = new ArrayList<>();
    private final List<Tile> uncovered = new ArrayList<>();
    private final Matrix4f lowerSprites = new Matrix4f();
    private final Matrix4f upperSprites = new Matrix4f();
    private ShaderInstance materialShader;
    private ShaderInstance sourceShader;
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
                        VERTEX_FORMAT, loaded -> shader = loaded);
            } catch (Exception | LinkageError failure) {
                LOGGER.warn("Distant terrain is disabled because its shader failed to load", failure);
            }
        });
        RemoteTerrainSource.registerNetworking();
        ClientTickEvents.END_CLIENT_TICK.register(PASS::tick);
        ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> PASS.reset());
        ClientLifecycleEvents.CLIENT_STOPPING.register(client -> {
            PASS.reset();
            PASS.gpuTimer.close();
            PASS.worker.shutdownNow();
        });
        WorldRenderEvents.START.register(PASS::beginFrame);
        WorldRenderEvents.BEFORE_ENTITIES.register(PASS::render);
        WorldRenderEvents.END.register(PASS::endFrame);
    }

    private void beginFrame(WorldRenderContext context) {
        if (RenderPass.secondary()) {
            return;
        }
        frameStart = 0;
        if (settings.targetFps() > 0 && active(context.camera())) {
            frameStart = System.nanoTime();
            gpuTimer.begin();
        }
    }

    private void endFrame(WorldRenderContext context) {
        if (RenderPass.secondary() || frameStart == 0) {
            return;
        }
        long now = System.nanoTime();
        long gpu = gpuTimer.end(now);
        long cpu = now - frameStart;
        frameStart = 0;
        if (source == null || plan == null) {
            return;
        }
        var previous = budget;
        budget = frameBudget.sample(settings.targetFps(), now, cpu, gpu);
        if (previous.gpuPressure() != budget.gpuPressure()) {
            selectDrawable();
        }
        if (previous.cpuPressure() != budget.cpuPressure()) {
            source.setDuty(budget.duty(settings.samplingDutyPercent()));
        }
    }

    public static LodFrameBudget.Decision adaptiveBudget() {
        return PASS.budget;
    }

    /**
     * The one line the graphics page shows under the distance (Issue #1002): where the ground comes from, or the one
     * reason it is not drawn although the setting is on.
     */
    public static net.minecraft.network.chat.Component status() {
        String key = "screen.voidcraft.menu.graphics.terrain.";
        Minecraft client = Minecraft.getInstance();
        TerrainLodSettings wanted = GraphicsSettingsHolder.get().terrainLod();
        if (wanted.chunks() == 0) {
            return net.minecraft.network.chat.Component.translatable(key + "status.off");
        }
        if (PASS.failed) {
            return net.minecraft.network.chat.Component.translatable(key + "status.failed");
        }
        if (client.level == null || client.getConnection() == null) {
            return net.minecraft.network.chat.Component.translatable(key + "status.world");
        }
        if (wanted.chunks() <= client.options.getEffectiveRenderDistance() + 2) {
            return net.minecraft.network.chat.Component.translatable(key + "status.near");
        }
        if (GraphicsSettingsHolder.effective().shaderFallback() || Minecraft.useShaderTransparency()) {
            return net.minecraft.network.chat.Component.translatable(key + "status.shader");
        }
        TerrainSource open = PASS.source;
        if (open instanceof LocalTerrainSource) {
            return net.minecraft.network.chat.Component.translatable(key + "status.on",
                    net.minecraft.network.chat.Component.translatable(key + "source.local"));
        }
        if (!(open instanceof RemoteTerrainSource remote)) {
            return net.minecraft.network.chat.Component.translatable(
                    RemoteTerrainSource.offered() ? key + "status.waiting" : key + "status.server");
        }
        var info = remote.info();
        if (info == null) {
            return net.minecraft.network.chat.Component.translatable(key + "status.waiting");
        }
        if (info.refusal() != dev.voidcraft.contract.terrain.TerrainPageWire.Refusal.NONE) {
            return net.minecraft.network.chat.Component.translatable(key + "status.dimension",
                    net.minecraft.network.chat.Component.translatable(key + "refusal."
                            + info.refusal().name().toLowerCase(java.util.Locale.ROOT)));
        }
        return net.minecraft.network.chat.Component.translatable(key + "status.on",
                net.minecraft.network.chat.Component.translatable(key + "source.remote"));
    }

    /** @return the pass's line for {@code /voidcraftfar}: which source, and its counters */
    public static String describe() {
        TerrainSource open = PASS.source;
        return "distant terrain #1002: setting=" + PASS.settings.chunks() + " chunks source="
                + (open == null ? "none" : open.getClass().getSimpleName() + " " + open.statistics())
                + " cached=" + PASS.cache.size() + " pending=" + PASS.pending.size() + " failed=" + PASS.failed;
    }

    private void tick(Minecraft client) {
        TerrainLodSettings next = GraphicsSettingsHolder.get().terrainLod();
        if (level != client.level || !next.equals(settings) || sourceShader != shader) {
            reset();
            settings = next;
            level = client.level;
            sourceShader = shader;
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
            var snapshot = client.isLocalServer() && level.dimension() == Level.OVERWORLD
                    ? IntegratedTerrainSnapshot.forServer(client.getSingleplayerServer()) : null;
            if (snapshot != null) {
                source = new LocalTerrainSource(snapshot, settings.samplingDutyPercent(), client.getResourceManager());
            } else if (RemoteTerrainSource.offered()) {
                // A server, another dimension, or a world whose generator the client cannot run (Issue #1002).
                source = RemoteTerrainSource.open(level, settings.chunks());
            }
            if (source != null) {
                sourceRevision = source.sequence();
            }
        }
        if (source != null) {
            source.tick();
        }
    }

    private boolean eligible(Minecraft client) {
        return settings.chunks() > client.options.getEffectiveRenderDistance() + 2 && level != null
                && level == client.level
                && !GraphicsSettingsHolder.effective().shaderFallback() && !Minecraft.useShaderTransparency();
    }

    private static boolean active(Camera camera) {
        Minecraft client = Minecraft.getInstance();
        return shader != null && shader == PASS.sourceShader && PASS.source != null && PASS.source.drawable()
                && !PASS.failed
                && !RenderPass.secondary() && PASS.eligible(client) && camera.isInitialized()
                && camera.getFluidInCamera() == FogType.NONE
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
            float near = projection.perspectiveNear();
            projection.m22(-(far + near) / (far - near));
            projection.m32(-(2 * far * near) / (far - near));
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
        Vec3 camera = context.camera().getPosition();
        if (dev.voidcraft.adapter.fabric.client.warp.WarpCorridorView.blind(
                context.world() == null ? null : context.world().dimension(), camera.x, camera.z)) {
            return; // in the warp corridor: nothing of ordinary space is drawn
        }
        var profiler = Minecraft.getInstance().getProfiler();
        profiler.push("voidcraftTerrainLod");
        try {
            Vec3 eye = context.camera().getPosition();
            int vanilla = Minecraft.getInstance().options.getEffectiveRenderDistance();
            double height = eye.y - source.seaLevel();
            int coverage = TerrainLodPlan.coverageChunks(vanilla, settings.chunks(), height);
            View next = new View(SectionPos.blockToSectionCoord(eye.x), SectionPos.blockToSectionCoord(eye.z),
                    vanilla, coverage, TerrainLodPlan.minimumTileSize(height));
            updatePlan(next);
            updateFlight(context.camera(), eye, height);
            updateSource();
            updateSavedRegions();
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
        plan = TerrainLodPlan.around(view.x(), view.z(), view.vanillaChunks(), view.coverage(), view.minimumTile(),
                wideCoverage(), settings.drawsPerFrame());
        source.interest(view.x(), view.z(), settings.chunks() + 16);
        desired = new HashSet<>(plan.requests());
        prefetched.removeIf(tile -> {
            if (desired.contains(tile) && !outdated.contains(tile)) {
                forecastHits++;
                return true;
            }
            return false;
        });
        affectedNew.retainAll(desired);
        replacements.entrySet().removeIf(entry -> {
            if (desired.contains(entry.getKey())) {
                return false;
            }
            release(entry.getValue());
            return true;
        });
        commitReplacements();
        requests = plan.requests().iterator();
        selectDrawable();
        cancelRequests(tile -> !desired.contains(tile) && !forecast.contains(tile));
    }

    private void updateFlight(Camera camera, Vec3 eye, double height) {
        long now = System.nanoTime();
        boolean allowed = budget.prefetch() && source.prefetchAllowed()
                && plan.regions().size() <= settings.drawsPerFrame();
        List<Tile> next = forecast;
        if (nextMotionSample == 0 || now - nextMotionSample >= 0) {
            nextMotionSample = now + TerrainFlightPrediction.SAMPLE_NS;
            var hull = VsClientShipTransforms.carryingMotion(camera.getEntity()).orElse(null);
            Point at = hull == null ? new Point(eye.x, eye.y, eye.z) : point(hull.position());
            boolean jump = flight.sample(now, hull == null ? Long.MIN_VALUE : hull.shipId(),
                    at, hull == null ? null : point(hull.velocity()));
            if (jump) {
                // The new plan has already fenced the view. Aligned tiles it still needs are valid.
                cancelRequests(tile -> !desired.contains(tile));
                requests = plan.requests().iterator();
                demandSinceForecast = 0;
            }
            Point lead = flight.lead(secondsPerRoot);
            int future = TerrainLodPlan.coverageChunks(
                    view.vanillaChunks(), settings.chunks(), height + lead.y());
            next = allowed ? TerrainFlightPrediction.prefetch(new Point(eye.x, eye.y, eye.z), lead,
                    view.coverage() * TerrainLodPlan.CHUNK, future * TerrainLodPlan.CHUNK, desired, wideCoverage())
                    : List.of();
        } else if (!allowed) {
            next = List.of();
        }
        if (!forecast.equals(next)) {
            forecast = next;
            forecastRefused.retainAll(forecast);
            cancelRequests(tile -> !desired.contains(tile) && !forecast.contains(tile));
        }
    }

    private static Point point(Vector3dc vector) {
        return new Point(vector.x(), vector.y(), vector.z());
    }

    private boolean wideCoverage() {
        return settings.chunks() > TerrainLodPlan.STANDARD_CHUNKS;
    }

    private void cancelRequests(java.util.function.Predicate<Tile> remove) {
        boolean removed = pending.entrySet().removeIf(entry -> {
            if (!remove.test(entry.getKey())) {
                return false;
            }
            if (entry.getValue().future().cancel(true) && entry.getValue().speculative()) {
                speculativeCancelled++;
            }
            return true;
        });
        if (removed) {
            worker.purge();
        }
    }

    private void updateSource() {
        var changes = source.changesAfter(sourceRevision);
        if (sourceRevision == changes.sequence()) {
            return;
        }
        sourceRevision = changes.sequence();
        invalidate(tile -> changes.overflow()
                || changes.chunks().stream().anyMatch(pos -> tile.affectedByChunk(pos.x, pos.z)));
    }

    private void updateSavedRegions() {
        if (savedAudit != null) {
            if (!savedAudit.isDone()) {
                return;
            }
            try {
                Set<Tile> changed = new HashSet<>();
                savedAudit.get().forEach((tile, oldRevision) -> {
                    GpuTile current = cache.get(tile);
                    if (current != null && current.savedRevision() == oldRevision && !outdated.contains(tile)) {
                        changed.add(tile);
                    }
                });
                if (!changed.isEmpty()) {
                    // Fence newly queued neighbors too. They can already see the newer saved edge.
                    invalidate(tile -> changed.contains(tile) || (!cache.containsKey(tile)
                            && changed.stream().anyMatch(tile::touches)));
                }
            } catch (InterruptedException cancelled) {
                Thread.currentThread().interrupt();
            } catch (ExecutionException unavailable) {
                LOGGER.debug("Terrain region check failed", unavailable);
            } finally {
                savedAudit = null;
            }
        }
        long now = System.nanoTime();
        if (cache.isEmpty() || worker.getQueue().size() >= QUEUED_LOOKAHEAD
                || (nextSavedAudit != 0 && now - nextSavedAudit < 0)) {
            return;
        }
        TerrainSource captured = source;
        var expected = new HashMap<Tile, Long>();
        cache.forEach((tile, gpu) -> {
            if (!outdated.contains(tile)) {
                expected.put(tile, gpu.savedRevision());
            }
        });
        if (!expected.isEmpty()) {
            savedAudit = worker.submit(() -> captured.changedSavedRegions(expected));
        }
        nextSavedAudit = now + TimeUnit.SECONDS.toNanos(2);
    }

    private void invalidate(java.util.function.Predicate<Tile> affected) {
        for (Tile tile : cache.keySet()) {
            if (affected.test(tile)) {
                outdated.add(tile);
                prefetched.remove(tile);
            }
        }
        if (outdated.stream().anyMatch(desired::contains)) {
            desired.stream().filter(affected).forEach(affectedNew::add);
        }
        replacements.entrySet().removeIf(entry -> {
            if (!affected.test(entry.getKey())) {
                return false;
            }
            release(entry.getValue());
            return true;
        });
        cancelRequests(affected);
        requests = plan.requests().iterator();
    }

    private void requestTiles() {
        int radius = view.coverage() * TerrainLodPlan.CHUNK;
        boolean safetyReady = !forecast.isEmpty()
                && coveredRadius() >= Math.min(radius, Math.max(plan.overlap() + 256, radius * 3 / 4));
        int limit = budget.pending(settings.pendingMeshes());
        while (pending.size() < limit && worker.getQueue().size() < QUEUED_LOOKAHEAD) {
            Tile ahead = safetyReady ? nextSpeculative() : null;
            if (demandSinceForecast >= 3 && ahead != null) {
                submit(ahead, true);
                demandSinceForecast = 0;
                continue;
            }
            Tile tile = nextDemand();
            if (tile != null) {
                submit(tile, false);
                demandSinceForecast = Math.min(3, demandSinceForecast + 1);
            } else if (ahead != null) {
                submit(ahead, true);
            } else {
                return;
            }
        }
    }

    private Tile nextDemand() {
        while (requests.hasNext()) {
            Tile tile = requests.next();
            if (missing(tile) && source.ready(tile)) {
                return tile;
            }
        }
        return null;
    }

    private Tile nextSpeculative() {
        int count = 0;
        for (Tile tile : pending.keySet()) {
            if (!desired.contains(tile)) {
                count++;
            }
        }
        if (count >= MAX_SPECULATIVE_PENDING) {
            return null;
        }
        for (Tile tile : forecast) {
            if (!desired.contains(tile) && !forecastRefused.contains(tile) && missing(tile)
                    && !outdated.contains(tile) && source.ready(tile)) {
                return tile;
            }
        }
        return null;
    }

    private boolean missing(Tile tile) {
        return (!cache.containsKey(tile) || outdated.contains(tile))
                && !replacements.containsKey(tile) && !pending.containsKey(tile);
    }

    private void submit(Tile tile, boolean speculative) {
        TerrainSource captured = source;
        pending.put(tile, new MeshRequest(worker.submit(() -> captured.mesh(tile, speculative)), speculative));
        peakPending = Math.max(peakPending, pending.size());
        if (speculative) {
            speculativeQueued++;
        }
    }

    private void uploadReady() {
        int uploads = budget.uploads(settings.uploadsPerFrame());
        int remaining = uploads;
        long deadline = System.nanoTime() + UPLOAD_WINDOW_NS;
        boolean changed = false;
        var entries = pending.entrySet().iterator();
        while (remaining > 0 && entries.hasNext()
                && (remaining == uploads || System.nanoTime() - deadline < 0)) {
            var entry = entries.next();
            var result = entry.getValue().future();
            if (!result.isDone()) {
                continue;
            }
            Tile tile = entry.getKey();
            entries.remove();
            try {
                var built = result.get();
                if (tile.coverage()) {
                    secondsPerRoot += 0.2 * (Math.min(2.0, built.workNs() * 1e-9) - secondsPerRoot);
                }
                TerrainLodMesh mesh = built.mesh();
                int size = mesh.count() * GPU_BYTES_PER_VERTEX;
                boolean batch = outdated.contains(tile) || affectedNew.contains(tile);
                if (batch && !reserve(tile, size)) {
                    // If both versions cannot fit, retire the stale group together and use the coverage fallback.
                    discardOutdated();
                    requests = plan.requests().iterator();
                    changed = true;
                }
                if (reserve(tile, size)) {
                    GpuTile next = upload(tile, mesh, size, built.savedRevision());
                    if (outdated.contains(tile) || affectedNew.contains(tile)) {
                        replacements.put(tile, next);
                        changed |= commitReplacements();
                    } else {
                        replace(next);
                        if (entry.getValue().speculative() && !desired.contains(tile)) {
                            prefetched.add(tile);
                        }
                        changed |= desired.contains(tile);
                    }
                } else if (!desired.contains(tile)) {
                    forecastRefused.add(tile);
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

    private boolean commitReplacements() {
        for (Tile tile : outdated) {
            if (desired.contains(tile) && !replacements.containsKey(tile)) {
                return false;
            }
        }
        affectedNew.clear();
        if (replacements.isEmpty()) {
            return false;
        }
        replacements.values().forEach(this::replace);
        replacements.clear();
        return true;
    }

    private void discardOutdated() {
        for (Tile tile : outdated) {
            GpuTile previous = cache.remove(tile);
            prefetched.remove(tile);
            if (previous != null) {
                release(previous);
            }
        }
        outdated.clear();
        commitReplacements();
    }

    private void replace(GpuTile next) {
        GpuTile previous = cache.put(next.tile(), next);
        if (previous != null) {
            release(previous);
        }
        outdated.remove(next.tile());
    }

    private void release(GpuTile tile) {
        tile.buffer().close();
        gpuBytes -= tile.bytes();
    }

    private void selectDrawable() {
        drawable.clear();
        uncovered.clear();
        plan.selectReady(drawLimit(), cache::containsKey, tile -> drawable.add(cache.get(tile)), uncovered::add);
    }

    private int drawLimit() {
        return budget.draws(settings.drawsPerFrame(), plan.regions().size());
    }

    /** Fade into the sky at the completed coverage boundary, even immediately after a teleport. */
    private float coveredRadius(Vec3 eye) {
        float requested = view.coverage() * (float) TerrainLodPlan.CHUNK;
        double closest = (double) requested * requested;
        for (Tile tile : uncovered) {
            closest = Math.min(closest, tile.radialDistanceSquared(eye.x, eye.z));
        }
        return (float) Math.sqrt(closest);
    }

    private boolean reserve(Tile tile, int bytes) {
        int limit = settings.gpuMiB() * 1024 * 1024;
        boolean current = desired.contains(tile);
        if (!current) {
            // At most the bounded forecast is uploaded. Discard the coldest unused meshes before using that space.
            limit -= Math.max(COVERAGE_RESERVE, limit / 8);
        } else if (!tile.coverage() && !outdated.contains(tile)) {
            limit -= COVERAGE_RESERVE;
        }
        if (!current && gpuBytes + bytes > limit) {
            int remaining = gpuBytes + bytes - limit;
            for (GpuTile cached : cache.values()) {
                if (!desired.contains(cached.tile()) && !forecast.contains(cached.tile())) {
                    remaining -= cached.bytes();
                }
            }
            if (remaining > 0) {
                return false;
            }
        }
        evict(bytes, limit, false);
        if (current) {
            evict(bytes, limit, true);
        }
        return gpuBytes + bytes <= limit;
    }

    private void evict(int bytes, int limit, boolean includeForecast) {
        var iterator = cache.values().iterator();
        while (gpuBytes + bytes > limit && iterator.hasNext()) {
            GpuTile candidate = iterator.next();
            if (!desired.contains(candidate.tile()) && (includeForecast || !forecast.contains(candidate.tile()))) {
                iterator.remove();
                outdated.remove(candidate.tile());
                prefetched.remove(candidate.tile());
                release(candidate);
            }
        }
    }

    private GpuTile upload(Tile tile, TerrainLodMesh mesh, int bytes, long savedRevision) {
        builder.begin(VertexFormat.Mode.TRIANGLES, VERTEX_FORMAT);
        mesh.visit(vertex -> builder.vertex(vertex.x(), vertex.y(), vertex.z())
                .color(vertex.rgb() >> 16 & 255, vertex.rgb() >> 8 & 255, vertex.rgb() & 255, 255)
                .uv(vertex.materialsLow(), vertex.materialsHigh()).endVertex());
        VertexBuffer buffer = new VertexBuffer(VertexBuffer.Usage.STATIC);
        try {
            buffer.bind();
            buffer.upload(builder.end());
            AABB bounds = new AABB(tile.x(), mesh.bottom(), tile.z(),
                    tile.x() + tile.blocks(), mesh.top() + 0.01, tile.z() + tile.blocks());
            gpuBytes += bytes;
            peakGpuBytes = Math.max(peakGpuBytes, gpuBytes);
            return new GpuTile(tile, bounds, buffer, bytes, savedRevision);
        } catch (RuntimeException failure) {
            buffer.close();
            throw failure;
        } finally {
            VertexBuffer.unbind();
        }
    }

    private void draw(WorldRenderContext context, Vec3 eye) {
        float radius = coveredRadius(eye);
        if (radius <= plan.overlap()) {
            return;
        }
        visible.clear();
        int limit = drawLimit();
        for (GpuTile gpu : drawable) {
            if (context.frustum().isVisible(gpu.bounds())) {
                visible.add(gpu);
                if (visible.size() >= limit) {
                    break;
                }
            }
        }
        if (visible.isEmpty()) {
            return;
        }
        source.visible(radius);
        ShaderInstance program = shader;
        float light = context.world().getSkyDarken(context.tickDelta());
        program.safeGetUniform("TerrainRadius").set(radius);
        program.safeGetUniform("TerrainSeaLevel").set((float) source.seaLevel());
        program.safeGetUniform("TerrainPatternOrigin").set(patternOffset(eye.x), patternOffset(eye.z));
        applyMaterials(program);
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
        int priorAtlasFilter = 0;
        try {
            program.safeGetUniform("ProjMat").set(RenderSystem.getProjectionMatrix());
            program.safeGetUniform("ColorModulator").set(light, light, light, 1);
            program.safeGetUniform("FogColor").set(RenderSystem.getShaderFogColor());
            program.apply();
            priorAtlasFilter = atlasFilter(GL11.GL_NEAREST_MIPMAP_LINEAR);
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
            if (priorAtlasFilter != 0) {
                atlasFilter(priorAtlasFilter);
            }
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

    private float coveredRadius() {
        return coveredRadius(new Vec3(view.x() * TerrainLodPlan.CHUNK + 8, 0, view.z() * TerrainLodPlan.CHUNK + 8));
    }

    private static int atlasFilter(int filter) {
        int activeTexture = GL11.glGetInteger(GL13.GL_ACTIVE_TEXTURE);
        RenderSystem.activeTexture(GL13.GL_TEXTURE0);
        try {
            int prior = GL11.glGetTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER);
            if (prior != filter && GL11.glGetTexParameteri(GL11.GL_TEXTURE_2D, GL12.GL_TEXTURE_MAX_LEVEL) > 0) {
                GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER, filter);
                return prior;
            }
            return 0;
        } finally {
            RenderSystem.activeTexture(activeTexture);
        }
    }

    private static float patternOffset(double position) {
        return (float) (position - 4096.0 * Math.floor(position / 4096.0));
    }

    private void applyMaterials(ShaderInstance program) {
        if (program == materialShader) {
            return;
        }
        Minecraft client = Minecraft.getInstance();
        var atlas = client.getTextureAtlas(InventoryMenu.BLOCK_ATLAS);
        Vector4f bounds = new Vector4f();
        for (int i = 0; i < MATERIAL_SPRITES.size(); i++) {
            var sprite = atlas.apply(MATERIAL_SPRITES.get(i));
            bounds.set(sprite.getU0(), sprite.getV0(), sprite.getU1(), sprite.getV1());
            (i < 4 ? lowerSprites : upperSprites).setColumn(i % 4, bounds);
        }
        program.safeGetUniform("TerrainSpritesLow").set(lowerSprites);
        program.safeGetUniform("TerrainSpritesHigh").set(upperSprites);
        program.setSampler("BlockAtlas", client.getTextureManager().getTexture(InventoryMenu.BLOCK_ATLAS));
        materialShader = program;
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
        budget = frameBudget.reset();
        gpuTimer.reset();
        frameStart = 0;
        if (source != null) {
            source.clearInterest();
            LOGGER.info("Terrain cache {}", source.statistics());
            LOGGER.info("Terrain streaming queued={} cancelled={} forecastHits={} peakPending={} peakVboBytes={}",
                    speculativeQueued, speculativeCancelled, forecastHits, peakPending, peakGpuBytes);
            source.close();
        }
        if (savedAudit != null) {
            savedAudit.cancel(true);
            savedAudit = null;
        }
        nextSavedAudit = 0;
        cancelRequests(tile -> true);
        for (GpuTile gpu : cache.values()) {
            gpu.buffer().close();
        }
        cache.clear();
        replacements.values().forEach(this::release);
        replacements.clear();
        affectedNew.clear();
        outdated.clear();
        visible.clear();
        drawable.clear();
        uncovered.clear();
        requests = List.<Tile>of().iterator();
        gpuBytes = 0;
        desired = Set.of();
        forecast = List.of();
        forecastRefused.clear();
        flight.reset();
        nextMotionSample = 0;
        demandSinceForecast = 0;
        secondsPerRoot = 0.18;
        speculativeQueued = 0;
        speculativeCancelled = 0;
        forecastHits = 0;
        peakPending = 0;
        peakGpuBytes = 0;
        prefetched.clear();
        plan = null;
        view = null;
        source = null;
        level = null;
        failed = false;
    }

    private record View(int x, int z, int vanillaChunks, int coverage, int minimumTile) {
    }

    private record MeshRequest(Future<TerrainSource.MeshResult> future, boolean speculative) { }

    private record GpuTile(Tile tile, AABB bounds, VertexBuffer buffer, int bytes, long savedRevision) {
    }
}
