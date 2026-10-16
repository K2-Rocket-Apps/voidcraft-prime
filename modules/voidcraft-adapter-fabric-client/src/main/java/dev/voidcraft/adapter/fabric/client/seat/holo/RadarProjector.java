package dev.voidcraft.adapter.fabric.client.seat.holo;

import com.mojang.blaze3d.platform.Window;
import dev.voidcraft.client.bridge.AccessibilityConfig;
import dev.voidcraft.client.bridge.ConsolePalette;
import dev.voidcraft.client.bridge.ConsoleState;
import dev.voidcraft.client.hud.TacticalOverlay;
import dev.voidcraft.client.tactical.PlotRadar;
import dev.voidcraft.model.sensor.IffRelation;
import java.util.Objects;
import java.util.Optional;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;

/**
 * The Tactical console's radar in a rectangle of a screen (ADR-0134 Amendment 2): the cockpit's Sensor Radar
 * ({@code CockpitDash}) drawn at the size of the Plot page, with the seat HUD's own pen.
 *
 * <p>It draws a {@link PlotRadar.Picture} and nothing else: four range rings, rim ticks every 10 degrees (longer every
 * 30), her own mark at the centre, world north on the rim, a sweep, and each contact where the picture put it, in the
 * shape of its disclosed relation (hostile a triangle, friendly a square, neutral a diamond, unknown a circle) and in
 * its colour from the console's palette. A contact past the range stands on the rim with an outward chevron (an up or
 * down one when it is nearly straight above or below her), and a bearing-only one is a strobe on the rim over a faint
 * arc of its whole sector. The designated contact is ringed; a lock the seat holds is marked by its
 * state: a full lock ring when LOCKED, the same in the warning colour when DEGRADED, a single arc while ACQUIRING, and
 * nothing when BROKEN (the row names it). An aged contact fades as on the 2D plot, and a degraded or stale track is
 * drawn with broken edges. With no report it draws the empty disc without a sweep; the screen writes NO FEED over it.
 *
 * <p>The sweep is presentation: it does not show when the sensors looked. Reduced motion stands it still, ahead, and
 * stills the lock ring's turn; reduced flashing steadies the acquiring arc's pulse.
 */
public final class RadarProjector {

    /** How far the ring of rim ticks reaches in, as a share of the radius: a long tick every 30 degrees. */
    private static final double TICK_SHORT = 0.965;
    private static final double TICK_LONG = 0.93;

    private RadarProjector() {
    }

    /**
     * Where the disc stands, so the screen can label it in the console's own type.
     *
     * @param cx its centre, GUI pixels
     * @param cy its centre
     * @param radius its rim's radius
     */
    public record Disc(double cx, double cy, double radius) {
    }

    /**
     * Draws the radar, clipped to the rectangle.
     *
     * @param graphics the screen's graphics
     * @param font the client's font
     * @param window the game window, for whole-pixel lines
     * @param x0 the rectangle's left edge, GUI pixels
     * @param y0 its top
     * @param x1 its right edge
     * @param y1 its bottom
     * @param picture the radar's picture; empty when this seat has no report, which draws no contact and no sweep
     * @param stale whether the report it came from is older than its refresh
     * @param accessibility the client's accessibility settings
     * @param nowMs the client's clock, for the sweep and the lock ring
     * @return where the disc stands
     */
    public static Disc draw(GuiGraphics graphics, Font font, Window window, int x0, int y0, int x1, int y1,
            Optional<PlotRadar.Picture> picture, boolean stale, AccessibilityConfig accessibility, long nowMs) {
        Objects.requireNonNull(picture, "picture");
        HudInk ink = new HudInk(graphics, font, window);
        double cx = (x0 + x1) / 2.0;
        double cy = (y0 + y1) / 2.0;
        double r = Math.min(x1 - x0, y1 - y0) * 0.4;
        boolean feed = picture.isPresent();
        double strength = !feed ? 0.4 : stale ? 0.5 : 1.0;
        graphics.enableScissor(x0, y0, x1, y1);
        ink.begin();
        try {
            ink.frame(x0, y0, x1, y1, Math.min(8.0, r * 0.1), 1.0, 0.8, HudInk.INK);
            disc(ink, cx, cy, r, strength);
            picture.ifPresent(p -> northMark(ink, cx, cy, r, p.north(), strength));
            own(ink, cx, cy, r, picture.map(p -> p.up() == PlotRadar.Up.HEADING).orElse(false), strength);
            if (feed) {
                sweep(ink, cx, cy, r, PlotRadar.sweepAngle(nowMs, accessibility), strength);
                double size = Math.max(2.5, r * 0.05);
                for (int i = picture.get().marks().size() - 1; i >= 0; i--) {
                    // Drawn last to first, so the designated contact, which leads the list, is drawn over the rest.
                    contact(ink, cx, cy, r, size, picture.get().marks().get(i), accessibility, nowMs, strength);
                }
            }
        } finally {
            ink.end();
            graphics.disableScissor();
        }
        return new Disc(cx, cy, r);
    }

