package dev.voidcraft.adapter.fabric.client.bridge;

import com.mojang.blaze3d.platform.GlStateManager;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.VertexBuffer;
import dev.voidcraft.adapter.fabric.client.space.SpaceVisualSettings;
import dev.voidcraft.client.transporter.AppearanceGrid;
import dev.voidcraft.client.transporter.GreedyFaces;
import dev.voidcraft.client.transporter.HologramLight;
import dev.voidcraft.client.transporter.PhysicalQuadGeometry;
import java.util.List;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.ItemBlockRenderTypes;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.ShaderInstance;
import net.minecraft.client.renderer.block.model.BakedQuad;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.client.resources.model.BakedModel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.util.RandomSource;
import net.minecraft.world.inventory.InventoryMenu;
import net.minecraft.world.level.EmptyBlockGetter;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import org.joml.Matrix4f;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The Physical hologram's primary technique (plan section 6.4, ADR-0152 Amendment 20): {@link GreedyFaces}' merged
 * quads written for {@code voidcraft:transporter_hologram_physical}, which tiles each block's own texture once a block
 * inside its sprite; model blocks (consoles, slopes, canopies) drawn from their baked quads up to
 * {@link #MAX_MODEL_QUADS} a ship; lit by {@link HologramLight} times the baked ambient occlusion; drawn as an opaque
 * pass, a see-through pass after it, and, in the focused view only, an additive glow pass over light-emitting blocks.
 *
 * <p>Each vertex is {@code NEW_ENTITY}: UV0 the local position in blocks, UV1 the sprite's least atlas corner and UV2
 * its size, both times {@link PhysicalQuadGeometry#SPRITE_SCALE}. The path is used while the shader loaded, no shader
 * pack is active (plan section 6.10: Iris bypasses core shaders) and nothing has failed; the first failure logs once
 * and leaves the session on the per-cell path. Render thread only.
 */
final class PhysicalPrimaryMesh {

    /** The most baked model quads a ship is drawn with; past it a model block is drawn as its box (step 3). */
    static final int MAX_MODEL_QUADS = 20_000;
    /** The fresnel rim's strength. */
    static final float RIM = 0.55f;
    /** The climbing scanline's strength. */
    static final float SCAN = 0.35f;

    private static final Logger LOGGER = LoggerFactory.getLogger("voidcraft/transporter");
    private static final int KNOWN = 1;
    private static final int MODEL = 2;
    private static final int TRANSLUCENT = 4;
    private static byte[] kinds = new byte[4096];
    private static boolean failed;

    private PhysicalPrimaryMesh() {
    }

    /** @return whether the primary technique is drawn this frame */
    static boolean available() {
        return !failed && PhysicalShaders.shader().isPresent() && !SpaceVisualSettings.shaderPackActive();
    }

    /** Leaves the session on the per-cell path after a failure (plan section 6.10), logging once. */
    static void fail(Throwable cause) {
        if (!failed) {
            failed = true;
            LOGGER.error("The Physical hologram's shader path failed; this session keeps the per-cell path", cause);
        }
    }

    /** Forgets every block's class: a resource reload may change their models. */
    static void forgetKinds() {
        kinds = new byte[4096];
    }

    /**
     * Classifies a block once (step 1) and marks it in the grid: see-through when vanilla draws it translucent, a model
     * block when its baked model is not a unit cube.
     *
     * @param grid the grid
     * @param key its appearance key, the state's id plus one
     * @param state the block
     */
    static void classify(AppearanceGrid grid, int key, BlockState state) {
        if (key >= kinds.length) {
            kinds = java.util.Arrays.copyOf(kinds, Math.max(key + 1, kinds.length * 2));
        }
        int kind = kinds[key];
        if ((kind & KNOWN) == 0) {
            kind = KNOWN;
            if (ItemBlockRenderTypes.getChunkRenderType(state) == RenderType.translucent()) {
                kind |= TRANSLUCENT;
            }
            if (isModel(state)) {
                kind |= MODEL;
            }
            kinds[key] = (byte) kind;
        }
        if ((kind & TRANSLUCENT) != 0) {
            grid.markSeeThrough(key);
        }
        if ((kind & MODEL) != 0) {
            grid.markModel(key);
        }
    }

    /**
     * @param key an appearance key already classified
     * @return whether it is a model block
     */
    static boolean isModelKey(int key) {
        return key >= 0 && key < kinds.length && (kinds[key] & MODEL) != 0;
    }

    private static boolean isModel(BlockState state) {
        try {
            if (!Block.isShapeFullBlock(state.getShape(EmptyBlockGetter.INSTANCE, BlockPos.ZERO))) {
                return true;
            }
            BakedModel model = Minecraft.getInstance().getBlockRenderer().getBlockModel(state);
            return !model.getQuads(state, null, RandomSource.create(42L)).isEmpty();
        } catch (RuntimeException unreadable) {
            return false;
        }
    }

    /** One face's sprite and tint, as the per-cell path reads them. */
    record Look(TextureAtlasSprite sprite, int tint, boolean emissive, boolean glass) {
    }

    static Look look(Minecraft client, RandomSource random, BlockState state, AppearanceGrid.Face face) {
        BakedModel model = client.getBlockRenderer().getBlockModel(state);
        List<BakedQuad> baked = model.getQuads(state, Direction.valueOf(face.name()), random);
        if (baked.isEmpty()) {
            baked = model.getQuads(state, null, random);
        }
        TextureAtlasSprite sprite = baked.isEmpty() ? model.getParticleIcon() : baked.get(0).getSprite();
        int tint = baked.isEmpty() || !baked.get(0).isTinted() ? 0xFFFFFF : client.getBlockColors().getColor(state,
                null, null, baked.get(0).getTintIndex());
        return new Look(sprite, tint, state.getLightEmission() > 0,
                ItemBlockRenderTypes.getChunkRenderType(state) == RenderType.translucent());
    }

    /**
     * Writes one merged face.
     *
     * @param out the builder, begun in {@code NEW_ENTITY}
     * @param merged the face
     * @param cell its level of detail's cell size, blocks
     * @param look its block's sprite and tint
     * @param opaque whether see-through blocks are drawn solid (Fast graphics, which has no glass pass)
     */
    static void writeMerged(BufferBuilder out, GreedyFaces.Merged merged, int cell, Look look, boolean opaque) {
        float[][] corners = PhysicalQuadGeometry.corners(merged, cell);
        float[] light = HologramLight.of(merged.face(), look.emissive());
        float[] occlusion = look.emissive() ? new float[] {1f, 1f, 1f, 1f} : merged.light();
        int alpha = look.glass() && !opaque ? 115 : 255;
        TextureAtlasSprite sprite = look.sprite();
        int minU = PhysicalQuadGeometry.encode(sprite.getU0());
        int minV = PhysicalQuadGeometry.encode(sprite.getV0());
        int sizeU = PhysicalQuadGeometry.encode(sprite.getU1() - sprite.getU0());
        int sizeV = PhysicalQuadGeometry.encode(sprite.getV1() - sprite.getV0());
        AppearanceGrid.Face face = merged.face();
        for (int i = 0; i < 4; i++) {
            float[] c = corners[i];
            out.vertex(c[0], c[1], c[2])
                    .color(channel(look.tint() >> 16, light[0] * occlusion[i]),
                            channel(look.tint() >> 8, light[1] * occlusion[i]),
                            channel(look.tint(), light[2] * occlusion[i]), alpha)
                    .uv(c[3], c[4]).overlayCoords(minU, minV).uv2(sizeU, sizeV)
                    .normal(face.dx(), face.dy(), face.dz()).endVertex();
        }
    }

    /**
     * Writes a model block's baked quads into its cell (step 3).
     *
     * @return how many quads it wrote
     */
    static int writeModel(BufferBuilder out, Minecraft client, RandomSource random, BlockState state, int x, int y,
            int z) {
        BakedModel model = client.getBlockRenderer().getBlockModel(state);
        boolean emissive = state.getLightEmission() > 0;
        int alpha = ItemBlockRenderTypes.getChunkRenderType(state) == RenderType.translucent() ? 115 : 255;
        int count = 0;
        for (int side = 0; side <= 6; side++) {
            Direction direction = side < 6 ? Direction.values()[side] : null;
            for (BakedQuad quad : model.getQuads(state, direction, random)) {
                writeBaked(out, client, state, quad, x, y, z, emissive, alpha);
                count++;
            }
        }
        return count;
    }

    /** @return how many baked quads a model block has */
    static int modelQuads(Minecraft client, RandomSource random, BlockState state) {
        BakedModel model = client.getBlockRenderer().getBlockModel(state);
        int count = 0;
        for (int side = 0; side <= 6; side++) {
            count += model.getQuads(state, side < 6 ? Direction.values()[side] : null, random).size();
        }
        return count;
    }

    private static void writeBaked(BufferBuilder out, Minecraft client, BlockState state, BakedQuad quad, int x,
            int y, int z, boolean emissive, int alpha) {
        int[] data = quad.getVertices();
        int stride = data.length / 4;
        TextureAtlasSprite sprite = quad.getSprite();
        AppearanceGrid.Face face = AppearanceGrid.Face.valueOf(quad.getDirection().name());
        float[] light = HologramLight.of(face, emissive);
        int tint = quad.isTinted() ? client.getBlockColors().getColor(state, null, null, quad.getTintIndex())
                : 0xFFFFFF;
        int minU = PhysicalQuadGeometry.encode(sprite.getU0());
        int minV = PhysicalQuadGeometry.encode(sprite.getV0());
        int sizeU = PhysicalQuadGeometry.encode(sprite.getU1() - sprite.getU0());
        int sizeV = PhysicalQuadGeometry.encode(sprite.getV1() - sprite.getV0());
        for (int i = 0; i < 4; i++) {
            int at = i * stride;
            float u = Float.intBitsToFloat(data[at + 4]);
            float v = Float.intBitsToFloat(data[at + 5]);
            out.vertex(x + Float.intBitsToFloat(data[at]), y + Float.intBitsToFloat(data[at + 1]),
                    z + Float.intBitsToFloat(data[at + 2]))
                    .color(channel(tint >> 16, light[0]), channel(tint >> 8, light[1]), channel(tint, light[2]),
                            alpha)
                    .uv(PhysicalQuadGeometry.local(u, sprite.getU0(), sprite.getU1()),
                            PhysicalQuadGeometry.local(v, sprite.getV0(), sprite.getV1()))
                    .overlayCoords(minU, minV).uv2(sizeU, sizeV)
                    .normal(face.dx(), face.dy(), face.dz()).endVertex();
        }
    }

    private static int channel(int value, float factor) {
        return Math.min(255, Math.round((value & 0xFF) * factor));
    }

    /**
     * Draws the three passes.
     *
     * @param opaque the opaque pass, model blocks and light-emitting blocks among it
     * @param glass the see-through pass, or null
     * @param glow the light-emitting blocks again, or null
     * @param modelView from the mesh's cells to the eye
     * @param projection the projection
     * @param alpha the whole's opacity
     * @param height the hull's height, cells, for the scanline
     * @param focused whether this is the focused view, the only one the glow is added in (step 5)
     * @return whether it drew; false after a failure, which leaves the session on the per-cell path
     */
    static boolean draw(VertexBuffer opaque, VertexBuffer glass, VertexBuffer glow, Matrix4f modelView,
            Matrix4f projection, float alpha, float height, boolean focused) {
        ShaderInstance shader = PhysicalShaders.shader().orElse(null);
        if (shader == null || failed) {
            return false;
        }
        boolean still = AccessibilityHolder.get().motionReduced();
        float seconds = still ? 0f : (System.nanoTime() / 1_000_000L % 400_000L) / 1000f;
        try {
            shader.safeGetUniform("Hull").set(height, seconds, 0f, 1f);
            shader.safeGetUniform("Finish").set(RIM, still ? 0f : SCAN, 1f, 0f);
            RenderSystem.setShaderTexture(0, InventoryMenu.BLOCK_ATLAS);
            RenderSystem.setShaderColor(1.0f, 1.0f, 1.0f, alpha);
            RenderSystem.enableDepthTest();
            RenderSystem.depthMask(true);
            RenderSystem.enableBlend();
            RenderSystem.defaultBlendFunc();
            // Only exposed faces are drawn, so both sides of each may be: no winding to get wrong.
            RenderSystem.disableCull();
            if (opaque != null) {
                opaque.bind();
                opaque.drawWithShader(modelView, projection, shader);
            }
            if (glass != null) {
                RenderSystem.depthMask(false);
                glass.bind();
                glass.drawWithShader(modelView, projection, shader);
            }
            if (glow != null && focused) {
                RenderSystem.depthMask(false);
                RenderSystem.blendFunc(GlStateManager.SourceFactor.SRC_ALPHA, GlStateManager.DestFactor.ONE);
                shader.safeGetUniform("Finish").set(RIM, 0f, 0f, 1f);
                glow.bind();
                glow.drawWithShader(modelView, projection, shader);
            }
            VertexBuffer.unbind();
            return true;
        } catch (RuntimeException failure) {
            fail(failure);
            return false;
        } finally {
            RenderSystem.depthMask(true);
            RenderSystem.defaultBlendFunc();
            RenderSystem.setShaderColor(1.0f, 1.0f, 1.0f, 1.0f);
            RenderSystem.disableBlend();
        }
    }
}
