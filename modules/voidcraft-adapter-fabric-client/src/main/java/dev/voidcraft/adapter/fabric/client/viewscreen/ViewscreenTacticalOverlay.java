package dev.voidcraft.adapter.fabric.client.viewscreen;

import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexSorting;
import dev.voidcraft.adapter.fabric.client.bridge.AccessibilityHolder;
import dev.voidcraft.adapter.fabric.client.bridge.TacticalConsolePanel;
import dev.voidcraft.adapter.fabric.client.hud.TacticalOverlayView;
import dev.voidcraft.adapter.fabric.client.sensor.TacticalPictureClientState;
import dev.voidcraft.adapter.fabric.client.tactical.TacticalReadinessClientState;
import dev.voidcraft.adapter.vs.client.shield.VsClientShipTransforms;
import dev.voidcraft.client.bridge.AccessibilityConfig;
import dev.voidcraft.client.bridge.ConsolePalette;
import dev.voidcraft.client.bridge.ConsoleText;
import dev.voidcraft.client.hud.FireControlMount;
import dev.voidcraft.client.hud.OverlayKeys;
import dev.voidcraft.client.hud.TacticalOverlay;
import dev.voidcraft.client.hud.ViewPose;
import dev.voidcraft.client.lock.LockIndicatorPresentation.Readout;
import dev.voidcraft.client.lock.LockTracker;
import dev.voidcraft.client.tactical.TargetStatus;
import dev.voidcraft.client.viewscreen.ViewscreenPose;
import dev.voidcraft.contract.sensor.ScienceProjection;
import dev.voidcraft.contract.sensor.TacticalPictureProjection;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.network.chat.Component;
import org.joml.Matrix4f;
import org.joml.Vector3d;
import org.lwjgl.opengl.GL11;

/**
 * Draws the bridge tactical picture into a viewscreen's own image, right after the exterior pass and with
 * the same pose and field of view (ADR-0066 D3): the reticle is part of the picture, so it sits on the
 * ship in the picture on the physical panel, in the full-screen view, and at every zoom level alike.
 *
 * <p>What is drawn is the ship's Tactical seat's picture ({@link TacticalPictureClientState}), through the
 * same decision and renderer as the seated overlay ({@link TacticalOverlay}, {@code TacticalOverlayPanel}),
 * in its compact layout: marks, rings and tags, and a status strip across the top with the one-line target
 * read-out ({@link TargetStatus#compact}). The hull camera is outside the hull, so nothing blocks its line
 * of sight and no mark is ghosted.
 *
 * <p>The image is 512×288; the overlay is drawn at {@link #SCALE}× into a {@link #WIDTH}×{@link #HEIGHT}
 * logical view, so its text is legible from across a bridge.
 */
final class ViewscreenTacticalOverlay {

    /** Real pixels per overlay pixel. */
    static final int SCALE = 2;

    /** The overlay's logical width. */
    static final int WIDTH = ViewscreenRenderTargets.TARGET_WIDTH / SCALE;

    /** The overlay's logical height. */
    static final int HEIGHT = ViewscreenRenderTargets.TARGET_HEIGHT / SCALE;

    /** The status strip's height at the top of the view, which tags keep clear of. */
    static final int STRIP = 11;

    private static final int STRIP_BACKING = 0xB0101820;
    private static final Matrix4f ORTHO = new Matrix4f();
    private static final Matrix4f SAVED_PROJECTION = new Matrix4f();

    private ViewscreenTacticalOverlay() {
    }