    /** A faint glow under the disc, its rings, its rim ticks and its two axes. */
    private static void disc(HudInk ink, double cx, double cy, double r, double strength) {
        ink.bloom(cx, cy, r * 1.04, HudInk.GLOW, 0.07 * strength);
        for (int ring = 1; ring <= 4; ring++) {
            ink.arc(cx, cy, r * ring / 4.0, 0.0, Math.PI * 2.0, ring == 4 ? HudInk.INK : HudInk.DIM,
                    (ring == 4 ? 0.75 : ring == 2 ? 0.4 : 0.25) * strength);
        }
        for (int deg = 0; deg < 360; deg += 10) {
            double a = Math.toRadians(deg);
            double inner = r * (deg % 30 == 0 ? TICK_LONG : TICK_SHORT);
            ink.hair(cx + Math.cos(a) * inner, cy + Math.sin(a) * inner, cx + Math.cos(a) * r,
                    cy + Math.sin(a) * r, HudInk.INK, (deg % 90 == 0 ? 0.8 : 0.5) * strength);
        }
        ink.hair(cx - r, cy, cx + r, cy, HudInk.DIM, 0.22 * strength);
        ink.hair(cx, cy - r, cx, cy + r, HudInk.DIM, 0.22 * strength);
        // Ahead is up: the axis to the rim's top is the bright one.
        ink.hair(cx, cy - r, cx, cy, HudInk.INK, 0.3 * strength);
    }

    /** World north on the rim: a small triangle outside it, pointing in. */
    private static void northMark(HudInk ink, double cx, double cy, double r, double[] north, double strength) {
        double tipX = cx + north[0] * r * 1.01;
        double tipY = cy + north[1] * r * 1.01;
        double baseX = cx + north[0] * r * 1.08;
        double baseY = cy + north[1] * r * 1.08;
        double half = r * 0.035;
        double ax = baseX - north[1] * half;
        double ay = baseY + north[0] * half;
        double bx = baseX + north[1] * half;
        double by = baseY - north[0] * half;
        ink.line(tipX, tipY, ax, ay, HudInk.AMBER, 0.8 * strength);
        ink.line(ax, ay, bx, by, HudInk.AMBER, 0.8 * strength);
        ink.line(bx, by, tipX, tipY, HudInk.AMBER, 0.8 * strength);
    }

    /** Her own mark: a dart pointing up, her heading, when the disc turns with her; a dot when it is north up. */
    private static void own(HudInk ink, double cx, double cy, double r, boolean headingUp, double strength) {
        if (!headingUp) {
            ink.dot(cx, cy, Math.max(1.5, r * 0.02), HudInk.TEXT, 0.9 * strength);
            return;
        }
        double s = Math.max(3.0, r * 0.05);
        ink.line(cx, cy - s, cx + s * 0.62, cy + s * 0.75, HudInk.TEXT, 0.95 * strength);
        ink.line(cx + s * 0.62, cy + s * 0.75, cx, cy + s * 0.35, HudInk.TEXT, 0.95 * strength);
        ink.line(cx, cy + s * 0.35, cx - s * 0.62, cy + s * 0.75, HudInk.TEXT, 0.95 * strength);
        ink.line(cx - s * 0.62, cy + s * 0.75, cx, cy - s, HudInk.TEXT, 0.95 * strength);
    }

    /** The sweep: a bright arm and a fading wake behind it, turning clockwise. */
    private static void sweep(HudInk ink, double cx, double cy, double r, double angle, double strength) {
        ink.line(cx, cy, cx + Math.cos(angle) * r, cy + Math.sin(angle) * r, HudInk.GLOW, 0.8 * strength);
        for (int i = 1; i <= 14; i++) {
            double a = angle - i * 0.045;
            ink.hair(cx, cy, cx + Math.cos(a) * r, cy + Math.sin(a) * r, HudInk.GLOW,
                    0.4 * strength * (1.0 - i / 15.0));
        }
    }

