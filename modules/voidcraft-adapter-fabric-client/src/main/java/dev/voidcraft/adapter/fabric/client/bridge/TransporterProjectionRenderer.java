package dev.voidcraft.adapter.fabric.client.bridge;

import com.mojang.blaze3d.platform.GlStateManager;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.PoseStack;
import dev.voidcraft.adapter.fabric.bridge.BridgeRegistrations;
import dev.voidcraft.adapter.fabric.bridge.BridgeStationBlockEntity;
import dev.voidcraft.adapter.fabric.client.ship.ClientBlock;
import dev.voidcraft.adapter.fabric.client.ship.ClientShips;
import dev.voidcraft.adapter.fabric.client.transporter.TransporterClient;
import dev.voidcraft.client.transporter.HoloOrbitCamera;
import dev.voidcraft.model.space.BlockRegion;
import dev.voidcraft.model.transporter.TransporterHoloMode;
import dev.voidcraft.model.transporter.TransporterProjectionView;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import net.fabricmc.fabric.api.client.rendering.v1.BlockEntityRendererRegistry;
import net.fabricmc.fabric.api.client.rendering.v1.WorldRenderContext;
import net.fabricmc.fabric.api.client.rendering.v1.WorldRenderEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.ShaderInstance;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderer;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL14;

/**
 * The hologram that floats over every Transporter Operations console (ADR-0152 Amendment 6, plan sections 6.1, 6.7
 * and 6.10). The console's renderer only notes where it stands this frame, in her own ship's transform; after the
 * world's translucent pass the nearest {@value #MAX_DRAWN} are drawn, tested against the world's depth and writing
 * none, additive, so a bulkhead between the eye and the console hides it.
 *
 * <p>What each draws is what the server sent this client for that console: the operator's chosen ship and their
 * camera, mirrored with damping (the operator and their crew), or the console's own ship as a still schematic
 * (anyone else). A console nobody holds shows its own ship, turning slowly, as an outsider would see it.
 */
public final class TransporterProjectionRenderer implements BlockEntityRenderer<BridgeStationBlockEntity> {

    /** The most projections drawn in one frame. */
    public static final int MAX_DRAWN = 2;
    /** How long the miniature is, metres. */
    public static final double SIZE_METRES = 1.3;
    /** How far above the console's cell its keel floats, blocks. */
    public static final double LIFT = 1.2;
    /** How fast an idle projection turns, radians a second. */
    public static final double IDLE_TURN = 0.25;
    /** A projector table's miniature (plan section 5.7): nearly its 3-cell volume across, metres. */
    public static final double TABLE_SIZE_METRES = 2.75;
    /** How far above a table's cell its keel floats, blocks: just over its glass top. */
    public static final double TABLE_LIFT = 0.95;

    /**
     * Where and how large one projection is drawn: over its console, or over the table bound to it.
     *
     * @param dx the table's offset from the console, cells (0 over the console)
     * @param dy the same
     * @param dz the same
     * @param size the miniature's longest side, metres
     * @param lift how far above the cell its keel floats
     * @param height the most the miniature may stand, metres
     */
    record Stage(int dx, int dy, int dz, double size, double lift, double height) {
        static final Stage CONSOLE = new Stage(0, 0, 0, SIZE_METRES, LIFT, Double.POSITIVE_INFINITY);

        /**
         * @param view what the server sent
         * @return the stage the view is drawn on
         */
        static Stage of(TransporterProjectionView view) {
            return view.table().map(table -> new Stage(table.x() - view.x(), table.y() - view.y(),
                    table.z() - view.z(), TABLE_SIZE_METRES, TABLE_LIFT, (table.capital() ? 3 : 2) * 0.92))
                    .orElse(CONSOLE);
        }
    }

    /** This frame's consoles; the last pose a console is drawn with wins, so a shadow pass drawn first is replaced. */
    private static final Map<ClientBlock, Pending> PENDING = new LinkedHashMap<>();
    private static final Map<ClientBlock, HoloOrbitCamera> MIRRORS = new HashMap<>();
    private static final Matrix4f IDENTITY = new Matrix4f();
    private static long lastNanos;

    /** Registers the renderer and its draw pass; once. */
    public static void registerAll() {
        BlockEntityRendererRegistry.register(BridgeRegistrations.transporterConsoleBlockEntityType(),
                context -> new TransporterProjectionRenderer());
        WorldRenderEvents.START.register(context -> PENDING.clear());
        WorldRenderEvents.AFTER_TRANSLUCENT.register(TransporterProjectionRenderer::drawAll);
    }

