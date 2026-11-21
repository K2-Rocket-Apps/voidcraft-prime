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
import dev.voidcraft.client.viewscreen.ViewerHeader;
import dev.voidcraft.client.viewscreen.ViewscreenImage;
import dev.voidcraft.client.viewscreen.ViewscreenStrip;
import dev.voidcraft.client.viewscreen.ViewscreenPose;
import dev.voidcraft.model.viewscreen.ViewerView;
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
 * <p>ADR-0083 / issue #626: the picture follows screen-space coverage from 512×288 up to the selected
 * native cap (at most 3840×2160). The overlay keeps its own logical view — 256×144, 320×180 or 384×216
 * by panel height — rasterized into that viewport, including fractional pixel scales. Text keeps its
 * physical share of the panel rather than shrinking as picture detail rises. Issue #215's 512×288
 * picture and 256×144 layout remain the minimum legacy picture.
 *
 * <p>ADR-0078 D7: the strip is a two-line header. The first line says what the picture is — the camera,
 * the zoom, whether it is tracking and whether the track holds — and, on the right, whether anybody is
 * at Tactical; the second is the target read-out while somebody is. The camera line is drawn whether
 * or not a picture has arrived: it is about the screen, not the seat. Both lines stop short of the
 * badge's column ({@link ViewscreenStrip}), dropping their least important trailing fields to fit.
 */
final class ViewscreenTacticalOverlay {

    /** Real pixels per overlay pixel on Issue #215's picture. */
    static final double SCALE = ViewscreenImage.SMALLEST.scale();

    /** The overlay's logical width on a small panel: Issue #215's layout. */
    static final int WIDTH = ViewscreenImage.SMALLEST.overlayWidth();

    /** The overlay's logical height on a small panel. */
    static final int HEIGHT = ViewscreenImage.SMALLEST.overlayHeight();

    /** The header's height at the top of the view, which tags keep clear of: two lines. */
    static final int STRIP = 21;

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
     * @param reticle the slot's own target reticle, the Tactical console's, drawn on the selected contact
     * @param pose where the image was taken from
     * @param fovDegrees the vertical field of view the image was projected with
     * @param zoom the magnification that field of view carries, shown when it is not 1x
     * @param shipId the engine id of the ship the screen is on
     * @param viewerView what the ship's viewer shows, for the header
     * @param track what tracking is doing, for the header
     * @param image the picture's size and the overlay's layout in it
     */
    static void draw(RenderTarget target, TacticalOverlayView overlay,
            dev.voidcraft.adapter.fabric.client.bridge.HoloTargetReticle reticle, ViewscreenPose pose,
            double fovDegrees,
            int zoom, long shipId, ViewerView viewerView, ViewerHeader.Track track, ViewscreenImage image) {
        Optional<TacticalPictureProjection> picture = TacticalPictureClientState.pictureFor(shipId);
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft.level == null) {
            return;
        }
        int width = image.overlayWidth();
        int height = image.overlayHeight();
        ViewPose view = viewOf(pose, fovDegrees, minecraft, shipId, width, height);
        Optional<ScienceProjection> report = picture.filter(TacticalPictureProjection::manned)
                .map(TacticalPictureProjection::picture);
        LockTracker locks = TacticalPictureClientState.locks();
        AccessibilityConfig accessibility = AccessibilityHolder.get();
        List<Readout> readouts = new ArrayList<>(locks.size());
        for (int index = 0; index < locks.size(); index++) {
            readouts.add(locks.track(index).readout());
        }
        TargetStatus status = picture.isEmpty()
                ? TargetStatus.NO_PICTURE
                : picture.get().manned()
                        ? TargetStatus.of(report, readouts, Optional.of(new TargetStatus.Viewpoint(view.eyeX(),
                                view.eyeY(), view.eyeZ(), view.observerVelocityKnown(), view.observerVelocityX(),
                                view.observerVelocityY(), view.observerVelocityZ())),
                                TacticalPictureClientState.ticksSincePicture())
                        : TargetStatus.UNMANNED;
        double roundSpeed = FireControlMount.roundSpeed(TacticalReadinessClientState.report(shipId));

