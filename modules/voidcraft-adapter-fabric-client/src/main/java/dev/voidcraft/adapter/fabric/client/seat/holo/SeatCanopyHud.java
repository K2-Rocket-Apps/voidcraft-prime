package dev.voidcraft.adapter.fabric.client.seat.holo;

import dev.voidcraft.adapter.fabric.client.bridge.AccessibilityHolder;
import dev.voidcraft.adapter.fabric.client.hud.CameraViewPose;
import dev.voidcraft.adapter.fabric.client.hud.OverlayLineOfSight;
import dev.voidcraft.adapter.fabric.client.hud.TacticalOverlayView;
import dev.voidcraft.adapter.fabric.client.seat.SeatClientState;
import dev.voidcraft.adapter.fabric.client.seat.SeatInput;
import dev.voidcraft.adapter.fabric.client.seat.FighterFlightInput;
import dev.voidcraft.adapter.fabric.client.ship.ClientShips;
import dev.voidcraft.adapter.fabric.client.systems.ShipSystemsClientState;
import dev.voidcraft.adapter.fabric.client.tactical.TacticalReadinessClientState;
import dev.voidcraft.client.bridge.AccessibilityConfig;
import dev.voidcraft.client.bridge.ConsolePalette;
import dev.voidcraft.client.bridge.ConsoleState;
import dev.voidcraft.client.hud.FireControlMount;
import dev.voidcraft.client.hud.ViewPose;
import java.util.Optional;
import net.fabricmc.fabric.api.client.rendering.v1.HudRenderCallback;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.network.chat.Component;

/**
 * The seated pilot's screen pass (ADR-0131, as Amendment 1 draws it): in first person the cockpit's readouts
 * ({@link SeatScreenHud}), and from any camera the camera-conformal targeting marks ({@link CockpitTargeting}), the
 * same frame the Tactical console's overlay ({@link TacticalOverlayView}) computes, drawn with the seat's own pen and
 * fed from the seat's own report. Only this client draws it, from this client's own reports; nobody else sees it.
 *
 * <p>While seated it is also where the way out is always written (plan §6.6): how far a stand-up or release hold has
 * got, and, when the rig is dark or the ship has no power, the stand-up and release keys, in plain vanilla text that
 * depends on nothing the holograms are doing.
 */
public final class SeatCanopyHud {

    private static final OverlayLineOfSight LINE_OF_SIGHT = new OverlayLineOfSight();

    private SeatCanopyHud() {
    }

    /** Registers the HUD pass. Called once at client start. */
    public static void registerAll() {
        HudRenderCallback.EVENT.register(SeatCanopyHud::render);
    }

    private static void render(GuiGraphics graphics, float tickDelta) {
        if (!draw(graphics)) {
            SeatScreenHud.notDrawn();
        }
        wayOut(graphics);
    }