    /** Forgets every mirrored camera: a disconnect. */
    public static void release() {
        PENDING.clear();
        MIRRORS.clear();
    }

    @Override
    public void render(BridgeStationBlockEntity console, float partialTick, PoseStack poses,
            MultiBufferSource buffers, int light, int overlay) {
        if (console.getLevel() instanceof ClientLevel level && PENDING.size() < 64) {
            Matrix4f pose = new Matrix4f(poses.last().pose());
            Vector3f at = pose.transformPosition(new Vector3f(0.5f, 0.5f, 0.5f));
            ClientBlock block = new ClientBlock(level, console.getBlockPos());
            PENDING.put(block, new Pending(block, pose, at.lengthSquared()));
        }
    }

    @Override
    public boolean shouldRenderOffScreen(BridgeStationBlockEntity console) {
        return true;
    }

    private static void drawAll(WorldRenderContext context) {
        long now = System.nanoTime();
        double seconds = lastNanos == 0L ? 0.0 : Math.min(0.25, (now - lastNanos) / 1.0e9);
        lastNanos = now;
        ClientLevel level = Minecraft.getInstance().level;
        if (PENDING.isEmpty() || level == null) {
            MIRRORS.clear();
            return;
        }
        boolean reduced = AccessibilityHolder.get().motionReduced();
        List<Pending> nearest = new ArrayList<>(PENDING.values());
        nearest.sort(Comparator.comparingDouble(Pending::distanceSquared));
        Matrix4f projection = RenderSystem.getProjectionMatrix();
        for (Pending pending : nearest.subList(0, Math.min(MAX_DRAWN, nearest.size()))) {
            if (!pending.block().current(level)) {
                continue;
            }
            Optional<Long> owner = pending.block().owner();
            if (owner.isEmpty()) {
                continue;
            }
            Optional<TransporterProjectionView> told = TransporterClient.projectionAt(owner.get(),
                    pending.block().pos());
            HoloOrbitCamera camera = MIRRORS.computeIfAbsent(pending.block(), block -> new HoloOrbitCamera());
            long drawn;
            TransporterHoloMode mode;
            Stage stage = told.map(Stage::of).orElse(Stage.CONSOLE);
            if (told.isPresent()) {
                TransporterProjectionView view = told.get();
                camera.mirror(view.camera().yaw(), view.camera().pitch(), view.camera().zoom(), seconds, reduced);
                drawn = view.drawnShip();
                mode = view.camera().mode();
            } else {
                if (!reduced) {
                    camera.orbit(IDLE_TURN * seconds, 0);
                }
                drawn = owner.get();
                mode = TransporterHoloMode.TECHNICAL;
            }
            // Plan sections 5.6 and 5.7: the aperture ring, idle-dim, lit in a session, brighter while an operation
            // runs, red after a refusal; when a table draws the hologram the console shows this ring only.
            boolean fault = told.map(TransporterProjectionView::fault).orElse(false);
            boolean running = told.flatMap(TransporterProjectionView::stage).isPresent();
            float ringAlpha = told.isEmpty() ? 0.3f : running ? 0.95f : 0.6f;
            apertureRing(pending.pose(), fault, ringAlpha);
            Optional<ClientLevel> storage = ClientShips.engine().storageLevel(level, drawn);
            if (storage.isPresent()) {
                draw(storage.get(), drawn, new Matrix4f(pending.pose()).translate(stage.dx(), stage.dy(), stage.dz()),
                        projection, camera, mode, stage);
            }
        }
        if (!MIRRORS.isEmpty()) {
            MIRRORS.keySet().retainAll(PENDING.keySet());
        }
    }

