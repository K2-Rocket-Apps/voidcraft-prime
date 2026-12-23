package dev.voidcraft.adapter.fabric.client.warp;

import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.pipeline.TextureTarget;
import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.blaze3d.systems.RenderSystem;
import dev.voidcraft.adapter.fabric.atmosphere.AtmosphereRegistrations;
import dev.voidcraft.adapter.fabric.bridge.ViewscreenBlock;
import dev.voidcraft.adapter.fabric.bridge.ViewscreenBlockEntity;
import dev.voidcraft.adapter.fabric.client.render.RenderPass;
import dev.voidcraft.adapter.fabric.client.space.SpaceVisualSettings;
import dev.voidcraft.adapter.fabric.hull.HullSlopeBlock;
import dev.voidcraft.adapter.vs.client.shield.VsClientShipTransforms;
import dev.voidcraft.client.warp.WarpConductor;
import dev.voidcraft.client.warp.WarpLightMap;
import dev.voidcraft.client.warp.WarpRoomLight;
import dev.voidcraft.client.warp.WindowLight;
import dev.voidcraft.model.space.BlockRegion;
import dev.voidcraft.model.viewscreen.ViewscreenSignalState;
import it.unimi.dsi.fastutil.objects.Reference2ByteOpenHashMap;
import java.util.function.Consumer;
import net.fabricmc.fabric.api.client.rendering.v1.WorldRenderContext;
import net.minecraft.client.GraphicsStatus;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.ShaderInstance;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.CollisionContext;
import org.joml.Matrix4d;
import org.joml.Matrix4dc;
import org.joml.Matrix4f;
import org.joml.Vector3d;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL30;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Lights her rooms and her hull from the bore (Boreshot, ADR-0171 Amendment 8), the way the sun lights hulls in space
 * ({@code SpaceSunlightPass}): one pass over the finished blocks that reads their depth. How much of the bore a place
 * sees comes from {@link WindowLight}, so a room is brightest at its windows and one without a window gets none.
 *
 * <p>Drawn after the solid blocks and before entities and glass, so what shows through a window is never touched. Only
 * in the player's own picture; not with Fast graphics or under a shader pack, where only the light map's sinking
 * ({@code WarpRoomLight}) is left. It writes nothing that lasts: when the warp is over it does not run.
 */
final class WarpRoomPass {

    private static final Logger LOGGER = LoggerFactory.getLogger("voidcraft/warp-client");
    /** How strongly the bore lights a wall at a window, beside the wall's own colour in full light. */
    private static final float GAIN = 2.6f;
    /** The lamp light a room is taken to have, to undo the light map's sinking when the wall's colour is asked. */
    private static final int LAMPS = 5;

    private static final WindowLight LIGHT = new WindowLight();
    /** The game's light map as the warp leaves it: her walls are the darker the more of this pass there is. */
    static final WarpLightMap MAP = new WarpLightMap();
    /** Writes the game's light map in the middle of a frame; there is none before the game makes it. */
    static Consumer<int[]> lightMap = texels -> { };
    private static boolean sunk;
    private static final Reference2ByteOpenHashMap<BlockState> KINDS = new Reference2ByteOpenHashMap<>();
    private static final BlockPos.MutableBlockPos AT = new BlockPos.MutableBlockPos();
    private static final Matrix4d CELLS = new Matrix4d();
    private static final Matrix4f UNPROJECT = new Matrix4f();
    private static final Vector3d EYE = new Vector3d();
    private static ClientLevel level;
    private static long lit = Long.MIN_VALUE;
    /** Her first and last block, looked up once a tick; the last answer stands while a move leaves her without one. */
    private static BlockRegion extent;
    private static RenderTarget copy;
    private static DynamicTexture volume;
    private static boolean uploaded;
    private static boolean failedOnce;

    static {
        KINDS.defaultReturnValue((byte) -1);
    }

    private WarpRoomPass() {
    }

    /** Whether this client draws the room light at all just now. */
    static boolean wanted() {
        return WarpShaders.room() != null && !SpaceVisualSettings.shaderPackActive()
                && Minecraft.getInstance().options.graphicsMode().get() != GraphicsStatus.FAST;
    }

    /** One tick's share of working out where the light gets to, and how much of it is painted from now on. */
    static void tick(WarpConductor.Frame frame, long ship) {
        Minecraft client = Minecraft.getInstance();
        boolean wanted = frame.shown && client.level != null && wanted();
        if (wanted) {
            work(client, ship);
        } else if (lit != Long.MIN_VALUE) {
            forget();
        }
        MAP.tick(wanted, LIGHT.ready());
    }

