package dev.voidcraft.adapter.fabric.client.seat.holo;

import dev.voidcraft.adapter.fabric.client.bridge.TacticalConsolePanel;
import dev.voidcraft.adapter.fabric.client.seat.SeatClientState;
import dev.voidcraft.adapter.fabric.client.seat.SeatFireGroups;
import dev.voidcraft.adapter.fabric.client.sensor.ScienceClientState;
import dev.voidcraft.adapter.fabric.client.tactical.FireResultClientState;
import dev.voidcraft.adapter.fabric.client.tactical.TacticalReadinessClientState;
import dev.voidcraft.client.bridge.AccessibilityConfig;
import dev.voidcraft.client.hud.OverlayContacts;
import dev.voidcraft.client.hud.OverlayFrame;
import dev.voidcraft.client.hud.OverlayMark;
import dev.voidcraft.client.hud.TacticalOverlay;
import dev.voidcraft.client.hud.ViewPose;
import dev.voidcraft.client.seat.VirtualStick;
import dev.voidcraft.client.tactical.FireFeedbackPresentation;
import dev.voidcraft.client.tactical.TacticalReading;
import dev.voidcraft.contract.sensor.ScienceProjection;
import dev.voidcraft.model.lock.LockState;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.network.chat.Component;

/**
 * The cockpit's camera-conformal targeting marks (ADR-0127 D1 Class B, as Amendment 1 draws them in first person):
 * the same marks the Tactical console's overlay computes ({@link TacticalOverlay#compute}, from the seat's own
 * report), drawn with the seated HUD's pen so they are as crisp as the rest of it: thin corner brackets in the
 * relation's colour, a designator over the selected contact, a lock diamond, the lead pip, sector strobes as faint
 * edge ticks, and edge chevrons, each with a small tag.
 *
 * <p>Beside them the seat's own marks: the boresight, the flight-path marker, the virtual stick's ring, the trigger's
 * group and the last fire result. Only this client draws any of it, from this client's own reports.
 */
final class CockpitTargeting {

    private static final OverlayFrame FRAME = new OverlayFrame();
    private static ScienceProjection decoded;
    private static OverlayContacts contacts = OverlayContacts.EMPTY;

    private CockpitTargeting() {
    }

    /**
     * Draws the marks.
     *
     * @param graphics the HUD's graphics
     * @param minecraft the client
     * @param pose the camera's pose, in GUI pixels
     * @param ship the ship the seat is in
     * @param sight what the camera's line of sight is blocked by
     * @param roundSpeed the round speed the lead pip assumes
     * @param accessibility the viewer's settings
     * @param alpha how much of it is drawn: the rig's content, so it boots and fades with the rest
     */
    static void render(GuiGraphics graphics, Minecraft minecraft, ViewPose pose, Optional<Long> ship,
            TacticalOverlay.LineOfSight sight, double roundSpeed, AccessibilityConfig accessibility, double alpha) {
        ScienceProjection current = ScienceClientState.current().orElse(null);
        if (current != decoded) {
            decoded = current;
            contacts = current == null ? OverlayContacts.EMPTY : OverlayContacts.of(current);
        }
        TacticalOverlay.compute(pose, contacts, accessibility, roundSpeed, ScienceClientState.tick(),
                ScienceClientState.ticksSinceReport(), sight, FRAME);
        HudInk ink = new HudInk(graphics, minecraft.font, minecraft.getWindow());
        ink.alpha = alpha;
        boolean still = accessibility.motionReduced();
        long nowMs = net.minecraft.Util.getMillis();
        ink.begin();
        for (int i = 0; i < FRAME.size(); i++) {
            mark(ink, FRAME.mark(i), nowMs, still);
        }
        boresight(ink, pose);
        flightPath(ink, pose);
        stickRing(ink, pose);
        ink.end();
        for (int i = 0; i < FRAME.size(); i++) {
            tag(ink, FRAME.mark(i));
        }
        words(ink, ship, accessibility);
    }

    private static double strength(OverlayMark mark) {
        double emphasis = switch (mark.emphasis()) {
            case SELECTED -> 1.0;
            case NORMAL -> 0.8;
            case MUTED -> 0.45;
        };
        return emphasis * mark.drawnOpacity();
    }

