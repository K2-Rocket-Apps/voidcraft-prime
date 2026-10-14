package dev.voidcraft.adapter.fabric.client.seat.holo;

import dev.voidcraft.adapter.fabric.client.bridge.AccessibilityHolder;
import dev.voidcraft.adapter.fabric.client.bridge.TacticalConsolePanel;
import dev.voidcraft.adapter.fabric.client.hud.CameraViewPose;
import dev.voidcraft.adapter.fabric.client.hud.OverlayLineOfSight;
import dev.voidcraft.adapter.fabric.client.hud.TacticalOverlayView;
import dev.voidcraft.adapter.fabric.client.seat.SeatClientState;
import dev.voidcraft.adapter.fabric.client.seat.SeatFireGroups;
import dev.voidcraft.adapter.fabric.client.seat.SeatInput;
import dev.voidcraft.adapter.fabric.client.sensor.ScienceClientState;
import dev.voidcraft.adapter.fabric.client.systems.ShipSystemsClientState;
import dev.voidcraft.adapter.fabric.client.tactical.FireResultClientState;
import dev.voidcraft.adapter.fabric.client.tactical.TacticalReadinessClientState;
import dev.voidcraft.adapter.vs.client.shield.VsClientShipTransforms;
import dev.voidcraft.client.bridge.AccessibilityConfig;
import dev.voidcraft.client.bridge.ConsolePalette;
import dev.voidcraft.client.bridge.ConsoleState;
import dev.voidcraft.client.hud.FireControlMount;
import dev.voidcraft.client.hud.ViewPose;
import dev.voidcraft.client.seat.VirtualStick;
import dev.voidcraft.client.tactical.FireFeedbackPresentation;
import dev.voidcraft.client.tactical.TacticalReading;
import java.util.Optional;
import net.fabricmc.fabric.api.client.rendering.v1.HudRenderCallback;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.network.chat.Component;

