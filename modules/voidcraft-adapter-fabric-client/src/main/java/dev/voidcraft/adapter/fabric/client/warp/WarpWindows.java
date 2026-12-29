package dev.voidcraft.adapter.fabric.client.warp;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.BufferUploader;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.Tesselator;
import com.mojang.blaze3d.vertex.VertexFormat;
import dev.voidcraft.adapter.fabric.client.render.RenderPass;
import dev.voidcraft.adapter.fabric.hull.HullRegistrations;
import dev.voidcraft.adapter.fabric.warp.WarpCoilBlock;
import dev.voidcraft.adapter.vs.client.shield.VsClientShipTransforms;
import dev.voidcraft.model.space.BlockRegion;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;
import net.fabricmc.fabric.api.client.rendering.v1.WorldRenderContext;
import net.fabricmc.fabric.api.resource.ResourceManagerHelper;
import net.fabricmc.fabric.api.resource.ResourceReloadListenerKeys;
import net.fabricmc.fabric.api.resource.SimpleSynchronousResourceReloadListener;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.client.renderer.block.model.BakedQuad;
import net.minecraft.client.renderer.texture.TextureAtlas;
import net.minecraft.client.resources.model.BakedModel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.SectionPos;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.PackType;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4dc;
import org.joml.Matrix4f;
import org.joml.Vector3d;

/**
 * A warping hull's windows. In the Movie her lamps shine flat and bright whatever light falls on her; their texture
 * here is mostly dark casing, so the light on the finished picture ({@link WarpLight}) cannot tell them from plating.
 * Her lamp blocks are looked up instead, once every few seconds and a few chunk sections a frame, and their outer faces
 * drawn over her with their own texture, shining: a flat pane of light hid the block from anyone near enough to see it.
 * A coil's texture follows its glow and charge, which change between two looks, so each coil face keeps the block state
 * its skin was taken from and takes it again when the block has changed. A resource reload (F3+T) bakes every model
 * anew, so what was found is dropped then. Render thread only.
 */
final class WarpWindows {

    private static final float[] LAMP = {1f, 0.99f, 0.94f};
    private static final float[] COIL = {0.62f, 0.8f, 1f};
    /** How much brighter than its own texture a lamp shines. */
    private static final float SHINE = 1.7f;
    /** The ints of one vertex of a baked quad, and where its texture coordinates are in them. */
    private static final int VERTEX_INTS = 8;
    private static final int VERTEX_U = 4;
    /** A block this bright, and solid, is a lamp whatever it is made of. */
    private static final int LAMP_LIGHT = 12;
    private static final int SECTIONS_A_FRAME = 24;
    /** While her outline is measured too, which looks at every block. */
    private static final int MEASURED_A_FRAME = 4;
    private static final int MOST_FACES = 6_000;
    private static final long FRESH_NANOS = 10_000_000_000L;
    /** How far over the block's own face the pane is drawn, metres. */
    private static final double OVER = 0.012;

    private static final Map<Long, Panes> SHIPS = new HashMap<>();
    /** Ships whose windows are remembered; past it all are looked up afresh. */
    private static final int MOST_SHIPS = 32;

    private WarpWindows() {
    }

    /** One ship's lamp faces: x, y, z and side of each in her own space, plus which are coils; and what each wears. */
    private static final class Panes {
        private int[] faces = new int[0];
        private int count;
        private BakedQuad[] skins = new BakedQuad[0];
        /** The block state each skin was taken from; a coil's is compared with its block's at every draw. */
        private BlockState[] worn = new BlockState[0];
        private int[] found = new int[256];
        private final List<BakedQuad> foundSkins = new ArrayList<>();
        private final List<BlockState> foundWorn = new ArrayList<>();
        private int foundCount;
        private int section;
        private boolean looking = true;
        /** Her outline, measured the first time through, and the box it was measured in. */
        private dev.voidcraft.client.warp.ShipOutline measuring;
        private BlockRegion measured;
        private float[] outline;
        private boolean solid;
        private long since = System.nanoTime();
    }

    static void clear() {
        SHIPS.clear();
    }

