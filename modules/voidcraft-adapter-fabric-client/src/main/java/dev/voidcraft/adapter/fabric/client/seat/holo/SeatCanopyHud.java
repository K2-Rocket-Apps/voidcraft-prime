package dev.voidcraft.adapter.fabric.client.seat.holo;

import dev.voidcraft.adapter.fabric.client.bridge.AccessibilityHolder;
import dev.voidcraft.adapter.fabric.client.bridge.TacticalConsolePanel;
import dev.voidcraft.adapter.fabric.client.hud.CameraViewPose;
import dev.voidcraft.adapter.fabric.client.hud.OverlayLineOfSight;
import dev.voidcraft.adapter.fabric.client.hud.TacticalOverlayView;
import dev.voidcraft.adapter.fabric.client.seat.SeatClientState;
import dev.voidcraft.adapter.fabric.client.seat.SeatInput;
import dev.voidcraft.adapter.fabric.client.sensor.ScienceClientState;
import dev.voidcraft.adapter.fabric.client.tactical.FireResultClientState;
import dev.voidcraft.adapter.fabric.client.tactical.TacticalReadinessClientState;
import dev.voidcraft.adapter.vs.client.shield.VsClientShipTransforms;
import dev.voidcraft.client.bridge.AccessibilityConfig;
import dev.voidcraft.client.bridge.ConsolePalette;
import dev.voidcraft.client.bridge.ConsoleState;
import dev.voidcraft.client.hud.FireControlMount;
import dev.voidcraft.client.hud.ViewPose;
import dev.voidcraft.client.tactical.FireFeedbackPresentation;
import dev.voidcraft.client.tactical.TacticalReading;
import java.util.Optional;
import net.fabricmc.fabric.api.client.rendering.v1.HudRenderCallback;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.network.chat.Component;

/**
 * The seated pilot's camera-conformal targeting overlay (ADR-0126 D2, Class B): drawn each frame from the camera's
 * own pose over the whole view, so a bracket sits on the direction to its contact and follows it as the head turns.
 *
 * <p>It is the Tactical console's own overlay ({@link TacticalOverlayView}: brackets sized by uncertainty, strobes,
 * edge chevrons, lock rings, lead pip, range tags), fed from the seat's own report, plus three marks of the seat's:
 * the boresight cross, the flight-path marker where the hull's own velocity points, and the last fire result under
 * the reticle. Only this client draws it, from this client's own report; nobody else ever sees it.
 *
 * <p>While seated it is also where the way out is always written (plan §6.6): when the rig is dark, or the ship has
 * no power, the stand-up and release keys are named at the foot of the view, whatever the holograms are doing.
 */
public final class SeatCanopyHud {

    private static final TacticalOverlayView OVERLAY = new TacticalOverlayView();
    private static final OverlayLineOfSight LINE_OF_SIGHT = new OverlayLineOfSight();

    private SeatCanopyHud() {
    }

    /** Registers the HUD pass. Called once at client start. */
    public static void registerAll() {
        HudRenderCallback.EVENT.register(SeatCanopyHud::render);
    }

