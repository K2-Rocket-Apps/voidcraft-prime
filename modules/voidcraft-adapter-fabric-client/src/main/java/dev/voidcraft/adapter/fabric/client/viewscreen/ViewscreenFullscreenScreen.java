package dev.voidcraft.adapter.fabric.client.viewscreen;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.Tesselator;
import com.mojang.blaze3d.vertex.VertexFormat;
import dev.voidcraft.adapter.fabric.bridge.ViewscreenBlockEntity;
import dev.voidcraft.adapter.fabric.bridge.ViewscreenMenu;
import dev.voidcraft.adapter.fabric.client.bridge.AccessibilityHolder;
import dev.voidcraft.adapter.fabric.client.bridge.HoloButton;
import dev.voidcraft.adapter.fabric.client.bridge.TacticalConsolePanel;
import dev.voidcraft.adapter.fabric.client.sensor.TacticalPictureClientState;
import dev.voidcraft.adapter.vs.client.shield.VsClientShipTransforms;
import dev.voidcraft.client.bridge.ConsoleText;
import dev.voidcraft.client.hud.OverlayKeys;
import dev.voidcraft.client.hud.ViewZoom;
import dev.voidcraft.client.lock.LockIndicatorPresentation.Readout;
import dev.voidcraft.client.lock.LockTracker;
import dev.voidcraft.client.tactical.TargetStatus;
import dev.voidcraft.contract.sensor.TacticalPictureProjection;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.Tooltip;
import org.joml.Vector3d;
import dev.voidcraft.client.viewscreen.ViewerHeader;
import dev.voidcraft.client.viewscreen.ViewerKeys;
import dev.voidcraft.client.viewscreen.ViewscreenPanel;
import dev.voidcraft.client.viewscreen.ViewscreenPresentation;
import dev.voidcraft.model.viewscreen.ViewscreenSignalState;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.core.BlockPos;
import net.minecraft.util.FormattedCharSequence;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.player.Inventory;
import org.joml.Matrix4f;
import org.lwjgl.opengl.GL11;

/**
 * Full-screen exterior view with the same bounded target and text-first instrument overlay.
 *
 * <p>Opening it seats nobody, so it cannot change what the ship's screens show (ADR-0078 D3): the view,
 * tracking and the shared zoom are changed at a viewscreen console or the Captain's Viewer page, and the
 * view says so. Its own − and + (and the {@code -}/{@code +} keys and the scroll wheel) zoom only this
 * client's image, from the ship's zoom, until it closes.
 */
public final class ViewscreenFullscreenScreen extends AbstractContainerScreen<ViewscreenMenu> {

    private static final int PANEL_BACKGROUND = 0xF00A0C10;
    private static final int FRAME = 0xFF6D8CA0;
    private int viewWidth = 288;
    private int viewHeight = 162;
    private static final int ZOOM_BUTTON = 16;

    /** The screen tile the player right-clicked to open this view, as the client's crosshair saw it. */
    private final Optional<BlockPos> panelTile;

    /** @param menu synced, server-owned viewscreen data */
    public ViewscreenFullscreenScreen(ViewscreenMenu menu, Inventory inventory, Component title) {
        super(menu, inventory, Component.translatable("screen.voidcraft.viewscreen.title"));
        imageWidth = 320;
        imageHeight = 274;
        inventoryLabelY = Integer.MIN_VALUE;
        titleLabelY = Integer.MIN_VALUE;
        panelTile = Minecraft.getInstance().hitResult instanceof BlockHitResult hit
                ? Optional.of(hit.getBlockPos().immutable())
                : Optional.empty();
    }

    @Override
    protected void init() {
        viewWidth = Math.max(128, Math.min(width - 32, Math.max(72, height - 112) * 16 / 9));
        viewHeight = viewWidth * 9 / 16;
        imageWidth = viewWidth + 24;
        imageHeight = viewHeight + 112;
        super.init();
        int y = topPos + 28 + viewHeight + 4;
        int x = leftPos + (imageWidth - viewWidth) / 2 + viewWidth - 2 * ZOOM_BUTTON - 2;
        addRenderableWidget(HoloButton.holo(Component.translatable("voidcraft.viewscreen.zoom_out"),
                        button -> setZoom(ViewZoom.out(zoom())))
                .bounds(x, y, ZOOM_BUTTON, 14)
                .tooltip(Tooltip.create(Component.translatable("voidcraft.viewscreen.zoom.tooltip")))
                .build());
        addRenderableWidget(HoloButton.holo(Component.translatable("voidcraft.viewscreen.zoom_in"),
                        button -> setZoom(ViewZoom.in(zoom())))
                .bounds(x + ZOOM_BUTTON + 2, y, ZOOM_BUTTON, 14)
                .tooltip(Tooltip.create(Component.translatable("voidcraft.viewscreen.zoom.tooltip")))
                .build());
    }

    private int zoom() {
        return ViewscreenRenderer.zoomFor(menu.viewKey(), shipZoom());
    }

    private int shipZoom() {
        return menu.viewer().map(dev.voidcraft.model.viewscreen.ViewerStatus::zoom).orElse(ViewZoom.minimum());
    }