        RenderSystem.clear(GL11.GL_DEPTH_BUFFER_BIT, Minecraft.ON_OSX);
        SAVED_PROJECTION.set(RenderSystem.getProjectionMatrix());
        VertexSorting savedSorting = RenderSystem.getVertexSorting();
        RenderSystem.setProjectionMatrix(ORTHO.setOrtho(0.0f, width, height, 0.0f, 1000.0f, 21000.0f),
                VertexSorting.ORTHOGRAPHIC_Z);
        PoseStack modelView = RenderSystem.getModelViewStack();
        modelView.pushPose();
        try {
            modelView.setIdentity();
            modelView.translate(0.0f, 0.0f, -11000.0f);
            RenderSystem.applyModelViewMatrix();
            GuiGraphics graphics = new GuiGraphics(minecraft, minecraft.renderBuffers().bufferSource());
            if (report.isPresent()) {
                overlay.reticleElsewhere(true);
                overlay.render(graphics, minecraft.font, 0, 0, view, report, locks,
                        TacticalPictureClientState.tick(), accessibility, roundSpeed,
                        TacticalPictureClientState.ticksSincePicture(), TacticalOverlay.LineOfSight.CLEAR, STRIP);
                graphics.flush();
                // The selected contact wears the Tactical console's own reticle (Issue #505), in the picture.
                // No word under it: the strip's second line already says the lock.
                reticle.draw(graphics, minecraft.font, image.scale(), image.scale(), overlay.frame(), locks, width,
                        height, accessibility, 1.0, false);
            }
            drawStrip(graphics, minecraft, status, zoom, accessibility, viewerView, track, width);
            graphics.flush();
        } finally {
            modelView.popPose();
            RenderSystem.applyModelViewMatrix();
            RenderSystem.setProjectionMatrix(SAVED_PROJECTION, savedSorting);
        }
    }

    private static void drawStrip(GuiGraphics graphics, Minecraft minecraft, TargetStatus status, int zoom,
            AccessibilityConfig accessibility, ViewerView viewerView, ViewerHeader.Track track, int width) {
        boolean manned = status.source() == TargetStatus.Source.PICTURE;
        graphics.fill(0, 0, width, manned ? STRIP : STRIP / 2 + 1, STRIP_BACKING);
        // The badge on the right of line one: whether anybody is at Tactical.
        Component tactical = TacticalConsolePanel.componentOf(ViewerHeader.tactical(status.source()));
        int badgeWidth = minecraft.font.width(tactical);
        int badgeX = ViewscreenStrip.badgeX(width, badgeWidth);
        int tacticalColour = manned
                ? ConsolePalette.stateArgb(dev.voidcraft.client.bridge.ConsoleState.NORMAL, accessibility)
                : ConsolePalette.stateArgb(dev.voidcraft.client.bridge.ConsoleState.WARNING, accessibility);
        graphics.drawString(minecraft.font, tactical, badgeX, 2, tacticalColour, true);
        // Both header lines stop short of the badge's column, each in the fullest of its forms that fits
        // there (ADR-0078 D7): seen at an angle, a line that ran on under the badge lay across it.
        int room = ViewscreenStrip.room(width, badgeWidth);
        ViewscreenStrip.Line camera = ViewscreenStrip.fit(
                resolved(ViewerHeader.leftForms(viewerView, zoom, track)), room, minecraft.font::width);
        int cameraColour = track == ViewerHeader.Track.OUT_OF_ARC || track == ViewerHeader.Track.NO_TARGET
                ? ConsolePalette.stateArgb(dev.voidcraft.client.bridge.ConsoleState.WARNING, accessibility)
                : ConsolePalette.TEXT_INFO;
        graphics.drawString(minecraft.font, camera.text(), ViewscreenStrip.MARGIN, 2, cameraColour, true);
        int readoutWidth = 0;
        if (manned) {
            // Line two: the target read-out, while somebody is at Tactical to have one.
            ViewscreenStrip.Line line = ViewscreenStrip.fit(resolved(status.compactForms()), room,
                    minecraft.font::width);
            int colour = status.target().isPresent()
                    ? ConsolePalette.stateArgb(dev.voidcraft.client.bridge.ConsoleState.SELECTED, accessibility)
                    : ConsolePalette.TEXT_PRIMARY;
            graphics.drawString(minecraft.font, line.text(), ViewscreenStrip.MARGIN, 12, colour, true);
            readoutWidth = line.width();
        }
        lastCameraWidth = camera.width();
        lastReadoutWidth = readoutWidth;
        lastBadgeX = badgeX;
        lastBadgeWidth = badgeWidth;
        lastStripWidth = width;
    }

    /** The widths the last strip was drawn with, for a harness that audits it; see {@link #lastStrip}. */
    private static volatile int lastCameraWidth;
    private static volatile int lastReadoutWidth;
    private static volatile int lastBadgeX;
    private static volatile int lastBadgeWidth;
    private static volatile int lastStripWidth = WIDTH;

    /**
     * The last header drawn, measured with the client's own font: the camera line's width, the read-out's,
     * the badge's left edge and its width, and the strip's own width, in overlay pixels. Both lines start at
     * {@link ViewscreenStrip#MARGIN} and end before the badge's left edge less {@link ViewscreenStrip#BADGE_GAP}.
     *
     * @return {camera width, read-out width, badge x, badge width, strip width}
     */
    static int[] lastStrip() {
        return new int[] {lastCameraWidth, lastReadoutWidth, lastBadgeX, lastBadgeWidth, lastStripWidth};
    }

    private static List<String> resolved(List<ConsoleText> forms) {
        List<String> texts = new ArrayList<>(forms.size());
        for (ConsoleText form : forms) {
            texts.add(TacticalConsolePanel.componentOf(form).getString());
        }
        return texts;
    }

    /**
     * The overlay's view: the image's own eye and axes, the field of view it was projected with, and the
     * hull's own velocity at the camera, so closing rates and lead are relative to the ship.
     */
    static ViewPose viewOf(ViewscreenPose pose, double fovDegrees, Minecraft minecraft, long shipId, int width,
            int height) {
        ViewPose view = pose.overlayView(fovDegrees, width, height);
        Optional<Vector3d> velocity = VsClientShipTransforms.worldVelocityAt(
                minecraft.level, shipId, pose.eye().x(), pose.eye().y(), pose.eye().z());
        return velocity.map(v -> view.withObserverVelocity(v.x, v.y, v.z)).orElse(view);
    }
}