    private static int rgb(OverlayMark mark) {
        return SeatScreenHud.relationRgb(mark.relation());
    }

    private static void mark(HudInk ink, OverlayMark mark, long nowMs, boolean still) {
        int rgb = rgb(mark);
        double s = strength(mark);
        switch (mark.kind()) {
            case BRACKET -> bracket(ink, mark, rgb, s, nowMs, still);
            case STROBE -> strobe(ink, mark, rgb, s);
            case CHEVRON -> chevron(ink, mark, rgb, s);
            default -> throw new IllegalStateException(mark.kind().name());
        }
        if (mark.pip()) {
            double r = 3.0;
            ink.arc(mark.pipX(), mark.pipY(), r, 0.0, Math.PI * 2.0, rgb, s);
            ink.hair(mark.x(), mark.y(), mark.pipX(), mark.pipY(), rgb, s * 0.35);
        }
    }

    /** Four thin corners, as wide as the fix is loose; the selected contact carries a designator and its lock. */
    private static void bracket(HudInk ink, OverlayMark mark, int rgb, double s, long nowMs, boolean still) {
        double x = mark.x();
        double y = mark.y();
        double fix = Math.max(5.0, mark.halfSize());
        // A tight bracket on the believed position; when the fix is looser than that, its uncertainty is a faint
        // broken ring round it, so a loose fix reads honestly without corners floating far from the ship.
        double h = Math.min(fix, 11.0);
        double arm = Math.max(2.5, h * 0.45);
        for (int sx = -1; sx <= 1; sx += 2) {
            for (int sy = -1; sy <= 1; sy += 2) {
                double cx = x + sx * h;
                double cy = y + sy * h;
                ink.line(cx, cy, cx - sx * arm, cy, rgb, s);
                ink.line(cx, cy, cx, cy - sy * arm, rgb, s);
            }
        }
        if (fix > h + 3.0) {
            for (int i = 0; i < 16; i++) {
                double a0 = i * Math.PI / 8.0;
                ink.arc(x, y, fix, a0, a0 + Math.PI / 16.0, rgb, s * 0.3);
            }
        }
        // The designator, the lock and its progress hug the believed position itself, not the box.
        double ring = h + 5.0;
        if (mark.emphasis() == OverlayMark.Emphasis.SELECTED) {
            double top = y - ring - 4.0;
            ink.line(x - 3.0, top - 3.0, x, top, rgb, s);
            ink.line(x, top, x + 3.0, top - 3.0, rgb, s);
        }
        LockState lock = mark.lockOrNull();
        if (lock == LockState.LOCKED) {
            // Locked: a diamond round the position, turning slowly, in the hostile red whatever the relation.
            double spin = still ? 0.0 : (nowMs % 6000L) / 6000.0 * Math.PI / 2.0;
            for (int i = 0; i < 4; i++) {
                double a0 = spin + i * Math.PI / 2.0;
                double a1 = a0 + Math.PI / 2.0;
                ink.line(x + Math.cos(a0) * ring, y + Math.sin(a0) * ring, x + Math.cos(a1) * ring,
                        y + Math.sin(a1) * ring, HudInk.RED, 0.9 * s);
            }
        } else if (lock == LockState.ACQUIRING || lock == LockState.DEGRADED) {
            double progress = mark.lockProgressPermille() / 1000.0;
            ink.arc(x, y, ring, -Math.PI / 2.0, -Math.PI / 2.0 + Math.PI * 2.0 * progress, HudInk.AMBER, 0.9 * s);
        }
        if (mark.occluded()) {
            ink.hair(x - h, y + h + 2.0, x + h, y + h + 2.0, rgb, s * 0.5);
        }
    }

    /** A bearing with no position: two short ticks where each sector edge meets the view's edge, and a faint line. */
    private static void strobe(HudInk ink, OverlayMark mark, int rgb, double s) {
        if (mark.fromEdgeVisible()) {
            edge(ink, mark.fromX1(), mark.fromY1(), mark.fromX2(), mark.fromY2(), rgb, s);
        }
        if (mark.toEdgeVisible()) {
            edge(ink, mark.toX1(), mark.toY1(), mark.toX2(), mark.toY2(), rgb, s);
        }
    }