    private static void work(Minecraft client, long ship) {
        if (lit != ship || level != client.level) {
            forget();
            lit = ship;
            level = client.level;
        }
        Matrix4dc hull = VsClientShipTransforms.renderShipToWorld(level, ship).orElse(null);
        extent = VsClientShipTransforms.blockExtent(level, ship).orElse(extent);
        if (hull == null || extent == null) {
            return;
        }
        Vec3 camera = client.gameRenderer.getMainCamera().getPosition();
        CELLS.set(hull).invert().transformPosition(EYE.set(camera.x, camera.y, camera.z));
        if (LIGHT.step(WarpRoomPass::kind, extent, EYE.x, EYE.y, EYE.z)) {
            uploaded = false;
        }
    }

    private static int kind(int x, int y, int z) {
        BlockState state = level.getBlockState(AT.set(x, y, z));
        if (state.getBlock() instanceof ViewscreenBlock) {
            // Its picture is the hull camera's, so what it shows is the bore.
            return level.getBlockEntity(AT) instanceof ViewscreenBlockEntity screen
                    && (screen.signal() == ViewscreenSignalState.LIVE
                            || screen.signal() == ViewscreenSignalState.DEGRADED)
                    ? WindowLight.SCREEN : WindowLight.SOLID;
        }
        byte known = KINDS.getByte(state);
        if (known < 0) {
            known = (byte) kind(state, level, AT, state.is(AtmosphereRegistrations.VIEWPORT_PANEL_BLOCK));
            KINDS.put(state, known);
        }
        return known;
    }

    /**
     * What one of her blocks is to light. Glass and air let it through; a wedge of plating seals as a wall does. A
     * viewport panel, the window most of her rooms have, is drawn as a frosted pane nobody sees through, and light
     * comes in at it all the same.
     */
    static int kind(BlockState state, BlockGetter around, BlockPos at, boolean viewport) {
        boolean plate = state.getBlock() instanceof HullSlopeBlock slope && !slope.glass();
        boolean clear = state.getVisualShape(around, at, CollisionContext.empty()).isEmpty();
        return viewport || state.isAir() ? WindowLight.OPEN
                : plate || state.isCollisionShapeFullBlock(around, at) && !clear ? WindowLight.SOLID
                : clear ? WindowLight.OPEN : WindowLight.PARTIAL;
    }

    /** The player's own picture begins: until this pass has run, her walls are drawn by the map that sinks for it. */
    static void begin() {
        if (MAP.share() > 0 && !RenderPass.secondary()) {
            sunk = true;
            lightMap.accept(MAP.walls());
        }
    }

    /** Her walls are drawn and lit: crew, glass, the player's hand and every other picture get the map they had. */
    static void end() {
        if (sunk) {
            sunk = false;
            lightMap.accept(MAP.rest());
        }
    }

    /** Draws it, before the entities. */
    static void render(WorldRenderContext context, WarpConductor.Frame frame) {
        if (!frame.shown || frame.room <= 0 || MAP.share() <= 0 || RenderPass.secondary() || !LIGHT.ready()
                || level != context.world()
                || context.matrixStack() == null || !wanted()) {
            return;
        }
        Matrix4dc hull = VsClientShipTransforms.renderShipToWorld(level, lit).orElse(null);
        if (hull == null || extent == null) {
            return;
        }
        try {
            apply(context, frame, hull);
        } catch (RuntimeException failure) {
            if (!failedOnce) {
                failedOnce = true;
                LOGGER.warn("The warp's room light failed; this is said once and the room keeps its own", failure);
            }
        }
    }