    private static void contact(HudInk ink, double cx, double cy, double r, double s, PlotRadar.Mark mark,
            AccessibilityConfig accessibility, long nowMs, double strength) {
        int rgb = rgb(TacticalOverlay.colourStateOf(mark.blip().relation().orElse(null)), accessibility);
        double alpha = strength * mark.blip().fade();
        boolean dashed = mark.blip().dashed();
        double x;
        double y;
        if (mark.kind() == PlotRadar.Kind.STROBE) {
            // A bearing with no distance: its whole sector as a faint arc just inside the rim, so a coarse bearing
            // never reads as a sharp one, a radial strobe at its middle, and a faint line in to her along it.
            if (mark.sectorSweep() > 0.0) {
                ink.arc(cx, cy, r * 0.97, mark.sectorStart(), mark.sectorStart() + mark.sectorSweep(), rgb,
                        alpha * 0.6);
                ink.arc(cx, cy, r * 0.94, mark.sectorStart(), mark.sectorStart() + mark.sectorSweep(), rgb,
                        alpha * 0.3);
            }
            double inner = r * 0.8;
            double outer = r * 1.03;
            double strobe = alpha * (dashed ? 0.6 : 1.0);
            // Two lines a pixel apart, so the strobe has the weight of an icon.
            double px = -mark.y() * 0.6;
            double py = mark.x() * 0.6;
            ink.line(cx + mark.x() * inner - px, cy + mark.y() * inner - py, cx + mark.x() * outer - px,
                    cy + mark.y() * outer - py, rgb, strobe);
            ink.line(cx + mark.x() * inner + px, cy + mark.y() * inner + py, cx + mark.x() * outer + px,
                    cy + mark.y() * outer + py, rgb, strobe);
            ink.hair(cx, cy, cx + mark.x() * inner, cy + mark.y() * inner, rgb, alpha * 0.2);
            x = cx + mark.x() * r * 0.92;
            y = cy + mark.y() * r * 0.92;
        } else {
            x = cx + mark.x() * r;
            y = cy + mark.y() * r;
            if (mark.kind() == PlotRadar.Kind.CLIPPED && Math.hypot(mark.x(), mark.y()) < 0.05) {
                // Past the range and nearly straight above or below her: no bearing to point out along, so the
                // chevron points up or down by the sign of its height.
                double dir = mark.height() >= 0.0 ? -1.0 : 1.0;
                vertical(ink, x, y + dir * s * 1.6, dir, s * 0.8, rgb, alpha);
            } else if (mark.kind() == PlotRadar.Kind.CLIPPED) {
                outward(ink, x, y, mark.x(), mark.y(), s * 0.8, rgb, alpha);
            } else if (Math.abs(mark.height()) > 0.02) {
                // Above her deck a tick rises from it, below one falls: only a disclosed height.
                double stalk = Math.max(-r * 0.25, Math.min(r * 0.25, -mark.height() * r));
                double end = y + stalk;
                ink.hair(x, y + Math.signum(stalk) * s, x, end, rgb, alpha * 0.7);
                ink.hair(x - s * 0.5, end, x + s * 0.5, end, rgb, alpha * 0.7);
            }
            icon(ink, x, y, s, mark.blip().relation(), rgb, alpha, dashed);
        }
        if (mark.blip().selected()) {
            int amber = rgb(ConsoleState.SELECTED, accessibility);
            ink.arc(x, y, s * 2.0, 0.0, Math.PI * 2.0, amber, 0.95 * strength);
        }
        lock(ink, x, y, s * 2.7, mark.lock(), accessibility, nowMs, strength);
    }

    /** The lock the seat holds, by its state. */
    private static void lock(HudInk ink, double x, double y, double radius, PlotRadar.LockMark mark,
            AccessibilityConfig accessibility, long nowMs, double strength) {
        double turn = accessibility.motionReduced() ? 0.0 : nowMs / 900.0;
        switch (mark) {
            case LOCKED, DEGRADED -> {
                int rgb = rgb(mark == PlotRadar.LockMark.LOCKED ? ConsoleState.LOCKED : ConsoleState.WARNING,
                        accessibility);
                for (int i = 0; i < 3; i++) {
                    double a0 = turn + i * Math.PI * 2.0 / 3.0;
                    ink.arc(x, y, radius, a0, a0 + (mark == PlotRadar.LockMark.LOCKED ? 1.5 : 0.8), rgb,
                            0.95 * strength);
                }
            }
            case ACQUIRING -> {
                double pulse = accessibility.flashReduced() ? 1.0 : 0.6 + 0.4 * Math.abs(Math.sin(nowMs / 250.0));
                ink.arc(x, y, radius, turn, turn + 1.5, rgb(ConsoleState.LOCKED, accessibility),
                        0.75 * pulse * strength);
            }
            case BROKEN, NONE -> {
                // Nothing: a broken lock is no lock on the disc, and the row says it broke.
            }
        }
    }

