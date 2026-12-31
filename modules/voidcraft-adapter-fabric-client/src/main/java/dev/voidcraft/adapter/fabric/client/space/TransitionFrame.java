package dev.voidcraft.adapter.fabric.client.space;

import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.pipeline.TextureTarget;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.Tesselator;
import com.mojang.blaze3d.vertex.VertexFormat;
import dev.voidcraft.adapter.fabric.space.SpaceDimension;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.Level;
import org.joml.Matrix4f;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL30;

/**
 * The last frame before a change of dimension into or out of {@code voidcraft:space}, shown dimmed while the next
 * world loads (ADR-0126 D8), so the trip reads as the view going dark rather than a cut to a dirt screen.
 *
 * <p>It is a presentation of a load the server already decided on, never a transition of its own: it does not
 * delay or hide anything, the vanilla "Loading terrain" words are still drawn, and a frame older than
 * {@link #FRESH_NANOS} is not shown. Any other change of dimension is left to vanilla. Render thread only.
 */
public final class TransitionFrame {

    /** A captured frame is shown for at most this long. */
    private static final long FRESH_NANOS = 20_000_000_000L;

    private static final org.slf4j.Logger LOGGER = org.slf4j.LoggerFactory.getLogger("voidcraft/transition");

    private static RenderTarget frame;
    private static long capturedAt;
    /** When the loading screen first drew, for the log; 0 while none is open. */
    private static long screenSince;
    private static boolean screenHeldFrame;

    private TransitionFrame() {
    }

    /**
     * Keeps the main target's picture when the coming dimension change involves space.
     *
     * @param destination the dimension the server is sending the player to
     */
    public static void capture(ResourceKey<Level> destination) {
        if (!RenderSystem.isOnRenderThread()) {
            return;
        }
        Minecraft client = Minecraft.getInstance();
        if (client.level == null) {
            return;
        }
        boolean leaving = client.level.dimension().equals(SpaceDimension.LEVEL);
        boolean entering = destination.equals(SpaceDimension.LEVEL);
        if (!(leaving || entering) || client.level.dimension().equals(destination)) {
            return;
        }
        RenderTarget main = client.getMainRenderTarget();
        if (frame == null || frame.width != main.width || frame.height != main.height) {
            release();
            frame = new TextureTarget(main.width, main.height, false, Minecraft.ON_OSX);
        }
        GL30.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, main.frameBufferId);
        GL30.glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, frame.frameBufferId);
        GL30.glBlitFramebuffer(0, 0, main.width, main.height, 0, 0, frame.width, frame.height,
                GL11.GL_COLOR_BUFFER_BIT, GL11.GL_NEAREST);
        main.bindWrite(true);
        capturedAt = System.nanoTime();
        LOGGER.info("TRANSITION-FRAME kept from={} to={}", client.level.dimension().location(),
                destination.location());
    }

    /**
     * The loading screen drew (bug 7, 2026-12-28: "the game went dark, and it took so long to load"): the first draw
     * of each screen is logged, with whether it showed the kept frame.
     *
     * @param heldFrame whether the kept frame was drawn
     */
    public static void screenDrawn(boolean heldFrame) {
        if (screenSince == 0) {
            screenSince = System.nanoTime();
            screenHeldFrame = heldFrame;
            Minecraft client = Minecraft.getInstance();
            LOGGER.info("LOADSCREEN open dim={} heldFrame={}", client.level == null ? "none"
                    : client.level.dimension().location(), heldFrame);
        }
    }

    /** The loading screen closed: how long it was up, and whether the chunk at the player's feet had been built. */
    public static void screenClosed() {
        if (screenSince == 0) {
            return;
        }
        Minecraft client = Minecraft.getInstance();
        net.minecraft.core.BlockPos feet = client.player == null ? null : client.player.blockPosition();
        LOGGER.info("LOADSCREEN closed after {} ms heldFrame={} pos={} compiled={}",
                (System.nanoTime() - screenSince) / 1_000_000, screenHeldFrame, feet,
                feet != null && client.levelRenderer.isChunkCompiled(feet));
        screenSince = 0;
    }

    /**
     * Draws the kept frame, dimmed, with the loading words over it.
     *
     * @param graphics the loading screen's graphics
     * @return whether it drew; false leaves the screen to vanilla
     */
    public static boolean draw(GuiGraphics graphics) {
        if (frame == null || System.nanoTime() - capturedAt > FRESH_NANOS) {
            return false;
        }
        Minecraft client = Minecraft.getInstance();
        int width = graphics.guiWidth();
        int height = graphics.guiHeight();
        Matrix4f pose = graphics.pose().last().pose();
        RenderSystem.disableDepthTest();
        RenderSystem.setShader(GameRenderer::getPositionTexShader);
        RenderSystem.setShaderTexture(0, frame.getColorTextureId());
        RenderSystem.setShaderColor(0.45f, 0.45f, 0.5f, 1.0f);
        Tesselator tesselator = Tesselator.getInstance();
        BufferBuilder buffer = tesselator.getBuilder();
        buffer.begin(VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION_TEX);
        // A framebuffer's rows run bottom to top.
        buffer.vertex(pose, 0.0f, height, 0.0f).uv(0.0f, 0.0f).endVertex();
        buffer.vertex(pose, width, height, 0.0f).uv(1.0f, 0.0f).endVertex();
        buffer.vertex(pose, width, 0.0f, 0.0f).uv(1.0f, 1.0f).endVertex();
        buffer.vertex(pose, 0.0f, 0.0f, 0.0f).uv(0.0f, 1.0f).endVertex();
        tesselator.end();
        RenderSystem.setShaderColor(1.0f, 1.0f, 1.0f, 1.0f);
        RenderSystem.enableDepthTest();
        graphics.drawCenteredString(client.font, Component.translatable("multiplayer.downloadingTerrain"),
                width / 2, height / 2 - 50, 0xFFFFFF);
        return true;
    }

    /** Frees the kept frame. */
    public static void release() {
        if (frame != null) {
            frame.destroyBuffers();
            frame = null;
        }
    }
}
