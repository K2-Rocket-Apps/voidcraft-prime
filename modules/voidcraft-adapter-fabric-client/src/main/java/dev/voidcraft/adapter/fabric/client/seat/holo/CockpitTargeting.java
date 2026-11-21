package dev.voidcraft.adapter.fabric.client.seat.holo;

import dev.voidcraft.adapter.fabric.client.bridge.TacticalConsolePanel;
import dev.voidcraft.adapter.fabric.client.seat.SeatClientState;
import dev.voidcraft.adapter.fabric.client.seat.SeatFireGroups;
import dev.voidcraft.adapter.fabric.client.sensor.ScienceClientState;
import dev.voidcraft.adapter.fabric.client.tactical.FireResultClientState;
import dev.voidcraft.adapter.fabric.client.tactical.TacticalReadinessClientState;
import dev.voidcraft.client.bridge.AccessibilityConfig;
import dev.voidcraft.client.bridge.ConsolePalette;
import dev.voidcraft.client.hud.OverlayContacts;
import dev.voidcraft.client.hud.OverlayFrame;
import dev.voidcraft.client.hud.OverlayMark;
import dev.voidcraft.client.hud.TacticalOverlay;
import dev.voidcraft.client.hud.ViewPose;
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
 * The cockpit's camera-conformal targeting marks (ADR-0131 D1 Class B, as Amendment 1 draws them in first person):
 * the same marks the Tactical console's overlay computes ({@link TacticalOverlay#compute}, from the seat's own
 * report), drawn with the seated HUD's pen so they are as crisp as the rest of it: thin corner brackets in the
 * relation's colour, a designator over the selected contact, a lock diamond, the lead pip, sector strobes as faint
 * edge ticks, and edge chevrons, each with a small tag.
 *
 * <p>Beside them the seat's own marks: the nose, the flight-path marker, the trigger's
 * group and the last fire result. Only this client draws any of it, from this client's own reports.
 */
final class CockpitTargeting {

    private static final OverlayFrame FRAME = new OverlayFrame();
    private static ScienceProjection decoded;
    private static OverlayContacts contacts = OverlayContacts.EMPTY;
    /** The Tactical console's own target reticle, on the selected contact (Issue #505). */
    private static final dev.voidcraft.adapter.fabric.client.bridge.HoloTargetReticle RETICLE =
            new dev.voidcraft.adapter.fabric.client.bridge.HoloTargetReticle();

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
     * @param cockpit whether the first-person screen HUD is up, which carries the salvo's answer itself
     * @param nose the chair's forward as a world unit vector, empty when unknown
     */
    static void render(GuiGraphics graphics, Minecraft minecraft, ViewPose pose, Optional<Long> ship,
            TacticalOverlay.LineOfSight sight, double roundSpeed, AccessibilityConfig accessibility, double alpha,
            boolean cockpit, Optional<double[]> nose) {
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
        nose.ifPresent(forward -> nose(ink, pose, forward));
        flightPath(ink, pose);
        ink.end();
        // The selected contact wears the console's reticle: the same sequence on every surface that marks it.
        double guiScale = minecraft.getWindow().getGuiScale();
        RETICLE.draw(graphics, minecraft.font, guiScale, guiScale, FRAME, pose.width(), pose.height(), accessibility,
                alpha, false);
        for (int i = 0; i < FRAME.size(); i++) {
            tag(ink, FRAME.mark(i));
        }
        words(ink, ship, accessibility, cockpit);
    }

    private static double strength(OverlayMark mark) {
        double emphasis = switch (mark.emphasis()) {
            case SELECTED -> 1.0;
            case NORMAL -> 0.8;
            case MUTED -> 0.45;
        };
        return emphasis * mark.drawnOpacity();
    }