    /** Zooms this view's image: the hull camera renders narrower, and its reticles with it. */
    private void setZoom(int magnification) {
        ViewscreenRenderer.zoom(menu.viewKey(), magnification);
    }

    @Override
    public boolean charTyped(char character, int modifiers) {
        if (character == '+' || character == '=') {
            setZoom(ViewZoom.in(zoom()));
            return true;
        }
        if (character == '-' || character == '_') {
            setZoom(ViewZoom.out(zoom()));
            return true;
        }
        return super.charTyped(character, modifiers);
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double delta) {
        if (delta > 0.0) {
            setZoom(ViewZoom.in(zoom()));
            return true;
        }
        if (delta < 0.0) {
            setZoom(ViewZoom.out(zoom()));
            return true;
        }
        return super.mouseScrolled(mouseX, mouseY, delta);
    }

    @Override
    public void removed() {
        // A zoom is this view's, not the panel's: closing the view puts the bridge's picture back to 1x.
        ViewscreenRenderer.zoom(0L, ViewZoom.minimum());
        super.removed();
    }

    @Override
    protected void renderBg(GuiGraphics graphics, float partialTick, int mouseX, int mouseY) {
        int x = leftPos + (imageWidth - viewWidth) / 2;
        int y = topPos + 28;
        ViewscreenRenderer.requestView(menu.viewKey(), viewWidth, viewHeight);
        ViewscreenSignalState signal = signal();
        boolean staticTreatment = ViewscreenPresentation.useStaticTreatment(signal, AccessibilityHolder.get());
        Optional<ViewscreenRenderTargets.Picture> texture = staticTreatment
                ? Optional.empty()
                : ViewscreenRenderer.pictureForView(menu.viewKey());
        graphics.fill(leftPos, topPos, leftPos + imageWidth, topPos + imageHeight, PANEL_BACKGROUND);
        graphics.drawCenteredString(font, title, leftPos + imageWidth / 2, topPos + 9, 0xFF80FFC0);
        graphics.fill(x - 2, y - 2, x + viewWidth + 2, y + viewHeight + 2, FRAME);
        if (texture.isPresent()) {
            drawTarget(graphics, x, y, viewWidth, viewHeight, texture.get());
            if (signal == ViewscreenSignalState.DEGRADED) {
                drawDegradedLines(graphics, x, y);
            }
        } else {
            graphics.fill(x, y, x + viewWidth, y + viewHeight, ViewscreenPresentation.statusArgb(signal));
            drawStaticNoise(graphics, x, y, menu.viewKey());
        }
        if (!ViewscreenRenderer.supported() && !staticTreatment) {
            // No exterior pass can be kept off the player's own image (ADR-0065 D4): say whose doing it is.
            graphics.drawCenteredString(font, Component.translatable(Minecraft.useShaderTransparency()
                    ? "voidcraft.viewscreen.fabulous" : "voidcraft.viewscreen.shader_pack"),
                    leftPos + imageWidth / 2, y + viewHeight / 2 + 8, 0xFFFFC060);
        }
        if (texture.isEmpty()) {
            Component state = Component.translatable(ViewscreenPresentation.textKey(signal));
            graphics.drawCenteredString(font, state, leftPos + imageWidth / 2, y + viewHeight / 2 - 4,
                    statusTextColor(signal));
            // A wall of screens that makes no legal panel shows static; say which rule it broke (ADR-0083).
            refusal().ifPresent(reason -> {
                List<FormattedCharSequence> lines = font.split(
                        TacticalConsolePanel.componentOf(reason), viewWidth - 16);
                int line = y + viewHeight / 2 + 8;
                for (FormattedCharSequence text : lines) {
                    graphics.drawCenteredString(font, text, leftPos + imageWidth / 2, line, 0xFFFFC060);
                    line += 10;
                }
            });
        }
        drawTargetLines(graphics, x, y + viewHeight + 4);
        // What the picture is, as the panel's own header says it: the camera, the zoom here, tracking.
        Component camera = menu.viewer()
                .map(viewer -> TacticalConsolePanel.componentOf(ViewerHeader.left(viewer.view(), zoom(),
                        viewer.track() ? ViewerHeader.Track.CENTRED : ViewerHeader.Track.OFF)))
                .orElse(Component.translatable("voidcraft.viewscreen.instrument.camera"));
        graphics.drawString(font, camera, x + 6, y + 6, 0xFFB6D2DF, false);
        graphics.drawString(font, Component.translatable(ViewerKeys.CHANGE_AT_CONSOLE), leftPos + 8,
                topPos + imageHeight - 12, 0xFF8FA6BC, false);
        // Where the picture was taken from, when there is a picture. The synced camera cell is a
        // shipyard position, which means nothing to the crew, so it is not printed.
        if (texture.isPresent()) {
            ViewscreenRenderer.poseForView(menu.viewKey()).ifPresent(pose -> graphics.drawString(font,
                    ViewscreenPresentation.instrumentLine(pose), x + 6, y + viewHeight - 14, 0xFFC4DDE8, false));
        }
    }

