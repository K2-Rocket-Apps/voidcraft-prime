package dev.voidcraft.adapter.fabric.client.viewscreen;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.Tesselator;
import com.mojang.blaze3d.vertex.VertexFormat;
import dev.voidcraft.adapter.fabric.bridge.ViewscreenBlockEntity;
import dev.voidcraft.adapter.fabric.bridge.ViewscreenMenu;
import dev.voidcraft.adapter.fabric.client.bridge.AccessibilityHolder;
import dev.voidcraft.client.viewscreen.ViewscreenPresentation;
import dev.voidcraft.model.viewscreen.ViewscreenSignalState;
import java.util.OptionalInt;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.player.Inventory;
import org.joml.Matrix4f;
import org.lwjgl.opengl.GL11;

/** Full-screen exterior view with the same bounded target and text-first instrument overlay. */
public final class ViewscreenFullscreenScreen extends AbstractContainerScreen<ViewscreenMenu> {

    private static final int PANEL_BACKGROUND = 0xF00A0C10;
    private static final int FRAME = 0xFF6D8CA0;
    private static final int VIEW_WIDTH = 288;
    private static final int VIEW_HEIGHT = 162;

    /** @param menu synced, server-owned viewscreen data */
    public ViewscreenFullscreenScreen(ViewscreenMenu menu, Inventory inventory, Component title) {
        super(menu, inventory, Component.translatable("screen.voidcraft.viewscreen.title"));
        imageWidth = 320;
        imageHeight = 220;
        inventoryLabelY = Integer.MIN_VALUE;
        titleLabelY = Integer.MIN_VALUE;
    }

    @Override
    protected void renderBg(GuiGraphics graphics, float partialTick, int mouseX, int mouseY) {
        int x = leftPos + (imageWidth - VIEW_WIDTH) / 2;
        int y = topPos + 28;
        ViewscreenSignalState signal = signal();
        boolean staticTreatment = ViewscreenPresentation.useStaticTreatment(signal, AccessibilityHolder.get());
        OptionalInt texture = staticTreatment
                ? OptionalInt.empty()
                : ViewscreenRenderer.textureForCamera(menu.cameraKey());
        graphics.fill(leftPos, topPos, leftPos + imageWidth, topPos + imageHeight, PANEL_BACKGROUND);
        graphics.drawCenteredString(font, title, leftPos + imageWidth / 2, topPos + 9, 0xFF80FFC0);
        graphics.fill(x - 2, y - 2, x + VIEW_WIDTH + 2, y + VIEW_HEIGHT + 2, FRAME);
        if (texture.isPresent()) {
            drawTarget(graphics, x, y, VIEW_WIDTH, VIEW_HEIGHT, texture.getAsInt());
            if (signal == ViewscreenSignalState.DEGRADED) {
                drawDegradedLines(graphics, x, y);
            }
        } else {
            graphics.fill(x, y, x + VIEW_WIDTH, y + VIEW_HEIGHT, ViewscreenPresentation.statusArgb(signal));
            drawStaticNoise(graphics, x, y, menu.cameraKey());
        }
        Component state = Component.translatable(ViewscreenPresentation.textKey(signal));
        graphics.drawCenteredString(font, state, leftPos + imageWidth / 2, y + VIEW_HEIGHT / 2 - 4,
                statusTextColor(signal));
        graphics.drawString(font, Component.translatable("voidcraft.viewscreen.instrument.camera"),
                x + 6, y + 6, 0xFFB6D2DF, false);
        // Where the picture was taken from, when there is a picture. The synced camera cell is a
        // shipyard position, which means nothing to the crew, so it is not printed.
        if (texture.isPresent()) {
            ViewscreenRenderer.poseForCamera(menu.cameraKey()).ifPresent(pose -> graphics.drawString(font,
                    ViewscreenPresentation.instrumentLine(pose), x + 6, y + VIEW_HEIGHT - 14, 0xFFC4DDE8, false));
        }
    }

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        renderBackground(graphics);
        super.render(graphics, mouseX, mouseY, partialTick);
    }

    private ViewscreenSignalState signal() {
        int ordinal = menu.status(ViewscreenBlockEntity.IDX_SIGNAL);
        ViewscreenSignalState[] states = ViewscreenSignalState.values();
        return states[Math.max(0, Math.min(states.length - 1, ordinal))];
    }

    private static int statusTextColor(ViewscreenSignalState signal) {
        return switch (signal) {
            case LIVE -> 0xFFB6F4D0;
            case DEGRADED -> 0xFFFFC060;
            case UNPOWERED -> 0xFFFFD060;
            case NO_SIGNAL -> 0xFFE0E8EE;
        };
    }

    private static void drawTarget(GuiGraphics graphics, int x, int y, int width, int height, int texture) {
        // Opaque, like the panel: the target's alpha is zero wherever the level pass drew nothing.
        boolean blend = GL11.glIsEnabled(GL11.GL_BLEND);
        RenderSystem.disableBlend();
        RenderSystem.disableDepthTest();
        try {
            RenderSystem.setShader(GameRenderer::getPositionTexShader);
            RenderSystem.setShaderTexture(0, texture);
            Matrix4f matrix = graphics.pose().last().pose();
            Tesselator tesselator = Tesselator.getInstance();
            BufferBuilder buffer = tesselator.getBuilder();
            buffer.begin(VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION_TEX);
            try {
                // The render target's origin is OpenGL's bottom-left. The physical panel emits
                // its top face at V=1, so full-screen must use the same orientation rather than
                // turning an exterior horizon upside down.
                buffer.vertex(matrix, x, y + height, 0).uv(0, 0).endVertex();
                buffer.vertex(matrix, x + width, y + height, 0).uv(1, 0).endVertex();
                buffer.vertex(matrix, x + width, y, 0).uv(1, 1).endVertex();
                buffer.vertex(matrix, x, y, 0).uv(0, 1).endVertex();
            } finally {
                tesselator.end();
            }
        } finally {
            RenderSystem.enableDepthTest();
            if (blend) {
                RenderSystem.enableBlend();
            }
        }
    }

    private static void drawStaticNoise(GuiGraphics graphics, int x, int y, long cameraKey) {
        long seed = cameraKey == 0L ? 0x51A71CL : cameraKey;
        for (int row = 0; row < VIEW_HEIGHT; row += 7) {
            int offset = (int) ((seed >>> (row % 23)) & 0x1F);
            graphics.fill(x + offset, y + row, x + VIEW_WIDTH - offset / 2, y + row + 1, 0x40405060);
        }
    }

    private static void drawDegradedLines(GuiGraphics graphics, int x, int y) {
        for (int row = 3; row < VIEW_HEIGHT; row += 9) {
            graphics.fill(x, y + row, x + VIEW_WIDTH, y + row + 1, 0x50E09030);
        }
    }
}