    /** The mark's own colour, which the overlay took from the viewer's palette (colour-safe included). */
    private static int rgb(OverlayMark mark) {
        return mark.argb() & 0xFFFFFF;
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

    /**
     * The bracket. An exact fix is boxed at its own size (the hull it frames when that is known); a loose one gets a
     * tight bracket drawn broken on its believed position and a faint broken ring as wide as the fix is loose, so
     * nothing reads more precise than it was disclosed. A stale track is drawn broken too. The selected contact
     * carries a designator and its lock.
     */
    private static void bracket(HudInk ink, OverlayMark mark, int rgb, double s, long nowMs, boolean still) {
        if (mark.emphasis() == OverlayMark.Emphasis.SELECTED) {
            // Drawn by the console's reticle instead: its brackets, rings, lock and shards.
            return;
        }
        double x = mark.x();
        double y = mark.y();
        double size = Math.max(5.0, mark.halfSize());
        boolean loose = mark.fuzzy();
        double h = loose ? Math.min(size, 11.0) : size;
        double arm = Math.min(10.0, Math.max(2.5, h * 0.42));
        boolean broken = loose || mark.dashed();
        for (int sx = -1; sx <= 1; sx += 2) {
            for (int sy = -1; sy <= 1; sy += 2) {
                double cx = x + sx * h;
                double cy = y + sy * h;
                arm(ink, cx, cy, cx - sx * arm, cy, broken, rgb, s);
                arm(ink, cx, cy, cx, cy - sy * arm, broken, rgb, s);
            }
        }
        if (loose && size > h + 3.0) {
            for (int i = 0; i < 16; i++) {
                double a0 = i * Math.PI / 8.0;
                ink.arc(x, y, size, a0, a0 + Math.PI / 16.0, rgb, s * 0.3);
            }
        }
        double ring = Math.min(h, 11.0) + 5.0;
        if (mark.emphasis() == OverlayMark.Emphasis.SELECTED) {
            double top = y - h - 4.0;
            ink.line(x - 3.0, top - 3.0, x, top, rgb, s);
            ink.line(x, top, x + 3.0, top - 3.0, rgb, s);
        }
        LockState lock = mark.lockOrNull();
        if (lock == LockState.LOCKED) {
            // Locked: a diamond round the position, turning slowly, in red whatever the relation.
            double spin = still ? 0.0 : (nowMs % 6000L) / 6000.0 * Math.PI / 2.0;
            diamond(ink, x, y, ring, spin, false, HudInk.RED, 0.9 * s);
        } else if (lock == LockState.DEGRADED) {
            // Still guiding, losing quality: the diamond stays, broken and amber, breathing.
            double breathe = still ? 0.8 : 0.55 + 0.35 * Math.abs(Math.sin(nowMs * 0.005));
            diamond(ink, x, y, ring, 0.0, true, HudInk.AMBER, breathe * s);
        } else if (lock == LockState.ACQUIRING) {
            double progress = mark.lockProgressPermille() / 1000.0;
            ink.arc(x, y, ring, -Math.PI / 2.0, -Math.PI / 2.0 + Math.PI * 2.0 * progress, HudInk.AMBER, 0.9 * s);
        } else if (lock == LockState.BROKEN) {
            for (int i = 0; i < 8; i++) {
                double a0 = i * Math.PI / 4.0;
                ink.arc(x, y, ring, a0, a0 + Math.PI / 10.0, HudInk.RED, 0.45 * s);
            }
        }
        if (mark.occluded()) {
            ink.hair(x - h, y + h + 2.0, x + h, y + h + 2.0, rgb, s * 0.5);
        }
    }

    /** One arm of a bracket corner, whole or broken into two dashes. */
    private static void arm(HudInk ink, double ax, double ay, double bx, double by, boolean broken, int rgb,
            double s) {
        if (!broken) {
            ink.line(ax, ay, bx, by, rgb, s);
            return;
        }
        ink.line(ax, ay, ax + (bx - ax) * 0.4, ay + (by - ay) * 0.4, rgb, s);
        ink.line(ax + (bx - ax) * 0.65, ay + (by - ay) * 0.65, bx, by, rgb, s);
    }

    private static void diamond(HudInk ink, double x, double y, double r, double spin, boolean broken, int rgb,
            double s) {
        for (int i = 0; i < 4; i++) {
            double a0 = spin + i * Math.PI / 2.0;
            double a1 = a0 + Math.PI / 2.0;
            arm(ink, x + Math.cos(a0) * r, y + Math.sin(a0) * r, x + Math.cos(a1) * r, y + Math.sin(a1) * r, broken,
                    rgb, s);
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

    /** A bracket's tag: its token, relation and range, small, beside the box; none for a mark behind the hull. */
    private static void tag(HudInk ink, OverlayMark mark) {
        if ((mark.kind() != OverlayMark.Kind.BRACKET && mark.kind() != OverlayMark.Kind.CHEVRON) || !mark.worded()) {
            return;
        }
        String range = switch (mark.range()) {
            case METRES -> mark.rangeMetres() >= 10_000.0
                    ? String.format(Locale.ROOT, "%.1f KM", mark.rangeMetres() / 1000.0)
                    : String.format(Locale.ROOT, "%.0f M", mark.rangeMetres());
            case BAND -> "RNG " + (mark.rangeBucket() + 1) + "/" + mark.rangeBucketCount();
            case NONE -> "";
        };
        // The range rate only when it is moving, as the Tactical overlay's tags show it (ADR-0094).
        String closing = mark.closing() && Math.abs(mark.closingMetresPerSecond()) >= 1.0
                ? String.format(Locale.ROOT, "  %s%.0f M/S", mark.closingMetresPerSecond() > 0 ? "-" : "+",
                        Math.abs(mark.closingMetresPerSecond()))
                : "";
        String relation = mark.relation().map(known -> switch (known) {
            case HOSTILE -> "HOS";
            case SUSPECT -> "SUS";
            case NEUTRAL -> "NEU";
            case FRIENDLY -> "FRD";
        }).orElse("UNK");
        String label = "#" + mark.token().value() + " " + relation + (range.isEmpty() ? "" : "  " + range) + closing;
        double h = mark.kind() == OverlayMark.Kind.BRACKET
                ? (mark.fuzzy() ? Math.min(Math.max(5.0, mark.halfSize()), 11.0) : Math.max(5.0, mark.halfSize()))
                        + 4.0
                : 6.0;
        double x = mark.x() + h + 3.0;
        double y = mark.y() - h - ink.line * 0.2;
        Component text = Component.literal(label);
        if (x + ink.textWidth(text) > ink.width - 2.0) {
            x = mark.x() - h - 3.0 - ink.textWidth(text);
        }
        ink.text(text, x, Math.max(1.0, y), rgb(mark), strength(mark));
    }

    /**
     * The nose: where the chair faces, which is where her bow guns bear, projected through the camera. Since the mouse
     * looks round the cockpit (ADR-0130 Amendment 1) the middle of the view is where the pilot looks, not where she
     * points, so the nose is marked on its own: a bracketed cross, as the reference's boresight.
     */
    private static void nose(HudInk ink, ViewPose pose, double[] forward) {
        double x = forward[0] * pose.rightX() + forward[1] * pose.rightY() + forward[2] * pose.rightZ();
        double y = forward[0] * pose.upX() + forward[1] * pose.upY() + forward[2] * pose.upZ();
        double z = forward[0] * pose.forwardX() + forward[1] * pose.forwardY() + forward[2] * pose.forwardZ();
        if (z <= 0.05) {
            return;
        }
        double scale = pose.focalPixels() / z;
        double cx = pose.width() / 2.0 + x * scale;
        double cy = pose.height() / 2.0 - y * scale;
        if (cx < 0 || cy < 0 || cx > pose.width() || cy > pose.height()) {
            return;
        }
        double inner = 3.0;
        double outer = 8.0;
        ink.line(cx - outer, cy, cx - inner, cy, HudInk.INK, 0.9);
        ink.line(cx + inner, cy, cx + outer, cy, HudInk.INK, 0.9);
        ink.line(cx, cy - outer, cx, cy - inner, HudInk.INK, 0.9);
        ink.line(cx, cy + inner, cx, cy + outer, HudInk.INK, 0.9);
        double b = 12.0;
        double t = 4.0;
        for (int sx = -1; sx <= 1; sx += 2) {
            ink.line(cx + sx * b, cy - b, cx + sx * b, cy - b + t, HudInk.INK, 0.75);
            ink.line(cx + sx * b, cy - b, cx + sx * (b - t), cy - b, HudInk.INK, 0.75);
            ink.line(cx + sx * b, cy + b, cx + sx * b, cy + b - t, HudInk.INK, 0.75);
            ink.line(cx + sx * b, cy + b, cx + sx * (b - t), cy + b, HudInk.INK, 0.75);
        }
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

    /**
     * What the sensors are being denied (jamming, and how many marks it is hiding) and, behind the chair where the
     * screen HUD is not drawn, the trigger's group and the last salvo's answer: under the reticle there, under the
     * warning line in the cockpit (where the weapon card names the trigger).
     */
    private static void words(HudInk ink, Optional<Long> ship, AccessibilityConfig accessibility, boolean cockpit) {
        double cx = ink.width / 2.0;
        // In the cockpit the words sit under the warning line at the top, clear of the reticle, the weapon cards and
        // the dash (ADR-0131 Amendment 2); behind the chair, under the reticle.
        double base = cockpit ? ink.height * 0.25 + ink.line * 1.2 : ink.height * 0.68;
        StringBuilder denied = new StringBuilder();
        if (FRAME.interference() != dev.voidcraft.model.ewar.InterferenceBand.NONE) {
            denied.append("JAMMING ").append(FRAME.interference().name());
        }
        if (FRAME.hidden() > 0) {
            denied.append(denied.length() > 0 ? "   " : "").append("+").append(FRAME.hidden()).append(" HIDDEN");
        }
        if (denied.length() > 0) {
            ink.textCentred(Component.literal(denied.toString()), cx, base - ink.line * 1.2, HudInk.AMBER, 0.9);
        }
        List<SeatFireGroups.Group> groups = SeatFireGroups.of(ship.flatMap(TacticalReadinessClientState::report));
        SeatFireGroups.Group group = groups.get(Math.floorMod(SeatClientState.fireGroup(), groups.size()));
        // In the cockpit the trigger's group is named on the weapon card instead (ADR-0131 Amendment 2).
        if (!cockpit) {
            String line = "TRIGGER  " + group.label().toUpperCase(Locale.ROOT);
            ink.textCentred(Component.literal(line), cx, base, HudInk.DIM, 0.85);
        }
        if (ship.isEmpty()) {
            return;
        }
        if (!cockpit) {
            Optional<dev.voidcraft.model.firecontrol.SalvoResult> salvo = FireResultClientState.salvo(ship.get());
            if (salvo.isPresent()) {
                String reading = TacticalConsolePanel.valueOf(
                        dev.voidcraft.client.tactical.TacticalBanksPresentation.salvoReading(salvo), accessibility)
                        .getString().toUpperCase(Locale.ROOT);
                ink.textCentred(Component.literal(reading), cx, base + ink.line * 2.4, HudInk.TEXT, 0.85);
            }
        }
        long age = FireResultClientState.ageOfLatest(ship.get(), ScienceClientState.tick());
        Optional<dev.voidcraft.model.firecontrol.FireResult> latest = FireResultClientState.latest(ship.get());
        if (latest.isEmpty() || age > FireFeedbackPresentation.FRESH_TICKS) {
            return;
        }
        FireFeedbackPresentation.Line feedback = FireFeedbackPresentation.lineOf(latest, age);
        String text = TacticalConsolePanel.valueOf(TacticalReading.known(feedback.text(), feedback.state()),
                accessibility).getString().toUpperCase(Locale.ROOT);
        int rgb = ConsolePalette.stateArgb(feedback.state(), accessibility) & 0xFFFFFF;
        double fade = 1.0 - Math.max(0.0, age - FireFeedbackPresentation.FRESH_TICKS / 2.0)
                / (FireFeedbackPresentation.FRESH_TICKS / 2.0);
        ink.textCentred(Component.literal(text), cx, base + ink.line * 1.2, rgb, 0.9 * fade);
    }
}
