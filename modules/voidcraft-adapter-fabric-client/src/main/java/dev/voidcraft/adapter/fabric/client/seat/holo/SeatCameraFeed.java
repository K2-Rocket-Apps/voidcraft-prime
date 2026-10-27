package dev.voidcraft.adapter.fabric.client.seat.holo;

import dev.voidcraft.adapter.fabric.client.render.RenderPass;
import dev.voidcraft.adapter.fabric.client.seat.SeatClientState;
import dev.voidcraft.adapter.fabric.client.seat.SeatInput;
import dev.voidcraft.adapter.fabric.client.viewscreen.ViewscreenRenderTargets;
import dev.voidcraft.adapter.fabric.client.viewscreen.ViewscreenRenderer;
import dev.voidcraft.adapter.vs.client.camera.VsChaseCameraCollision;
import dev.voidcraft.adapter.vs.client.shield.VsClientShipTransforms;
import dev.voidcraft.client.helm.SeatExteriorCamera;
import dev.voidcraft.client.seat.SeatMode;
import dev.voidcraft.client.seat.holo.SeatFrame;
import dev.voidcraft.client.viewscreen.ViewscreenPose;
import java.util.Locale;
import java.util.Optional;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.network.chat.Component;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4dc;
import org.joml.Vector3d;

/** The occupant's local exterior projection, using the viewscreen's shared secondary-pass pool. */
public final class SeatCameraFeed {

    private static SeatExteriorCamera.Angle angle = SeatExteriorCamera.Angle.CHASE;
    private static boolean available;

    private SeatCameraFeed() {
    }

    /** Changes only the local camera, without opening a screen or interrupting flight. */
    public static void nextAngle() {
        angle = angle.next();
        available = false;
        ViewscreenRenderer.clearSeatView();
    }

    /** Clears a previous occupant's picture and angle. */
    public static void reset() {
        angle = SeatExteriorCamera.Angle.CHASE;
        available = false;
        ViewscreenRenderer.clearSeatView();
    }

    /** Starts a main frame; secondary passes may neither publish state nor request another image. */
    static void beginMainFrame() {
        available = false;
    }

    /** Offers at most one 512x288 local observer, bounded by the client's existing loaded view. */
    static void prepare(ClientLevel level, Optional<Long> ship, SeatFrame frame, Matrix4dc render) {
        if (RenderPass.secondary() || !SeatClientState.seated() || SeatClientState.mode() != SeatMode.FLIGHT
                || ship.isEmpty() || !ViewscreenRenderer.supported()) {
            return;
        }
        VsClientShipTransforms.blockExtent(level, ship.get()).ifPresent(extent -> {
            ViewscreenPose pose = SeatExteriorCamera.feed(render, extent, frame, angle);
            Vec3 eye = new Vec3(pose.eye().x(), pose.eye().y(), pose.eye().z());
            Vector3d chair = render.transformPosition(new Vector3d(frame.x() + 0.5, frame.y() + 1.29,
                    frame.z() + 0.5));
            double limit = Minecraft.getInstance().options.getEffectiveRenderDistance() * 16.0 * 0.75;
            double clear = VsChaseCameraCollision.clearFraction(level, eye, eye, 0.2);
            if (eye.distanceToSqr(new Vec3(chair.x, chair.y, chair.z)) <= limit * limit
                    && Double.isFinite(clear) && clear == 1) {
                available = true;
                ViewscreenRenderer.submitSeatView(pose);
            }
        });
    }

    /** The projection and its explicit unavailable/unsupported state, usable on either presentation surface. */
    static void paint(GuiGraphics graphics, int x, int y, int width, int height, boolean controls) {
        Minecraft client = Minecraft.getInstance();
        Optional<ViewscreenRenderTargets.Picture> picture = available && ViewscreenRenderer.supported()
                ? ViewscreenRenderer.seatPicture() : Optional.empty();
        graphics.fill(x, y, x + width, y + height, 0xDD03151D);
        int header = client.font.lineHeight + 4;
        int footer = controls ? client.font.lineHeight + 4 : 0;
        int imageWidth = Math.min(width - 4, Math.max(1, (height - header - footer - 4) * 16 / 9));
        int imageHeight = Math.max(1, imageWidth * 9 / 16);
        int imageX = x + (width - imageWidth) / 2;
        int imageY = y + header;
        picture.ifPresent(value -> ViewscreenRenderer.drawPicture(graphics, imageX, imageY, imageWidth, imageHeight,
                value));
        if (picture.isEmpty()) {
            String state = !ViewscreenRenderer.supported() ? "unsupported" : available ? "waiting" : "unavailable";
            centred(graphics, Component.translatable("voidcraft.seat.camera." + state), x, width,
                    imageY + imageHeight / 2 - 4, 0xFFC18A);
        }
        Component title = Component.translatable("voidcraft.seat.camera.title", Component.translatable(
                "voidcraft.seat.camera.angle." + angle.name().toLowerCase(Locale.ROOT)));
        centred(graphics, title, x, width, y + 2, 0xA2F3FF);
        if (controls) {
            centred(graphics, SeatInput.cameraHint(), x, width, y + height - client.font.lineHeight - 2, 0xA2F3FF);
        }
    }

    /** Long rebound key names and angle labels stay inside the projection. */
    private static void centred(GuiGraphics graphics, Component text, int x, int width, int y, int colour) {
        Minecraft client = Minecraft.getInstance();
        float scale = Math.min(1.0f, (width - 4.0f) / Math.max(1, client.font.width(text)));
        graphics.pose().pushPose();
        try {
            graphics.pose().translate(x + width / 2.0, y, 0);
            graphics.pose().scale(scale, scale, 1);
            graphics.drawCenteredString(client.font, text, 0, 0, colour);
        } finally {
            graphics.pose().popPose();
        }
    }
}