    /**
     * Draws one image's overlay. The target must be bound, with its viewport, as the exterior pass left
     * it.
     *
     * @param target the image
     * @param overlay the slot's own overlay state, kept between frames
     * @param pose where the image was taken from
     * @param fovDegrees the vertical field of view the image was projected with
     * @param zoom the magnification that field of view carries, shown when it is not 1x
     * @param shipId the engine id of the ship the screen is on
     */
    static void draw(RenderTarget target, TacticalOverlayView overlay, ViewscreenPose pose, double fovDegrees,
            int zoom, long shipId) {
        Optional<TacticalPictureProjection> picture = TacticalPictureClientState.pictureFor(shipId);
        Minecraft minecraft = Minecraft.getInstance();
        if (picture.isEmpty() || minecraft.level == null) {
            return;
        }
        ViewPose view = viewOf(pose, fovDegrees, minecraft, shipId);
        Optional<ScienceProjection> report = picture.get().manned()
                ? Optional.of(picture.get().picture())
                : Optional.empty();
        LockTracker locks = TacticalPictureClientState.locks();
        AccessibilityConfig accessibility = AccessibilityHolder.get();
        List<Readout> readouts = new ArrayList<>(locks.size());
        for (int index = 0; index < locks.size(); index++) {
            readouts.add(locks.track(index).readout());
        }
        TargetStatus status = picture.get().manned()
                ? TargetStatus.of(report, readouts, Optional.of(new TargetStatus.Viewpoint(view.eyeX(), view.eyeY(),
                        view.eyeZ(), view.observerVelocityKnown(), view.observerVelocityX(), view.observerVelocityY(),
                        view.observerVelocityZ())), TacticalPictureClientState.ticksSincePicture())
                : TargetStatus.UNMANNED;
        double roundSpeed = FireControlMount.roundSpeed(TacticalReadinessClientState.report(shipId));

        RenderSystem.clear(GL11.GL_DEPTH_BUFFER_BIT, Minecraft.ON_OSX);
        SAVED_PROJECTION.set(RenderSystem.getProjectionMatrix());
        VertexSorting savedSorting = RenderSystem.getVertexSorting();
        RenderSystem.setProjectionMatrix(ORTHO.setOrtho(0.0f, WIDTH, HEIGHT, 0.0f, 1000.0f, 21000.0f),
                VertexSorting.ORTHOGRAPHIC_Z);
        PoseStack modelView = RenderSystem.getModelViewStack();
        modelView.pushPose();
        try {
            modelView.setIdentity();
            modelView.translate(0.0f, 0.0f, -11000.0f);
            RenderSystem.applyModelViewMatrix();
            GuiGraphics graphics = new GuiGraphics(minecraft, minecraft.renderBuffers().bufferSource());
            if (report.isPresent()) {
                overlay.render(graphics, minecraft.font, 0, 0, view, report, locks,
                        TacticalPictureClientState.tick(), accessibility, roundSpeed,
                        TacticalPictureClientState.ticksSincePicture(), TacticalOverlay.LineOfSight.CLEAR, STRIP);
            }
            drawStrip(graphics, minecraft, status, zoom, accessibility);
            graphics.flush();
        } finally {
            modelView.popPose();
            RenderSystem.applyModelViewMatrix();
            RenderSystem.setProjectionMatrix(SAVED_PROJECTION, savedSorting);
        }
    }

    private static void drawStrip(GuiGraphics graphics, Minecraft minecraft, TargetStatus status, int zoom,
            AccessibilityConfig accessibility) {
        graphics.fill(0, 0, WIDTH, STRIP, STRIP_BACKING);
        Component line = TacticalConsolePanel.componentOf(status.compact());
        int colour = status.target().isPresent()
                ? ConsolePalette.stateArgb(dev.voidcraft.client.bridge.ConsoleState.SELECTED, accessibility)
                : ConsolePalette.TEXT_PRIMARY;
        int zoomWidth = 0;
        if (zoom > 1) {
            Component zoomText = TacticalConsolePanel.componentOf(ConsoleText.of(OverlayKeys.ZOOM, zoom));
            zoomWidth = minecraft.font.width(zoomText) + 4;
            graphics.drawString(minecraft.font, zoomText, WIDTH - zoomWidth + 2, 2, ConsolePalette.TEXT_INFO, true);
        }
        String clipped = minecraft.font.plainSubstrByWidth(line.getString(), WIDTH - 4 - zoomWidth);
        graphics.drawString(minecraft.font, clipped, 2, 2, colour, true);
    }

    /**
     * The overlay's view: the image's own eye and axes, the field of view it was projected with, and the
     * hull's own velocity at the camera, so closing rates and lead are relative to the ship.
     */
    static ViewPose viewOf(ViewscreenPose pose, double fovDegrees, Minecraft minecraft, long shipId) {
        ViewPose view = pose.overlayView(fovDegrees, WIDTH, HEIGHT);
        Optional<Vector3d> velocity = VsClientShipTransforms.worldVelocityAt(
                minecraft.level, shipId, pose.eye().x(), pose.eye().y(), pose.eye().z());
        return velocity.map(v -> view.withObserverVelocity(v.x, v.y, v.z)).orElse(view);
    }
}