    private static void render(GuiGraphics graphics, float tickDelta) {
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft.player == null || minecraft.options.hideGui || minecraft.screen != null
                || !SeatClientState.seated()) {
            return;
        }
        AccessibilityConfig accessibility = AccessibilityHolder.get();
        int width = graphics.guiWidth();
        int height = graphics.guiHeight();
        if (!SeatHoloRenderer.lit()) {
            hint(graphics, minecraft, width, height, accessibility);
            return;
        }
        Optional<ViewPose> pose = CameraViewPose.of(minecraft, width, height);
        Optional<Long> ship = VsClientShipTransforms.shipCarrying(minecraft.player);
        if (pose.isPresent()) {
            double roundSpeed = FireControlMount.roundSpeed(ship.flatMap(TacticalReadinessClientState::report));
            LINE_OF_SIGHT.from(minecraft.gameRenderer.getMainCamera().getPosition(), ship);
            OVERLAY.render(graphics, minecraft.font, 0, 0, pose.get(), ScienceClientState.current(),
                    ScienceClientState.locks(), ScienceClientState.tick(), accessibility, roundSpeed,
                    ScienceClientState.ticksSinceReport(), LINE_OF_SIGHT, -1, 34);
            flightPath(graphics, pose.get(), accessibility);
        }
        boresight(graphics, width / 2, height / 2, accessibility);
        FireFeedbackPresentation.Line feedback = FireFeedbackPresentation.lineOf(
                ship.flatMap(FireResultClientState::latest),
                ship.map(id -> FireResultClientState.ageOfLatest(id, ScienceClientState.tick())).orElse(0L));
        Component line = TacticalConsolePanel.valueOf(TacticalReading.known(feedback.text(), feedback.state()),
                accessibility);
        graphics.drawCenteredString(minecraft.font, line, width / 2, height / 2 + 18, ConsolePalette.TEXT_PRIMARY);
        // A bank key's answer is a salvo: how many of its mounts fired and hit, the Banks page's own reading.
        Optional<dev.voidcraft.model.firecontrol.SalvoResult> salvo = ship.flatMap(FireResultClientState::salvo);
        if (salvo.isPresent()) {
            Component salvoLine = TacticalConsolePanel.valueOf(
                    dev.voidcraft.client.tactical.TacticalBanksPresentation.salvoReading(salvo), accessibility);
            graphics.drawCenteredString(minecraft.font, salvoLine, width / 2, height / 2 + 30,
                    ConsolePalette.TEXT_PRIMARY);
        }
    }

    /** A small open cross on the ship's boresight, which the seated camera looks along at rest. */
    private static void boresight(GuiGraphics graphics, int cx, int cy, AccessibilityConfig accessibility) {
        int argb = ConsolePalette.stateArgb(ConsoleState.NORMAL, accessibility);
        graphics.fill(cx - 9, cy, cx - 3, cy + 1, argb);
        graphics.fill(cx + 3, cy, cx + 9, cy + 1, argb);
        graphics.fill(cx, cy - 9, cx + 1, cy - 3, argb);
        graphics.fill(cx, cy + 3, cx + 1, cy + 9, argb);
    }

    /** Where the hull is going: her velocity's direction projected through the camera, when it is known and ahead. */
    private static void flightPath(GuiGraphics graphics, ViewPose pose, AccessibilityConfig accessibility) {
        if (!pose.observerVelocityKnown()) {
            return;
        }
        double vx = pose.observerVelocityX();
        double vy = pose.observerVelocityY();
        double vz = pose.observerVelocityZ();
        double speed = Math.sqrt(vx * vx + vy * vy + vz * vz);
        if (speed < 0.5) {
            return;
        }
        double x = vx * pose.rightX() + vy * pose.rightY() + vz * pose.rightZ();
        double y = vx * pose.upX() + vy * pose.upY() + vz * pose.upZ();
        double z = vx * pose.forwardX() + vy * pose.forwardY() + vz * pose.forwardZ();
        if (z <= 0.0) {
            return;
        }
        double scale = pose.focalPixels() / z;
        int sx = (int) Math.round(pose.width() / 2.0 + x * scale);
        int sy = (int) Math.round(pose.height() / 2.0 - y * scale);
        if (sx < 0 || sy < 0 || sx > pose.width() || sy > pose.height()) {
            return;
        }
        int argb = ConsolePalette.stateArgb(ConsoleState.FRIENDLY, accessibility);
        // A circle with wings and a tail: the conventional flight-path marker.
        for (int angle = 0; angle < 360; angle += 30) {
            int px = sx + (int) Math.round(4 * Math.cos(Math.toRadians(angle)));
            int py = sy + (int) Math.round(4 * Math.sin(Math.toRadians(angle)));
            graphics.fill(px, py, px + 1, py + 1, argb);
        }
        graphics.fill(sx - 10, sy, sx - 5, sy + 1, argb);
        graphics.fill(sx + 5, sy, sx + 10, sy + 1, argb);
        graphics.fill(sx, sy - 8, sx + 1, sy - 5, argb);
    }

    /** The way out, named at the foot of the view while the rig is dark. */
    private static void hint(GuiGraphics graphics, Minecraft minecraft, int width, int height,
            AccessibilityConfig accessibility) {
        Component text = Component.translatable("voidcraft.seat.holo.hint",
                minecraft.options.keyShift.getTranslatedKeyMessage(),
                SeatInput.releaseKey().orElse(Component.literal("?")));
        graphics.drawCenteredString(minecraft.font, text, width / 2, height - 72,
                ConsolePalette.stateArgb(ConsoleState.WARNING, accessibility));
    }
}