    private static void edge(HudInk ink, double x1, double y1, double x2, double y2, int rgb, double s) {
        double length = Math.hypot(x2 - x1, y2 - y1);
        if (length < 1.0) {
            return;
        }
        double ux = (x2 - x1) / length;
        double uy = (y2 - y1) / length;
        double tick = Math.min(14.0, length * 0.2);
        ink.line(x1, y1, x1 + ux * tick, y1 + uy * tick, rgb, s * 0.8);
        ink.line(x2, y2, x2 - ux * tick, y2 - uy * tick, rgb, s * 0.8);
        ink.hair(x1, y1, x2, y2, rgb, s * 0.05);
    }

    /** A contact out of view: an open arrowhead on the view's edge, pointing to it. */
    private static void chevron(HudInk ink, OverlayMark mark, int rgb, double s) {
        double a = mark.chevronAngle();
        double x = mark.x();
        double y = mark.y();
        double size = 5.0;
        double tipX = x + Math.cos(a) * size;
        double tipY = y + Math.sin(a) * size;
        double back = a + Math.PI;
        for (double side : new double[] {-0.6, 0.6}) {
            ink.line(tipX, tipY, tipX + Math.cos(back + side) * size * 1.4, tipY + Math.sin(back + side) * size * 1.4,
                    rgb, s);
        }
    }

    /** A bracket's tag: its token and range, small, beside the box's upper right corner. */
    private static void tag(HudInk ink, OverlayMark mark) {
        if (mark.kind() != OverlayMark.Kind.BRACKET && mark.kind() != OverlayMark.Kind.CHEVRON) {
            return;
        }
        String range = switch (mark.range()) {
            case METRES -> mark.rangeMetres() >= 10_000.0
                    ? String.format(Locale.ROOT, "%.1f KM", mark.rangeMetres() / 1000.0)
                    : String.format(Locale.ROOT, "%.0f M", mark.rangeMetres());
            case BAND -> "RNG " + (mark.rangeBucket() + 1) + "/" + mark.rangeBucketCount();
            case NONE -> "";
        };
        String closing = mark.closing() ? String.format(Locale.ROOT, "  %+.0f", -mark.closingMetresPerSecond()) : "";
        String label = "#" + mark.token().value() + (range.isEmpty() ? "" : "  " + range) + closing;
        double h = mark.kind() == OverlayMark.Kind.BRACKET ? Math.min(Math.max(5.0, mark.halfSize()), 11.0) + 5.0 : 6.0;
        double x = mark.x() + h + 3.0;
        double y = mark.y() - h - ink.line * 0.2;
        Component text = Component.literal(label);
        if (x + ink.textWidth(text) > ink.width - 2.0) {
            x = mark.x() - h - 3.0 - ink.textWidth(text);
        }
        ink.text(text, x, Math.max(1.0, y), rgb(mark), strength(mark));
    }

    /** A small open cross on the ship's boresight, which the seated camera looks along at rest. */
    private static void boresight(HudInk ink, ViewPose pose) {
        double cx = pose.width() / 2.0;
        double cy = pose.height() / 2.0;
        double inner = 3.0;
        double outer = 8.0;
        ink.line(cx - outer, cy, cx - inner, cy, HudInk.INK, 0.85);
        ink.line(cx + inner, cy, cx + outer, cy, HudInk.INK, 0.85);
        ink.line(cx, cy + inner, cx, cy + outer * 0.7, HudInk.INK, 0.85);
        ink.dot(cx, cy, 0.6, HudInk.INK, 0.8);
    }