    /**
     * Forgets every ship's faces on a resource reload (F3+T): their skins are quads of the models as they were baked,
     * whose texture coordinates point into the block atlas as it was stitched. After the models are, so a look begun
     * at once takes the new ones. Called once at client start.
     */
    static void register() {
        ResourceManagerHelper.get(PackType.CLIENT_RESOURCES).registerReloadListener(
                new SimpleSynchronousResourceReloadListener() {
                    @Override
                    public ResourceLocation getFabricId() {
                        return new ResourceLocation("voidcraft", "warp_windows");
                    }

                    @Override
                    public java.util.Collection<ResourceLocation> getFabricDependencies() {
                        return List.of(ResourceReloadListenerKeys.MODELS);
                    }

                    @Override
                    public void onResourceManagerReload(ResourceManager manager) {
                        Minecraft.getInstance().execute(() -> {
                            WarpWindows.clear();
                            WarpHullModel.clear();
                        });
                    }
                });
    }

    /**
     * The skin a face is to be drawn in: the one kept for it while its block is the state it was taken from, else the
     * block's own now, which is kept with that state for the frames after.
     *
     * @param kept the state each face's skin was taken from; changed in place
     * @param skins each face's skin; changed in place
     * @param face which face
     * @param now its block's state now
     * @param wear the skin a state wears on that face, or null for none
     * @return the skin to draw, or null to draw nothing there
     */
    static <S, Q> Q current(S[] kept, Q[] skins, int face, S now, Function<? super S, ? extends Q> wear) {
        if (kept[face] != now) {
            kept[face] = now;
            skins[face] = wear.apply(now);
        }
        return skins[face];
    }

    /** What a coil wears on one side now: its model's first quad there, or null when it is no longer a coil. */
    private static BakedQuad coilSkin(BlockState state, Direction out) {
        if (!(state.getBlock() instanceof WarpCoilBlock)) {
            return null;
        }
        List<BakedQuad> worn = Minecraft.getInstance().getBlockRenderer().getBlockModel(state)
                .getQuads(state, out, RandomSource.create(42L));
        return worn.isEmpty() ? null : worn.get(0);
    }

    /**
     * Draws her windows where she is drawn this frame.
     *
     * @param context the frame
     * @param level the client level
     * @param ship the ship, null when her hull is not loaded
     * @param amount how much of the warp's light is on her, 0 to 1
     */
    static void draw(WorldRenderContext context, Level level, Long ship, double amount) {
        if (ship == null || amount <= 0.004 || RenderPass.secondary() || !WarpLight.ready()) {
            return;
        }
        Optional<Matrix4dc> toWorld = WarpHullModel.toWorld(level, ship);
        Optional<BlockRegion> extent = VsClientShipTransforms.blockExtent(level, ship);
        if (toWorld.isEmpty() || extent.isEmpty()) {
            return;
        }
        if (SHIPS.size() >= MOST_SHIPS && !SHIPS.containsKey(ship)) {
            SHIPS.clear();
        }
        Panes panes = SHIPS.computeIfAbsent(ship, id -> new Panes());
        look(level, extent.get(), panes);
        if (panes.count == 0) {
            return;
        }
        Vec3 camera = context.camera().getPosition();
        Matrix4f pose = context.matrixStack().last().pose();
        float alpha = (float) Math.min(1, amount);
        BufferBuilder buffer = Tesselator.getInstance().getBuilder();
        RenderSystem.enableDepthTest();
        // From a hundred metres off the depth buffer cannot tell the pane from the block it lies on. Only a few steps
        // of it: one step is 5 cm at two hundred metres, and thirty of them drew the ceiling lights through the deck.
        RenderSystem.polygonOffset(-1f, -4f);
        RenderSystem.enablePolygonOffset();
        RenderSystem.depthMask(false);
        RenderSystem.disableCull();
        RenderSystem.enableBlend();
        RenderSystem.defaultBlendFunc();
        RenderSystem.setShader(GameRenderer::getPositionTexColorShader);
        RenderSystem.setShaderTexture(0, TextureAtlas.LOCATION_BLOCKS);
        RenderSystem.setShaderColor(SHINE, SHINE, SHINE, 1f);
        buffer.begin(VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION_TEX_COLOR);
        try {
            Vector3d p = new Vector3d();
            BlockPos.MutableBlockPos at = new BlockPos.MutableBlockPos();
            for (int i = 0; i < panes.count; i++) {
                int side = panes.faces[i * 4 + 3];
                float[] colour = side >= 6 ? COIL : LAMP;
                Direction out = Direction.from3DDataValue(side % 6);
                BakedQuad wears = panes.skins[i];
                if (side >= 6) {
                    // A coil's glow and charge change its texture: one lookup a coil face a frame, no block hook.
                    BlockState now = level.getBlockState(
                            at.set(panes.faces[i * 4], panes.faces[i * 4 + 1], panes.faces[i * 4 + 2]));
                    wears = current(panes.worn, panes.skins, i, now, state -> coilSkin(state, out));
                    if (wears == null) {
                        continue;
                    }
                }
                int[] skin = wears.getVertices();
                for (int corner = 0; corner < 4; corner++) {
                    int v = corner * VERTEX_INTS;
                    p.set(panes.faces[i * 4] + Float.intBitsToFloat(skin[v]) + out.getStepX() * OVER,
                            panes.faces[i * 4 + 1] + Float.intBitsToFloat(skin[v + 1]) + out.getStepY() * OVER,
                            panes.faces[i * 4 + 2] + Float.intBitsToFloat(skin[v + 2]) + out.getStepZ() * OVER);
                    toWorld.get().transformPosition(p);
                    buffer.vertex(pose, (float) (p.x - camera.x), (float) (p.y - camera.y), (float) (p.z - camera.z))
                            .uv(Float.intBitsToFloat(skin[v + VERTEX_U]), Float.intBitsToFloat(skin[v + VERTEX_U + 1]))
                            .color(colour[0], colour[1], colour[2], alpha).endVertex();
                }
            }
        } finally {
            BufferUploader.drawWithShader(buffer.end());
            RenderSystem.setShaderColor(1f, 1f, 1f, 1f);
            RenderSystem.polygonOffset(0f, 0f);
            RenderSystem.disablePolygonOffset();
            RenderSystem.depthMask(true);
            RenderSystem.enableCull();
            RenderSystem.disableBlend();
        }
    }