    private static void apply(WorldRenderContext context, WarpConductor.Frame frame, Matrix4dc hull) {
        RenderTarget main = Minecraft.getInstance().getMainRenderTarget();
        if (copy == null || copy.width != main.width || copy.height != main.height) {
            if (copy != null) {
                copy.destroyBuffers();
            }
            copy = new TextureTarget(main.width, main.height, true, Minecraft.ON_OSX);
        }
        upload();
        // Copy colour and depth, so the pass reads one target and writes another.
        GL30.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, main.frameBufferId);
        GL30.glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, copy.frameBufferId);
        GL30.glBlitFramebuffer(0, 0, main.width, main.height, 0, 0, copy.width, copy.height,
                GL11.GL_COLOR_BUFFER_BIT | GL11.GL_DEPTH_BUFFER_BIT, GL11.GL_NEAREST);
        main.bindWrite(true);

        // From the volume's cells to the picture, worked out in doubles: her cells lie millions of blocks out.
        Vec3 camera = context.camera().getPosition();
        CELLS.set(context.projectionMatrix()).mul(RenderSystem.getModelViewMatrix())
                .mul(context.matrixStack().last().pose()).translate(-camera.x, -camera.y, -camera.z).mul(hull)
                .translate(LIGHT.cornerX(), LIGHT.cornerY(), LIGHT.cornerZ()).invert();
        UNPROJECT.set(CELLS);
        CELLS.set(hull).invert().transformPosition(EYE.set(camera.x, camera.y, camera.z));
        boolean outside = LIGHT.outside((int) Math.floor(EYE.x), (int) Math.floor(EYE.y), (int) Math.floor(EYE.z));
        ShaderInstance shader = WarpShaders.room();
        shader.safeGetUniform("uUnproject").set(UNPROJECT);
        shader.safeGetUniform("uEye").set((float) (EYE.x - LIGHT.cornerX()), (float) (EYE.y - LIGHT.cornerY()),
                (float) (EYE.z - LIGHT.cornerZ()));
        shader.safeGetUniform("uAhead").set(frame.roomAhead);
        shader.safeGetUniform("uAbeam").set(frame.roomAbeam);
        shader.safeGetUniform("uFirst").set(extent.min().x() - 0.5f - LIGHT.cornerX(),
                extent.min().y() - 0.5f - LIGHT.cornerY(), extent.min().z() - 0.5f - LIGHT.cornerZ());
        shader.safeGetUniform("uLast").set(extent.max().x() + 1.5f - LIGHT.cornerX(),
                extent.max().y() + 1.5f - LIGHT.cornerY(), extent.max().z() + 1.5f - LIGHT.cornerZ());
        shader.safeGetUniform("uBeyond").set(outside ? 1f : 0f);
        shader.safeGetUniform("uGain").set(MAP.share() * GAIN
                / (float) Math.pow(WarpRoomLight.left(frame, LAMPS, MAP.share()), 2.2));
        shader.safeGetUniform("uTexel").set(1f / main.width, 1f / main.height);

        int first = RenderSystem.getShaderTexture(0);
        int second = RenderSystem.getShaderTexture(1);
        int third = RenderSystem.getShaderTexture(2);
        RenderSystem.disableDepthTest();
        RenderSystem.depthMask(false);
        RenderSystem.disableBlend();
        RenderSystem.setShader(WarpShaders::room);
        RenderSystem.setShaderTexture(0, copy.getColorTextureId());
        RenderSystem.setShaderTexture(1, copy.getDepthTextureId());
        RenderSystem.setShaderTexture(2, volume.getId());
        try {
            WarpSkyPass.square();
        } finally {
            RenderSystem.setShaderTexture(0, first);
            RenderSystem.setShaderTexture(1, second);
            RenderSystem.setShaderTexture(2, third);
            RenderSystem.depthMask(true);
            RenderSystem.enableDepthTest();
            RenderSystem.disableBlend();
            RenderSystem.defaultBlendFunc();
        }
    }

    private static void upload() {
        if (volume == null) {
            volume = new DynamicTexture(new NativeImage(NativeImage.Format.RGBA, WindowLight.ATLAS_WIDE,
                    WindowLight.ATLAS_HIGH, false));
            volume.setFilter(true, false);
            uploaded = false;
        }
        if (!uploaded) {
            uploaded = true;
            int[] atlas = LIGHT.atlas();
            NativeImage image = volume.getPixels();
            for (int y = 0; y < WindowLight.ATLAS_HIGH; y++) {
                for (int x = 0; x < WindowLight.ATLAS_WIDE; x++) {
                    image.setPixelRGBA(x, y, atlas[y * WindowLight.ATLAS_WIDE + x]);
                }
            }
            volume.upload();
        }
    }

    /** The warp is over, or it is another ship's or another world's: nothing of it is kept. */
    static void forget() {
        LIGHT.forget();
        KINDS.clear();
        level = null;
        lit = Long.MIN_VALUE;
        extent = null;
        release();
    }

    /** Frees the buffers: a resource reload, a disconnect, or a warp that is over. */
    static void release() {
        if (copy != null) {
            copy.destroyBuffers();
            copy = null;
        }
        if (volume != null) {
            volume.close();
            volume = null;
        }
        uploaded = false;
    }
}