    private static void draw(ClientLevel level, long ship, Matrix4f consolePose, Matrix4f projection,
            HoloOrbitCamera camera, TransporterHoloMode mode, Stage stage) {
        if (mode == TransporterHoloMode.PHYSICAL && drawPhysical(level, ship, consolePose, projection, camera, stage)) {
            return;
        }
        ShipHologram hologram = TransporterHologramCache.of(ship);
        hologram.update(level);
        Optional<HologramBuffers> mesh = hologram.mesh();
        BlockRegion extent = hologram.extent();
        if (mesh.isEmpty() || extent == null) {
            return;
        }
        double sizeX = extent.max().x() - extent.min().x() + 1.0;
        double sizeY = extent.max().y() - extent.min().y() + 1.0;
        double sizeZ = extent.max().z() - extent.min().z() + 1.0;
        float scale = scaleFor(stage, camera, sizeX, sizeY, sizeZ);
        HologramBuffers buffers = mesh.get();
        Matrix4f modelView = new Matrix4f(consolePose)
                .translate(0.5f, (float) (stage.lift() + sizeY * scale / 2.0), 0.5f)
                .rotateY((float) camera.yaw())
                .rotateX((float) (camera.pitch() * 0.5))
                .scale(scale)
                .translate((float) (buffers.origin().x() - (extent.min().x() + sizeX / 2.0)),
                        (float) (buffers.origin().y() - (extent.min().y() + sizeY / 2.0)),
                        (float) (buffers.origin().z() - (extent.min().z() + sizeZ / 2.0)));
        ShaderInstance shader = GameRenderer.getPositionColorShader();
        if (shader == null) {
            return;
        }
        if (shader.MODEL_VIEW_MATRIX != null) {
            shader.MODEL_VIEW_MATRIX.set(modelView);
        }
        if (shader.PROJECTION_MATRIX != null) {
            shader.PROJECTION_MATRIX.set(projection);
        }
        if (shader.COLOR_MODULATOR != null) {
            if (mode == TransporterHoloMode.TECHNICAL) {
                shader.COLOR_MODULATOR.set(0.55f, 0.95f, 1.0f, 0.55f);
            } else {
                shader.COLOR_MODULATOR.set(0.95f, 0.95f, 1.0f, 0.6f);
            }
        }
        shader.apply();
        try {
            RenderSystem.disableCull();
            RenderSystem.enableDepthTest();
            RenderSystem.depthFunc(GL11.GL_LEQUAL);
            RenderSystem.depthMask(false);
            RenderSystem.enableBlend();
            RenderSystem.blendEquation(GL14.GL_FUNC_ADD);
            RenderSystem.blendFunc(GlStateManager.SourceFactor.SRC_ALPHA, GlStateManager.DestFactor.ONE);
            buffers.drawFaces();
        } finally {
            shader.clear();
            RenderSystem.depthMask(true);
            RenderSystem.enableCull();
            RenderSystem.defaultBlendFunc();
            RenderSystem.disableBlend();
            if (shader.MODEL_VIEW_MATRIX != null) {
                shader.MODEL_VIEW_MATRIX.set(IDENTITY);
            }
        }
    }

    /** Physical mode over the console: her blocks' own textures, a solid miniature (ADR-0152 Amendment 7). */
    private static boolean drawPhysical(ClientLevel level, long ship, Matrix4f consolePose, Matrix4f projection,
            HoloOrbitCamera camera, Stage stage) {
        PhysicalHologram physical = PhysicalHologram.of(ship);
        physical.update(level);
        BlockRegion extent = physical.extent();
        if (extent == null) {
            return false;
        }
        double sizeX = extent.max().x() - extent.min().x() + 1.0;
        double sizeY = extent.max().y() - extent.min().y() + 1.0;
        double sizeZ = extent.max().z() - extent.min().z() + 1.0;
        float scale = scaleFor(stage, camera, sizeX, sizeY, sizeZ);
        Matrix4f modelView = new Matrix4f(consolePose)
                .translate(0.5f, (float) (stage.lift() + sizeY * scale / 2.0), 0.5f)
                .rotateY((float) camera.yaw())
                .rotateX((float) (camera.pitch() * 0.5))
                .scale(scale)
                .translate((float) (-sizeX / 2.0), (float) (-sizeY / 2.0), (float) (-sizeZ / 2.0));
        boolean drawn = physical.draw(modelView, projection, 0.92f, false);
        RenderSystem.enableCull();
        if (drawn) {
            double top = stage.lift() + sizeY * scale;
            double radius = Math.max(sizeX, sizeZ) * scale / 2.0;
            projectorCone(consolePose, Math.min(1.02, stage.lift() - 0.05), top, radius);
        }
        return drawn;
    }

    /** Segments round the projector's cone. */
    static final int CONE_SEGMENTS = 24;
    /** The cone's strength at the aperture; it fades to nothing at the miniature's top. */
    static final float CONE_ALPHA = 0.14f;