    /**
     * @param level the client level
     * @param ship the ship, null when her hull is not loaded
     * @param hull her hull
     * @return her outline, bow first ({@link dev.voidcraft.client.warp.ShipOutline#slices}); her whole box until her
     *     blocks have been gone through
     */
    static float[] outline(Level level, Long ship, WarpHull hull) {
        if (ship != null && level != null) {
            Optional<BlockRegion> extent = VsClientShipTransforms.blockExtent(level, ship);
            if (extent.isPresent()) {
                Panes panes = SHIPS.computeIfAbsent(ship, id -> new Panes());
                if (panes.outline == null) {
                    look(level, extent.get(), panes);
                }
                if (panes.outline != null) {
                    return panes.outline;
                }
            }
        }
        double[] s = hull.size();
        return new dev.voidcraft.client.warp.ShipOutline((int) Math.max(1, Math.round(s[0])),
                (int) Math.max(1, Math.round(s[1])), (int) Math.max(1, Math.round(s[2]))).slices();
    }

    /** Goes on looking for her lamps, a few sections at a time; what was found last is drawn until it is done. */
    private static void look(Level level, BlockRegion box, Panes panes) {
        if (!panes.looking) {
            if (System.nanoTime() - panes.since < FRESH_NANOS) {
                return;
            }
            panes.looking = true;
            panes.section = 0;
            panes.foundCount = 0;
            panes.foundSkins.clear();
            panes.foundWorn.clear();
        }
        if (panes.section == 0) {
            panes.measuring = panes.outline != null && box.equals(panes.measured) ? null
                    : new dev.voidcraft.client.warp.ShipOutline(box.max().x() - box.min().x() + 1,
                            box.max().y() - box.min().y() + 1, box.max().z() - box.min().z() + 1);
            panes.measured = box;
            panes.solid = false;
        }
        int most = panes.measuring == null ? SECTIONS_A_FRAME : MEASURED_A_FRAME;
        int x0 = SectionPos.blockToSectionCoord(box.min().x());
        int y0 = SectionPos.blockToSectionCoord(box.min().y());
        int z0 = SectionPos.blockToSectionCoord(box.min().z());
        int nx = SectionPos.blockToSectionCoord(box.max().x()) - x0 + 1;
        int ny = SectionPos.blockToSectionCoord(box.max().y()) - y0 + 1;
        int nz = SectionPos.blockToSectionCoord(box.max().z()) - z0 + 1;
        int all = nx * ny * nz;
        for (int n = 0; n < most && panes.section < all; n++, panes.section++) {
            int s = panes.section;
            section(level, x0 + s % nx, y0 + s / nx % ny, z0 + s / (nx * ny), panes);
        }
        if (panes.section >= all) {
            panes.faces = java.util.Arrays.copyOf(panes.found, panes.foundCount * 4);
            panes.skins = panes.foundSkins.toArray(new BakedQuad[0]);
            panes.worn = panes.foundWorn.toArray(new BlockState[0]);
            panes.count = panes.foundCount;
            panes.looking = false;
            if (panes.measuring != null && panes.solid) {
                panes.outline = panes.measuring.slices();
            }
            panes.measuring = null;
            panes.since = System.nanoTime();
        }
    }