    /** Where the hull is going: her velocity's direction projected through the camera, when known and ahead. */
    private static void flightPath(HudInk ink, ViewPose pose) {
        if (!pose.observerVelocityKnown()) {
            return;
        }
        double vx = pose.observerVelocityX();
        double vy = pose.observerVelocityY();
        double vz = pose.observerVelocityZ();
        if (Math.sqrt(vx * vx + vy * vy + vz * vz) < 0.5) {
            return;
        }
        double x = vx * pose.rightX() + vy * pose.rightY() + vz * pose.rightZ();
        double y = vx * pose.upX() + vy * pose.upY() + vz * pose.upZ();
        double z = vx * pose.forwardX() + vy * pose.forwardY() + vz * pose.forwardZ();
        if (z <= 0.0) {
            return;
        }
        double scale = pose.focalPixels() / z;
        double sx = pose.width() / 2.0 + x * scale;
        double sy = pose.height() / 2.0 - y * scale;
        if (sx < 0 || sy < 0 || sx > pose.width() || sy > pose.height()) {
            return;
        }
        // A circle with wings and a tail: the conventional flight-path marker.
        ink.arc(sx, sy, 3.5, 0.0, Math.PI * 2.0, HudInk.GREEN, 0.9);
        ink.line(sx - 9.0, sy, sx - 3.5, sy, HudInk.GREEN, 0.9);
        ink.line(sx + 3.5, sy, sx + 9.0, sy, HudInk.GREEN, 0.9);
        ink.line(sx, sy - 3.5, sx, sy - 7.0, HudInk.GREEN, 0.9);
    }

    /** The virtual stick: a faint ring at full deflection and where the stick is held, since it does not re-centre. */
    private static void stickRing(HudInk ink, ViewPose pose) {
        if (!SeatClientState.mouseFlight() || SeatClientState.freeLook()) {
            return;
        }
        double cx = pose.width() / 2.0;
        double cy = pose.height() / 2.0;
        double radius = pose.focalPixels() * Math.tan(Math.toRadians(VirtualStick.RADIUS_DEGREES));
        for (int i = 0; i < 24; i++) {
            double a0 = i * Math.PI * 2.0 / 24.0;
            ink.arc(cx, cy, radius, a0, a0 + Math.PI / 48.0, HudInk.DIM, 0.45);
        }
        if (SeatClientState.stick().magnitude() <= VirtualStick.DEAD_ZONE) {
            return;
        }
        double[] offset = SeatClientState.stick().offsetDegrees();
        double mx = cx + pose.focalPixels() * Math.tan(Math.toRadians(offset[0]));
        double my = cy + pose.focalPixels() * Math.tan(Math.toRadians(offset[1]));
        ink.hair(cx, cy, mx, my, HudInk.INK, 0.35);
        ink.dot(mx, my, 1.4, HudInk.INK, 0.9);
    }

    /** The trigger's group and mouse flight under the reticle, and the latest fire result while it is fresh. */
    private static void words(HudInk ink, Optional<Long> ship, AccessibilityConfig accessibility) {
        double cx = ink.width / 2.0;
        List<SeatFireGroups.Group> groups = SeatFireGroups.of(ship.flatMap(TacticalReadinessClientState::report));
        SeatFireGroups.Group group = groups.get(Math.floorMod(SeatClientState.fireGroup(), groups.size()));
        String line = "TRIGGER  " + group.label().toUpperCase(Locale.ROOT)
                + (SeatClientState.mouseFlight() ? "   MOUSE FLIGHT" : "");
        ink.textCentred(Component.literal(line), cx, ink.height * 0.68, HudInk.DIM, 0.85);
        if (ship.isEmpty()) {
            return;
        }
        long age = FireResultClientState.ageOfLatest(ship.get(), ScienceClientState.tick());
        Optional<dev.voidcraft.model.firecontrol.FireResult> latest = FireResultClientState.latest(ship.get());
        if (latest.isEmpty() || age > FireFeedbackPresentation.FRESH_TICKS) {
            return;
        }
        FireFeedbackPresentation.Line feedback = FireFeedbackPresentation.lineOf(latest, age);
        String text = TacticalConsolePanel.valueOf(TacticalReading.known(feedback.text(), feedback.state()),
                accessibility).getString().toUpperCase(Locale.ROOT);
        int rgb = switch (feedback.state()) {
            case CRITICAL, HOSTILE -> HudInk.RED;
            case WARNING, SELECTED -> HudInk.AMBER;
            case FRIENDLY -> HudInk.GREEN;
            default -> HudInk.TEXT;
        };
        double fade = 1.0 - Math.max(0.0, age - FireFeedbackPresentation.FRESH_TICKS / 2.0)
                / (FireFeedbackPresentation.FRESH_TICKS / 2.0);
        ink.textCentred(Component.literal(text), cx, ink.height * 0.68 + ink.line * 1.2, rgb, 0.9 * fade);
    }
}