    /**
     * The way out (plan §6.6), drawn last so nothing covers it: how far a stand-up or release hold has got, and, when
     * the rig is dark or the ship has no power, the keys that stand up and release control.
     */
    private static void wayOut(GuiGraphics graphics) {
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft.player == null || minecraft.options.hideGui || minecraft.screen != null
                || !SeatClientState.seated()) {
            return;
        }
        AccessibilityConfig accessibility = AccessibilityHolder.get();
        boolean cockpit = SeatHoloRenderer.cockpitHud();
        int width = graphics.guiWidth();
        int height = graphics.guiHeight();
        holds(graphics, minecraft, width, height, accessibility, cockpit);
        if (dev.voidcraft.adapter.fabric.client.gamepad.Gamepad.active()) {
            return; // SeatWheel supplies the current device's controls, including the way out.
        }
        if (FighterFlightInput.active()) {
            String style = minecraft.font.plainSubstrByWidth(
                    FighterFlightInput.styleHint().getString(), width - 12);
            graphics.fill(3, height - 27, Math.min(width - 3, minecraft.font.width(style) + 9),
                    height - 15, 0xB0000000);
            graphics.drawString(minecraft.font, style, 6, height - 25, 0xFFBDEEF2);
            if (FighterFlightInput.style() == dev.voidcraft.model.helm.PilotControlStyle.MOUSE_HELM
                    || FighterFlightInput.style() == dev.voidcraft.model.helm.PilotControlStyle.SPRING_STICK) {
                int x = width / 2;
                int y = height / 2;
                graphics.renderOutline(x - 24, y - 24, 49, 49, 0x8877CEDD);
                int sx = x + (int) (FighterFlightInput.stickHorizontal() * 24);
                int sy = y + (int) (FighterFlightInput.stickVertical() * 24);
                graphics.fill(sx - 2, sy - 2, sx + 3, sy + 3, 0xFFFFCC66);
            }
        }
        if (FighterFlightInput.active()) {
            var aim = FighterFlightInput.aimDirection();
            var view = CameraViewPose.of(minecraft, width, height);
            if (aim.isPresent() && view.isPresent()) {
                var point = new dev.voidcraft.client.hud.ViewProjection.ViewPoint();
                var direction = aim.orElseThrow();
                if (dev.voidcraft.client.hud.ViewProjection.directionToView(view.orElseThrow(),
                        direction.x, direction.y, direction.z, point)) {
                    int x = (int) point.screenX();
                    int y = (int) point.screenY();
                    graphics.renderOutline(x - 5, y - 5, 11, 11, 0xFFFFCC66);
                    graphics.drawString(minecraft.font, "AIM", x + 8, y - 4, 0xFFFFCC66);
                }
            }
        }
        String controls = minecraft.font.plainSubstrByWidth(FighterFlightInput.hint().getString(), width - 12);
        graphics.fill(3, height - 14, Math.min(width - 3, minecraft.font.width(controls) + 9), height - 1, 0xB0000000);
        graphics.drawString(minecraft.font, controls, 6, height - 12, 0xFFBDEEF2);
        if (!SeatHoloRenderer.lit() || noPower(ClientShips.engine().shipCarrying(minecraft.player))) {
            hint(graphics, minecraft, width, height, accessibility, cockpit);
        }
    }

    /** Draws the pass, and answers whether the cockpit's screen HUD was drawn this frame. */
    private static boolean draw(GuiGraphics graphics) {
        Minecraft minecraft = Minecraft.getInstance();
        boolean seated = SeatClientState.seated();
        boolean cockpit = SeatHoloRenderer.cockpitHud();
        if (minecraft.player == null || minecraft.options.hideGui || minecraft.screen != null
                || (!seated && !cockpit)) {
            return false;
        }
        AccessibilityConfig accessibility = AccessibilityHolder.get();
        int width = graphics.guiWidth();
        int height = graphics.guiHeight();
        Optional<Long> ship = ClientShips.engine().shipCarrying(minecraft.player);
        if (!SeatHoloRenderer.visible()) {
            return false;
        }
        // The cockpit's readouts in first person; the targeting marks over the view from any camera, drawn last so
        // nothing covers them.
        Optional<SeatHoloRenderer.HudScene> scene = SeatHoloRenderer.hudScene();
        boolean drawn = false;
        if (cockpit && scene.isPresent()) {
            SeatScreenHud.render(graphics, minecraft, scene.get(), accessibility, net.minecraft.Util.getMillis());
            drawn = true;
        }
        if (!SeatHoloRenderer.lit()) {
            return drawn;
        }
        Optional<ViewPose> pose = CameraViewPose.of(minecraft, width, height);
        if (pose.isPresent()) {
            LINE_OF_SIGHT.from(minecraft.gameRenderer.getMainCamera().getPosition(), ship);
            double content = scene.map(hud -> hud.look().content()).orElse(1.0);
            CockpitTargeting.render(graphics, minecraft, pose.get(), ship, LINE_OF_SIGHT,
                    FireControlMount.roundSpeed(ship.flatMap(TacticalReadinessClientState::report)),
                    accessibility, content, cockpit, scene.map(SeatHoloRenderer.HudScene::nose));
        }
        return drawn;
    }

    /** Whether the ship's systems report no generation and no capacity at all: the rig's NO POWER. */
    private static boolean noPower(Optional<Long> ship) {
        return ship.flatMap(ShipSystemsClientState::projection)
                .map(report -> report.power().available() && report.power().generationWatts() == 0
                        && report.power().generationCapacityWatts() == 0)
                .orElse(false);
    }

    /** How far a stand-up or release hold has got, as a filling bar with its name. */
    private static void holds(GuiGraphics graphics, Minecraft minecraft, int width, int height,
            AccessibilityConfig accessibility, boolean cockpit) {
        double stand = SeatInput.standProgress();
        double release = SeatInput.releaseProgress();
        if (stand <= 0.0 && release <= 0.0) {
            return;
        }
        boolean standing = stand >= release;
        double progress = standing ? stand : release;
        Component label = Component.translatable(standing ? "voidcraft.seat.holo.hold.stand"
                : "voidcraft.seat.holo.hold.release");
        int barWidth = 120;
        int left = width / 2 - barWidth / 2;
        // Under the reticle, above the dash's cards (ADR-0131 Amendment 2).
        int top = cockpit ? (int) (height * 0.565) : height - 58;
        int colour = ConsolePalette.stateArgb(ConsoleState.WARNING, accessibility);
        graphics.fill(left, top, left + barWidth, top + 3, 0x60000000);
        graphics.fill(left, top, left + (int) Math.round(barWidth * Math.min(1.0, progress)), top + 3, colour);
        if (cockpit) {
            // Beside the bar, so the label does not cross the reticle's rings above it.
            graphics.drawString(minecraft.font, label, left + barWidth + 6, top - 3, colour);
        } else {
            graphics.drawCenteredString(minecraft.font, label, width / 2, top - 10, colour);
        }
    }

    /** The way out, named at the foot of the view while the rig is dark. */
    private static void hint(GuiGraphics graphics, Minecraft minecraft, int width, int height,
            AccessibilityConfig accessibility, boolean cockpit) {
        Component text = Component.translatable("voidcraft.seat.holo.hint",
                dev.voidcraft.adapter.fabric.client.seat.FighterFlightInput.exitKey(),
                SeatInput.releaseKey().orElse(Component.literal("?")));
        graphics.drawCenteredString(minecraft.font, text, width / 2, cockpit ? (int) (height * 0.585) : height - 46,
                ConsolePalette.stateArgb(ConsoleState.WARNING, accessibility));
    }
}