    /**
     * The full target read-out under the picture: the same {@link TargetStatus} the Tactical console
     * shows, from the bridge tactical picture of the ship the panel is on — the ship the image's own
     * overlay was drawn for, not whichever ship the viewer stands on — measured from the hull camera.
     */
    private void drawTargetLines(GuiGraphics graphics, int x, int y) {
        Minecraft minecraft = Minecraft.getInstance();
        Optional<Long> ship = ViewscreenRenderer.shipForView(menu.viewKey());
        Optional<TacticalPictureProjection> picture = ship.flatMap(TacticalPictureClientState::pictureFor);
        TargetStatus status;
        if (picture.isEmpty()) {
            status = TargetStatus.NO_PICTURE;
        } else if (!picture.get().manned()) {
            status = TargetStatus.UNMANNED;
        } else {
            LockTracker locks = TacticalPictureClientState.locks();
            List<Readout> readouts = new ArrayList<>(locks.size());
            for (int index = 0; index < locks.size(); index++) {
                readouts.add(locks.track(index).readout());
            }
            Optional<TargetStatus.Viewpoint> viewpoint = ViewscreenRenderer.poseForView(menu.viewKey())
                    .map(pose -> {
                        Optional<Vector3d> velocity = VsClientShipTransforms.worldVelocityAt(minecraft.level,
                                ship.orElseThrow(), pose.eye().x(), pose.eye().y(), pose.eye().z());
                        return new TargetStatus.Viewpoint(pose.eye().x(), pose.eye().y(), pose.eye().z(),
                                velocity.isPresent(), velocity.map(v -> v.x).orElse(0.0),
                                velocity.map(v -> v.y).orElse(0.0), velocity.map(v -> v.z).orElse(0.0));
                    });
            status = TargetStatus.of(Optional.of(picture.get().picture()), readouts, viewpoint,
                    TacticalPictureClientState.ticksSincePicture());
        }
        int line = y;
        for (ConsoleText text : status.lines()) {
            if (line > topPos + imageHeight - 24) {
                break;
            }
            graphics.drawString(font, TacticalConsolePanel.componentOf(text), x, line, 0xFFD6E6EE, false);
            line += 11;
        }
        Component zoomText = TacticalConsolePanel.componentOf(ConsoleText.of(OverlayKeys.ZOOM, zoom()));
        graphics.drawString(font, zoomText, x + viewWidth - 2 * ZOOM_BUTTON - 6 - font.width(zoomText), y + 3,
                0xFF9FD8FF, false);
    }

    /**
     * Why the screen this view was opened from is in no panel, when it is in none: the tile the player
     * right-clicked, read from the client's own panel detection.
     */
    private Optional<ConsoleText> refusal() {
        return panelTile.flatMap(pos -> ViewscreenRenderer.shapeAt(Minecraft.getInstance().level, pos))
                .flatMap(ViewscreenPanel.Shape::reason);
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

    /**
     * Draws a finished picture into a rectangle of the GUI.
     *
     * @param picture the texture and the part of it the picture fills (ADR-0083: a picture smaller than its
     *     pooled target fills the target's lower-left corner)
     */
    static void drawTarget(GuiGraphics graphics, int x, int y, int width, int height,
            ViewscreenRenderTargets.Picture picture) {
        // Opaque, like the panel: the target's alpha is zero wherever the level pass drew nothing.
        boolean blend = GL11.glIsEnabled(GL11.GL_BLEND);
        RenderSystem.disableBlend();
        RenderSystem.disableDepthTest();
        try {
            RenderSystem.setShader(GameRenderer::getPositionTexShader);
            RenderSystem.setShaderTexture(0, picture.texture());
            float u = picture.uMax();
            float v = picture.vMax();
            Matrix4f matrix = graphics.pose().last().pose();
            Tesselator tesselator = Tesselator.getInstance();
            BufferBuilder buffer = tesselator.getBuilder();
            buffer.begin(VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION_TEX);
            try {
                // The render target's origin is OpenGL's bottom-left. The physical panel emits
                // its top face at V=1, so full-screen must use the same orientation rather than
                // turning an exterior horizon upside down.
                buffer.vertex(matrix, x, y + height, 0).uv(0, 0).endVertex();
                buffer.vertex(matrix, x + width, y + height, 0).uv(u, 0).endVertex();
                buffer.vertex(matrix, x + width, y, 0).uv(u, v).endVertex();
                buffer.vertex(matrix, x, y, 0).uv(0, v).endVertex();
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

    private void drawStaticNoise(GuiGraphics graphics, int x, int y, long viewKey) {
        long seed = viewKey == 0L ? 0x51A71CL : viewKey;
        for (int row = 0; row < viewHeight; row += 7) {
            int offset = (int) ((seed >>> (row % 23)) & 0x1F);
            graphics.fill(x + offset, y + row, x + viewWidth - offset / 2, y + row + 1, 0x40405060);
        }
    }

    private void drawDegradedLines(GuiGraphics graphics, int x, int y) {
        for (int row = 3; row < viewHeight; row += 9) {
            graphics.fill(x, y + row, x + viewWidth, y + row + 1, 0x50E09030);
        }
    }
}