    private static void section(Level level, int sx, int sy, int sz, Panes panes) {
        LevelChunk chunk = level.getChunk(sx, sz);
        int index = level.getSectionIndexFromSectionY(sy);
        if (index < 0 || index >= chunk.getSectionsCount()) {
            return;
        }
        LevelChunkSection section = chunk.getSection(index);
        if (section.hasOnlyAir()) {
            return;
        }
        if (panes.measuring != null) {
            measure(section, sx << 4, sy << 4, sz << 4, panes);
        }
        if (!section.maybeHas(WarpWindows::shines)) {
            return;
        }
        BlockPos.MutableBlockPos beside = new BlockPos.MutableBlockPos();
        for (int i = 0; i < 4096; i++) {
            BlockState state = section.getBlockState(i & 15, i >> 8, i >> 4 & 15);
            if (!shines(state)) {
                continue;
            }
            int x = (sx << 4) + (i & 15);
            int y = (sy << 4) + (i >> 8);
            int z = (sz << 4) + (i >> 4 & 15);
            int kind = state.getBlock() instanceof WarpCoilBlock ? 6 : 0;
            BakedModel model = Minecraft.getInstance().getBlockRenderer().getBlockModel(state);
            for (Direction out : Direction.values()) {
                if (panes.foundCount >= MOST_FACES) {
                    return;
                }
                if (!level.getBlockState(beside.set(x + out.getStepX(), y + out.getStepY(), z + out.getStepZ()))
                        .canOcclude()) {
                    List<BakedQuad> worn = model.getQuads(state, out, RandomSource.create(42L));
                    if (worn.isEmpty()) {
                        continue;
                    }
                    panes.foundSkins.add(worn.get(0));
                    panes.foundWorn.add(state);
                    if (panes.found.length < (panes.foundCount + 1) * 4) {
                        panes.found = java.util.Arrays.copyOf(panes.found, panes.found.length * 2);
                    }
                    int f = panes.foundCount++ * 4;
                    panes.found[f] = x;
                    panes.found[f + 1] = y;
                    panes.found[f + 2] = z;
                    panes.found[f + 3] = out.get3DDataValue() + kind;
                }
            }
        }
    }

    private static void measure(LevelChunkSection section, int x0, int y0, int z0, Panes panes) {
        BlockRegion box = panes.measured;
        for (int i = 0; i < 4096; i++) {
            int x = x0 + (i & 15) - box.min().x();
            int y = y0 + (i >> 8) - box.min().y();
            int z = z0 + (i >> 4 & 15) - box.min().z();
            if (x >= 0 && y >= 0 && z >= 0 && x <= box.max().x() - box.min().x() && y <= box.max().y() - box.min().y()
                    && z <= box.max().z() - box.min().z()
                    && !section.getBlockState(i & 15, i >> 8, i >> 4 & 15).isAir()) {
                panes.measuring.block(x, y, z);
                panes.solid = true;
            }
        }
    }

    static boolean shines(BlockState state) {
        return state.is(HullRegistrations.LIGHT_STRIP_BLOCK) || state.getBlock() instanceof WarpCoilBlock
                || state.getLightEmission() >= LAMP_LIGHT && state.canOcclude();
    }
}