    /**
     * Plan section 6.4 step 7, in the world pass only: a soft cone of light from the projector's aperture widening to
     * the miniature, added over the world and writing no depth.
     *
     * @param pose the stage's pose, its cell's lowest corner at the origin
     * @param apex the aperture's height in the cell
     * @param top the miniature's top
     * @param radius the cone's radius there
     */
    private static void projectorCone(Matrix4f pose, double apex, double top, double radius) {
        PoseStack modelView = RenderSystem.getModelViewStack();
        modelView.pushPose();
        try {
            modelView.setIdentity();
            modelView.mulPoseMatrix(pose);
            RenderSystem.applyModelViewMatrix();
            RenderSystem.setShader(GameRenderer::getPositionColorShader);
            RenderSystem.enableBlend();
            RenderSystem.blendFunc(GlStateManager.SourceFactor.SRC_ALPHA, GlStateManager.DestFactor.ONE);
            RenderSystem.depthMask(false);
            RenderSystem.disableCull();
            com.mojang.blaze3d.vertex.BufferBuilder buffer = com.mojang.blaze3d.vertex.Tesselator.getInstance()
                    .getBuilder();
            buffer.begin(com.mojang.blaze3d.vertex.VertexFormat.Mode.TRIANGLES,
                    com.mojang.blaze3d.vertex.DefaultVertexFormat.POSITION_COLOR);
            for (int i = 0; i < CONE_SEGMENTS; i++) {
                double a0 = 2.0 * Math.PI * i / CONE_SEGMENTS;
                double a1 = 2.0 * Math.PI * (i + 1) / CONE_SEGMENTS;
                buffer.vertex(0.5, apex, 0.5).color(0.45f, 0.9f, 1.0f, CONE_ALPHA).endVertex();
                buffer.vertex(0.5 + radius * Math.cos(a0), top, 0.5 + radius * Math.sin(a0))
                        .color(0.45f, 0.9f, 1.0f, 0f).endVertex();
                buffer.vertex(0.5 + radius * Math.cos(a1), top, 0.5 + radius * Math.sin(a1))
                        .color(0.45f, 0.9f, 1.0f, 0f).endVertex();
            }
            com.mojang.blaze3d.vertex.BufferUploader.drawWithShader(buffer.end());
        } finally {
            RenderSystem.enableCull();
            RenderSystem.depthMask(true);
            RenderSystem.defaultBlendFunc();
            RenderSystem.disableBlend();
            modelView.popPose();
            RenderSystem.applyModelViewMatrix();
        }
    }

    /** The miniature's scale: its longest side the stage's size, zoomed, and no taller than the stage's volume. */
    static float scaleFor(Stage stage, HoloOrbitCamera camera, double sizeX, double sizeY, double sizeZ) {
        double zoom = Math.max(0.6, Math.min(1.6, camera.zoom()));
        double scale = stage.size() * zoom / Math.max(sizeX, Math.max(sizeY, sizeZ));
        return (float) Math.min(scale, stage.height() / Math.max(1.0, sizeY));
    }

    /**
     * The ring over the console's projector aperture (plan section 5.6): cyan, or red after a refusal, at the strength
     * its state gives. While a table draws the hologram it is all the console shows (plan section 5.7).
     */
    private static void apertureRing(Matrix4f consolePose, boolean fault, float alpha) {
        PoseStack modelView = RenderSystem.getModelViewStack();
        modelView.pushPose();
        try {
            modelView.setIdentity();
            modelView.mulPoseMatrix(consolePose);
            RenderSystem.applyModelViewMatrix();
            RenderSystem.setShader(GameRenderer::getPositionColorShader);
            RenderSystem.enableBlend();
            RenderSystem.depthMask(false);
            com.mojang.blaze3d.vertex.BufferBuilder buffer = com.mojang.blaze3d.vertex.Tesselator.getInstance()
                    .getBuilder();
            buffer.begin(com.mojang.blaze3d.vertex.VertexFormat.Mode.DEBUG_LINE_STRIP,
                    com.mojang.blaze3d.vertex.DefaultVertexFormat.POSITION_COLOR);
            for (int i = 0; i <= 24; i++) {
                double angle = 2.0 * Math.PI * i / 24;
                buffer.vertex(0.5 + 0.22 * Math.cos(angle), 1.05, 0.5 + 0.22 * Math.sin(angle))
                        .color(fault ? 1.0f : 0.45f, fault ? 0.3f : 0.95f, fault ? 0.25f : 1.0f, alpha).endVertex();
            }
            com.mojang.blaze3d.vertex.BufferUploader.drawWithShader(buffer.end());
        } finally {
            RenderSystem.depthMask(true);
            RenderSystem.disableBlend();
            modelView.popPose();
            RenderSystem.applyModelViewMatrix();
        }
    }

    private record Pending(ClientBlock block, Matrix4f pose, double distanceSquared) {
    }
}