    /** A chevron pointing up the screen ({@code dir} -1) or down it (+1), its tip at {@code (x, y)}'s far side. */
    private static void vertical(HudInk ink, double x, double y, double dir, double size, int rgb, double alpha) {
        double tipY = y + dir * size;
        ink.line(x, tipY, x - size * 0.9, tipY - dir * size, rgb, alpha);
        ink.line(x, tipY, x + size * 0.9, tipY - dir * size, rgb, alpha);
    }

    /** A small chevron pointing out from the centre: further than the disc reaches. */
    private static void outward(HudInk ink, double x, double y, double dx, double dy, double size, int rgb,
            double alpha) {
        double length = Math.hypot(dx, dy);
        if (length < 1e-9) {
            return;
        }
        double ux = dx / length;
        double uy = dy / length;
        double tipX = x + ux * size * 2.6;
        double tipY = y + uy * size * 2.6;
        ink.line(tipX, tipY, tipX - ux * size - uy * size * 0.7, tipY - uy * size + ux * size * 0.7, rgb, alpha);
        ink.line(tipX, tipY, tipX - ux * size + uy * size * 0.7, tipY - uy * size - ux * size * 0.7, rgb, alpha);
    }

    /** A contact's icon in the shape of its disclosed relation, so colour is never the only cue. */
    private static void icon(HudInk ink, double x, double y, double s, Optional<IffRelation> relation, int rgb,
            double alpha, boolean dashed) {
        IffRelation known = relation.orElse(null);
        if (known == IffRelation.HOSTILE) {
            edge(ink, x, y - s * 1.1, x + s, y + s * 0.75, rgb, alpha, dashed);
            edge(ink, x + s, y + s * 0.75, x - s, y + s * 0.75, rgb, alpha, dashed);
            edge(ink, x - s, y + s * 0.75, x, y - s * 1.1, rgb, alpha, dashed);
        } else if (known == IffRelation.FRIENDLY) {
            double h = s * 0.85;
            edge(ink, x - h, y - h, x + h, y - h, rgb, alpha, dashed);
            edge(ink, x + h, y - h, x + h, y + h, rgb, alpha, dashed);
            edge(ink, x + h, y + h, x - h, y + h, rgb, alpha, dashed);
            edge(ink, x - h, y + h, x - h, y - h, rgb, alpha, dashed);
        } else if (known != null) {
            edge(ink, x, y - s, x + s, y, rgb, alpha, dashed);
            edge(ink, x + s, y, x, y + s, rgb, alpha, dashed);
            edge(ink, x, y + s, x - s, y, rgb, alpha, dashed);
            edge(ink, x - s, y, x, y - s, rgb, alpha, dashed);
        } else if (dashed) {
            for (int i = 0; i < 6; i++) {
                double a0 = i * Math.PI / 3.0;
                ink.arc(x, y, s * 0.85, a0, a0 + Math.PI / 6.0, rgb, alpha);
            }
        } else {
            ink.arc(x, y, s * 0.85, 0.0, Math.PI * 2.0, rgb, alpha);
        }
        if (!dashed) {
            ink.bloom(x, y, s * 1.6, rgb, alpha * 0.25);
        }
    }

    /** One edge of an icon; a degraded or stale track's edges are broken, as the plot and the overlay dash it. */
    private static void edge(HudInk ink, double ax, double ay, double bx, double by, int rgb, double alpha,
            boolean dashed) {
        if (dashed) {
            ink.line(ax, ay, ax + (bx - ax) * 0.35, ay + (by - ay) * 0.35, rgb, alpha);
            ink.line(bx, by, bx + (ax - bx) * 0.35, by + (ay - by) * 0.35, rgb, alpha);
        } else {
            ink.line(ax, ay, bx, by, rgb, alpha);
        }
    }

    private static int rgb(ConsoleState state, AccessibilityConfig accessibility) {
        return ConsolePalette.stateArgb(state, accessibility) & 0xFFFFFF;
    }
}