/**
 * The seated pilot's camera-conformal targeting overlay (ADR-0127 D2, Class B): drawn each frame from the camera's
 * own pose over the whole view, so a bracket sits on the direction to its contact and follows it as the head turns.
 *
 * <p>It is the Tactical console's own overlay ({@link TacticalOverlayView}: brackets sized by uncertainty, strobes,
 * edge chevrons, lock rings, lead pip, range tags), fed from the seat's own report, plus three marks of the seat's:
 * the boresight cross, the flight-path marker where the hull's own velocity points, and the last fire result under
 * the reticle. Only this client draws it, from this client's own report; nobody else ever sees it.
 *
 * <p>The overlay is drawn in its compact form: the seat's words are on its glasses (the target read-out, the contact
 * stack, the interference band), so the console's text column, whose caption speaks of dragging to look, is not drawn
 * over the view.
 *
 * <p>The seat's own state is drawn at the foot of the view: the fire group the trigger fires, whether mouse flight is
 * on, the virtual stick's ring and where it is held, and how far a stand-up or release hold has got.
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
        Optional<Long> ship = VsClientShipTransforms.shipCarrying(minecraft.player);
        // In first person the cockpit's own HUD carries everything, crisp, and the way out stands above its lower
        // displays; in third person the Tactical console's overlay is drawn over the view as before.
        boolean cockpit = SeatHoloRenderer.cockpitHud();
        holds(graphics, minecraft, width, height, accessibility, cockpit);
        if (!SeatHoloRenderer.lit() || noPower(ship)) {
            hint(graphics, minecraft, width, height, accessibility, cockpit);
        }
        if (!SeatHoloRenderer.visible()) {
            return;
        }
        if (cockpit) {
            Optional<SeatHoloRenderer.HudScene> scene = SeatHoloRenderer.hudScene();
            scene.ifPresent(hud -> SeatScreenHud.render(graphics, minecraft, hud, accessibility,
                    net.minecraft.Util.getMillis()));
            Optional<ViewPose> pose = CameraViewPose.of(minecraft, width, height);
            if (pose.isPresent() && SeatHoloRenderer.lit()) {
                LINE_OF_SIGHT.from(minecraft.gameRenderer.getMainCamera().getPosition(), ship);
                double content = scene.map(hud -> hud.look().content()).orElse(1.0);
                CockpitTargeting.render(graphics, minecraft, pose.get(), ship, LINE_OF_SIGHT,
                        FireControlMount.roundSpeed(ship.flatMap(TacticalReadinessClientState::report)),
                        accessibility, content);
            }
            return;
        }
        if (!SeatHoloRenderer.lit()) {
            return;
        }
        Optional<ViewPose> pose = CameraViewPose.of(minecraft, width, height);
        if (pose.isPresent()) {
            double roundSpeed = FireControlMount.roundSpeed(ship.flatMap(TacticalReadinessClientState::report));
            LINE_OF_SIGHT.from(minecraft.gameRenderer.getMainCamera().getPosition(), ship);
            OVERLAY.render(graphics, minecraft.font, 0, 0, pose.get(), ScienceClientState.current(),
                    ScienceClientState.locks(), ScienceClientState.tick(), accessibility, roundSpeed,
                    ScienceClientState.ticksSinceReport(), LINE_OF_SIGHT, 0);
            flightPath(graphics, pose.get(), accessibility);
            stickRing(graphics, pose.get(), accessibility);
        }
        seatLine(graphics, minecraft, width, height, ship, accessibility);
        boresight(graphics, width / 2, height / 2, accessibility);
        FireFeedbackPresentation.Line feedback = FireFeedbackPresentation.lineOf(
                ship.flatMap(FireResultClientState::latest),
                ship.map(id -> FireResultClientState.ageOfLatest(id, ScienceClientState.tick())).orElse(0L));
        Component line = TacticalConsolePanel.valueOf(TacticalReading.known(feedback.text(), feedback.state()),
                accessibility);
        // In the result's own state colour, so a hit, a miss and a refusal differ at a glance.
        graphics.drawCenteredString(minecraft.font, line, width / 2, height / 2 + 18,
                ConsolePalette.stateArgb(feedback.state(), accessibility));
        // A bank key's answer is a salvo: how many of its mounts fired and hit, the Banks page's own reading.
        Optional<dev.voidcraft.model.firecontrol.SalvoResult> salvo = ship.flatMap(FireResultClientState::salvo);
        if (salvo.isPresent()) {
            Component salvoLine = TacticalConsolePanel.valueOf(
                    dev.voidcraft.client.tactical.TacticalBanksPresentation.salvoReading(salvo), accessibility);
            graphics.drawCenteredString(minecraft.font, salvoLine, width / 2, height / 2 + 30,
                    ConsolePalette.TEXT_PRIMARY);
        }
    }

    /** Whether the ship's systems report no generation and no capacity at all: the rig's NO POWER. */
    private static boolean noPower(Optional<Long> ship) {
        return ship.flatMap(ShipSystemsClientState::projection)
                .map(report -> report.power().available() && report.power().generationWatts() == 0
                        && report.power().generationCapacityWatts() == 0)
                .orElse(false);
    }

    /** The trigger's group and mouse flight's state, above the hint line. */
    private static void seatLine(GuiGraphics graphics, Minecraft minecraft, int width, int height,
            Optional<Long> ship, AccessibilityConfig accessibility) {
        java.util.List<SeatFireGroups.Group> groups = SeatFireGroups.of(
                ship.flatMap(TacticalReadinessClientState::report));
        SeatFireGroups.Group group = groups.get(Math.floorMod(SeatClientState.fireGroup(), groups.size()));
        Component text = Component.translatable("voidcraft.seat.holo.seat_line", group.label(),
                Component.translatable(SeatClientState.mouseFlight()
                        ? "voidcraft.seat.holo.mouse_flight.on" : "voidcraft.seat.holo.mouse_flight.off"));
        // Just above the hotbar, under the lower focus displays (which stand at about a fifth of the view's height
        // from its foot): a line over them would cover their words.
        graphics.drawCenteredString(minecraft.font, text, width / 2, height - 34,
                ConsolePalette.stateArgb(ConsoleState.NORMAL, accessibility));
    }

    /**
     * The virtual stick (mouse flight): a ring at full deflection and a marker where the stick is held, so a stick
     * left deflected (it does not re-centre) is never a turn without a visible cause.
     */
    private static void stickRing(GuiGraphics graphics, ViewPose pose, AccessibilityConfig accessibility) {
        if (!SeatClientState.mouseFlight() || SeatClientState.freeLook()) {
            return;
        }
        int cx = pose.width() / 2;
        int cy = pose.height() / 2;
        double radius = pose.focalPixels() * Math.tan(Math.toRadians(VirtualStick.RADIUS_DEGREES));
        int ring = ConsolePalette.stateArgb(ConsoleState.STALE, accessibility);
        for (int angle = 0; angle < 360; angle += 10) {
            int px = cx + (int) Math.round(radius * Math.cos(Math.toRadians(angle)));
            int py = cy + (int) Math.round(radius * Math.sin(Math.toRadians(angle)));
            graphics.fill(px, py, px + 1, py + 1, ring);
        }
        if (SeatClientState.stick().magnitude() <= VirtualStick.DEAD_ZONE) {
            return;
        }
        double[] offset = SeatClientState.stick().offsetDegrees();
        int mx = cx + (int) Math.round(pose.focalPixels() * Math.tan(Math.toRadians(offset[0])));
        int my = cy + (int) Math.round(pose.focalPixels() * Math.tan(Math.toRadians(offset[1])));
        int marker = ConsolePalette.stateArgb(ConsoleState.SELECTED, accessibility);
        graphics.fill(cx, cy, cx + 1, cy + 1, marker);
        graphics.fill(mx - 2, my - 2, mx + 3, my + 3, marker);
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
        // Over the cockpit's lower displays, which stand from about four fifths of the view down.
        int top = cockpit ? (int) (height * 0.80) - 2 : height - 58;
        int colour = ConsolePalette.stateArgb(ConsoleState.WARNING, accessibility);
        graphics.fill(left, top, left + barWidth, top + 3, 0x60000000);
        graphics.fill(left, top, left + (int) Math.round(barWidth * Math.min(1.0, progress)), top + 3, colour);
        graphics.drawCenteredString(minecraft.font, label, width / 2, top - 10, colour);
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
            AccessibilityConfig accessibility, boolean cockpit) {
        Component text = Component.translatable("voidcraft.seat.holo.hint",
                minecraft.options.keyShift.getTranslatedKeyMessage(),
                SeatInput.releaseKey().orElse(Component.literal("?")));
        graphics.drawCenteredString(minecraft.font, text, width / 2, cockpit ? (int) (height * 0.735) : height - 46,
                ConsolePalette.stateArgb(ConsoleState.WARNING, accessibility));
    }
}
