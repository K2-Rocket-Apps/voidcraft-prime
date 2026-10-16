package dev.voidcraft.adapter.fabric.client.seat.holo;

import com.mojang.blaze3d.platform.Window;
import dev.voidcraft.adapter.fabric.client.sensor.HullSilhouetteClientState;
import dev.voidcraft.client.bridge.AccessibilityConfig;
import dev.voidcraft.client.bridge.ConsolePalette;
import dev.voidcraft.client.bridge.ConsoleState;
import dev.voidcraft.client.hud.OverlayContact;
import dev.voidcraft.client.hud.SilhouetteOutline;
import dev.voidcraft.client.hud.TacticalOverlay;
import dev.voidcraft.client.tactical.TargetHoloMotion;
import dev.voidcraft.client.tactical.TargetPageModel;
import dev.voidcraft.client.tactical.TargetViewportCaption;
import dev.voidcraft.contract.sensor.ScienceProjection;
import java.util.Objects;
import java.util.Optional;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.network.chat.Component;

/**
 * The designated target as a turning hologram in a rectangle of a screen: the Tactical console's target viewport (plan
 * Phase 4b, Tactical v3; ADR-0134 and its Amendment 1), drawn with the seat HUD's own pen so the two read alike.
 *
 * <p>Everything drawn is a field of the report it is given ({@link TargetPageModel}). The contact's disclosed exterior
 * shell is drawn once the server has sent one and that report still carries the field (ADR-0133,
 * {@link HullSilhouetteClientState#shown}); until then the class glyph is drawn, and the caption says the shape is not
 * resolved. The colour is the disclosed relation's, the size the disclosed size band's, and no orientation is drawn
 * because none is disclosed: the model turns slowly about its own vertical.
 *
 * <p>Round the model, and only from disclosed fields:
 * <ul>
 *   <li>a shield bubble while {@code SHIELD_PRESENCE} is disclosed, one even shell as bright as the disclosed strength
 *       band, with that band as a segmented arc over it. No face is lit apart from another: no face is disclosed;</li>
 *   <li>the disclosed hull integrity band as segments along the projector's ground ring.</li>
 * </ul>
 * Damage cells are not marked on the model: see {@link TargetPageModel}. Nothing is read from the client's own copy of
 * the target's blocks.
 *
 * <p>The holographic dressing is presentation: faint scanlines, a soft glow pass under every edge, a boot-in when what
 * is drawn changes (the frame traces in, then the model assembles from the top) and a scan sweep that passes over the
 * model now and then ({@link TargetHoloMotion}). Reduced motion stills the turn, the sweep and the travelling reveal
 * (the model fades in instead); reduced flashing removes the sweep and the boot-in's flicker.
 */
public final class TargetProjector {

    /** The shield bubble's colour: the HUD's glow, apart from every relation colour. */
    private static final int SHIELD = HudInk.GLOW;

    private static SilhouetteOutline reachOf;
    private static double[] reach;

    private TargetProjector() {
    }

    /**
     * Draws the projector and says what it showed; the caller draws the caption ({@link TargetViewportCaption#key})
     * in its own type, so it matches the rest of the screen. Everything is clipped to the rectangle.
     *
     * @param graphics the screen's graphics
     * @param font the client's font
     * @param window the game window, for whole-pixel lines
     * @param x0 the rectangle's left edge, GUI pixels
     * @param y0 its top
     * @param x1 its right edge
     * @param y1 its bottom
     * @param report this seat's own Science report
     * @param model the page's values, folded from that report
     * @param stale whether that report is older than its refresh
     * @param accessibility the client's accessibility settings
     * @param nowMs the client's clock, for the turn, the boot-in and the sweep
     * @param motion the page's boot-in state
     * @return what was drawn
     */
    public static TargetViewportCaption draw(GuiGraphics graphics, Font font, Window window, int x0, int y0, int x1,
            int y1, Optional<ScienceProjection> report, TargetPageModel model, boolean stale,
            AccessibilityConfig accessibility, long nowMs, TargetHoloMotion motion) {
        Objects.requireNonNull(report, "report");
        Objects.requireNonNull(model, "model");
        Optional<OverlayContact> selected = model.contact();
        Optional<HullSilhouetteClientState.Shell> shell = selected.flatMap(
                contact -> HullSilhouetteClientState.shown(contact.token(), report));
        TargetViewportCaption caption = TargetViewportCaption.of(report.isPresent(),
                report.flatMap(ScienceProjection::solution).isPresent(), selected.isPresent(), shell.isPresent());
        Object drawn = caption.drawsContact() ? selected.orElseThrow().token().value() + "/" + caption : null;
        TargetHoloMotion.Phase phase = motion.boot(drawn, nowMs);
        boolean still = accessibility.motionReduced();
        HudInk ink = new HudInk(graphics, font, window);
        graphics.enableScissor(x0, y0, x1, y1);
        Labels labels = null;
        try {
            ink.begin();
            try {
                scanlines(ink, x0, y0, x1, y1, still ? 0L : nowMs);
                ink.frame(x0, y0, x1, y1, 8.0, phase.brackets(), 0.8 * phase.brackets(), HudInk.INK);
                ticks(ink, x0, y0, x1, y1, phase.brackets());
                if (!caption.drawsContact()) {
                    double r = Math.min(x1 - x0, y1 - y0) * 0.15;
                    for (int i = 0; i < 4; i++) {
                        double a0 = i * Math.PI / 2.0 + (still ? 0.0 : nowMs / 1800.0);
                        ink.arc((x0 + x1) / 2.0, (y0 + y1) / 2.0, r, a0, a0 + 0.6, HudInk.DIM, 0.6);
                    }
                } else {
                    labels = contact(ink, x0, y0, x1, y1, selected.orElseThrow(), shell, model.readings(), stale,
                            accessibility, nowMs, phase);
                }
            } finally {
                ink.end();
            }
            if (labels != null) {
                label(ink, Component.translatable(TargetPageModel.Keys.LABEL_SHIELDS), labels.shieldX(),
                        labels.shieldY(), x0, phase);
                label(ink, Component.translatable(TargetPageModel.Keys.LABEL_HULL), labels.hullX(), labels.hullY(),
                        x0, phase);
            }
        } finally {
            graphics.disableScissor();
        }
        return caption;
    }

    /**
     * A gauge's name, to the left of its first cell, in the console's own type (the font at one GUI pixel), so it
     * keeps its size against the panel at every window size and GUI scale.
     */
    private static void label(HudInk ink, Component text, double x, double y, int left, TargetHoloMotion.Phase phase) {
        // A string drawn with almost no alpha is drawn opaque, so a label still booting is not drawn at all.
        if (Double.isNaN(x) || phase.model() < 0.1) {
            return;
        }
        int width = ink.font.width(text);
        int at = (int) Math.round(Math.max(left + 4.0, x - width - 3.0));
        ink.graphics.drawString(ink.font, text, at, (int) Math.round(y - 4.0), ink.colour(HudInk.DIM, phase.model()),
                false);
    }

    /** Where the two gauges' labels go, found while the lines were drawn; {@code NaN} when a gauge was not drawn. */
    private record Labels(double shieldX, double shieldY, double hullX, double hullY) {
    }

    private static Labels contact(HudInk ink, int x0, int y0, int x1, int y1, OverlayContact contact,
            Optional<HullSilhouetteClientState.Shell> shell, TargetPageModel.Readings readings, boolean stale,
            AccessibilityConfig accessibility, long nowMs, TargetHoloMotion.Phase phase) {
        boolean still = accessibility.motionReduced();
        int rgb = ConsolePalette.stateArgb(TacticalOverlay.colourStateOf(contact.relation().orElse(null)),
                accessibility) & 0xFFFFFF;
        double[] extent = shell.map(found -> reachOf(found.outline())).orElse(TargetHologram.REACH);
        // The bubble is sized to the model whether or not it is drawn, so the model does not jump when shields rise.
        double shellRadius = Math.max(0.5, extent[0] * 1.04 + 0.04);
        double shellHeight = Math.max(0.42, extent[1] * 1.06 + 0.06);
        double[] rim = ShieldShell.rim(shellRadius, shellHeight);
        double w = x1 - x0;
        double h = y1 - y0;
        double cx = x0 + w / 2.0;
        double cy = y0 + h * 0.48;
        double fit = Math.min(w * 0.46 / rim[0],
                Math.min((cy - y0 - 10.0) / rim[1], (y1 - cy - 9.0) / (rim[1] + rim[0] * 0.16)));
        // Sized by the disclosed size band; with none disclosed, a middling size, which claims nothing.
        double scale = contact.sized() && contact.sizeBucketCount() > 1
                ? 0.8 + 0.2 * contact.sizeBucket() / (double) (contact.sizeBucketCount() - 1) : 0.9;
        double half = Math.max(4.0, fit * scale);
        double spin = still ? 0.6 : nowMs / 5200.0;
        double strength = stale ? 0.45 : 0.95;
        double top = cy - rim[1] * half - 2.0;
        double groundY = cy + rim[1] * half + 5.0;
        double ringRx = rim[0] * half * 0.95;
        double ringRy = ringRx * 0.16;
        double bottom = groundY + ringRy + 2.0;
        double reveal = Double.POSITIVE_INFINITY;
        if (still) {
            strength *= phase.model();
        } else if (phase.model() < 1.0) {
            reveal = phase.model() <= 0.0 ? top - 1.0 : top + (bottom - top) * phase.model();
        }
        if (!accessibility.flashReduced() && !phase.done()) {
            // The projection catching as it boots: a brief irregular flicker.
            strength *= (nowMs / 45L) % 3L == 0L ? 0.55 : 1.0;
        }
        double sweep = phase.done() ? TargetHoloMotion.sweep(nowMs, accessibility) : Double.NaN;
        double sweepY = Double.isNaN(sweep) ? Double.NaN : top + (bottom - top) * sweep;
        HoloLook modelLook = new HoloLook(reveal, sweepY, 7.0, true);
        HoloLook lineLook = new HoloLook(reveal, sweepY, 7.0, false);
        // The ring and the gauges come up with the model; strength already carries the fade when motion is reduced.
        double shown = still ? 1.0 : Math.min(1.0, phase.model() * 3.0);

        // The emitter under the model and the ground ring, with the hull band along its front.
        ink.bloom(cx, groundY, ringRx * 0.9, rgb, 0.08 * shown * (still ? phase.model() : 1.0));
        groundRing(ink, cx, groundY, ringRx, ringRy, readings.hull(), strength * shown, accessibility);
        if (shell.isPresent()) {
            SilhouetteHologram.draw(ink, cx, cy, half, spin, rgb, strength, shell.get().outline(), modelLook);
        } else {
            TargetHologram.draw(ink, cx, cy, half, spin, rgb, strength, modelLook);
        }
        double shieldLabelX = Double.NaN;
        double shieldLabelY = Double.NaN;
        TargetPageModel.Shield shield = readings.shield();
        if (shield.drawsShell()) {
            // Faded in with the model when motion is reduced, as the model is; otherwise revealed with it.
            double bubble = shield.shellStrength() * (stale ? 0.5 : 1.0) * (still ? phase.model() : 1.0);
            ShieldShell.draw(ink, cx, cy, half, shellRadius, shellHeight, spin, SHIELD, bubble, lineLook);
            if (shield.bandCount() > 0) {
                double arcRx = rim[0] * half + 5.0;
                double arcRy = rim[1] * half + 5.0;
                double from = Math.PI * 1.14;
                gauge(ink, cx, cy, arcRx, arcRy, from, Math.PI * 1.86, shield.bandCount(), shield.litSegments(),
                        SHIELD, strength * shown);
                shieldLabelX = cx + Math.cos(from) * arcRx;
                shieldLabelY = cy + Math.sin(from) * arcRy;
            }
        }
        if (!Double.isNaN(sweepY)) {
            double across = rim[0] * half * 1.08;
            ink.rect(cx - across, sweepY - 10.0, cx + across, sweepY, HudInk.GLOW, 0.035);
            ink.line(cx - across, sweepY, cx + across, sweepY, HudInk.INK, 0.3);
        }
        boolean hullBand = readings.hull().count() > 0;
        return new Labels(shieldLabelX, shieldLabelY,
                hullBand ? cx + Math.cos(Math.PI * 0.9) * ringRx : Double.NaN,
                hullBand ? groundY + Math.sin(Math.PI * 0.9) * ringRy : Double.NaN);
    }

    /** The outline's reach, kept for the last outline drawn: it changes only when another shell arrives. */
    private static double[] reachOf(SilhouetteOutline outline) {
        if (outline != reachOf) {
            reach = SilhouetteHologram.reach(outline);
            reachOf = outline;
        }
        return reach;
    }

    /** Faint scanlines across the whole projector, drifting slowly downward unless motion is reduced. */
    private static void scanlines(HudInk ink, int x0, int y0, int x1, int y1, long nowMs) {
        double step = 3.0;
        double drift = (nowMs / 90L) % 3L;
        for (double y = y0 + drift; y < y1; y += step) {
            ink.rect(x0, y, x1, y + ink.px, HudInk.GLOW, 0.05);
        }
    }

    /** Small ticks at the middle of each side of the frame, traced in with it. */
    private static void ticks(HudInk ink, int x0, int y0, int x1, int y1, double traced) {
        if (traced <= 0.0) {
            return;
        }
        double mx = (x0 + x1) / 2.0;
        double my = (y0 + y1) / 2.0;
        double t = 5.0 * traced;
        ink.hair(mx, y0, mx, y0 + t, HudInk.INK, 0.5);
        ink.hair(mx, y1, mx, y1 - t, HudInk.INK, 0.5);
        ink.hair(x0, my, x0 + t, my, HudInk.INK, 0.5);
        ink.hair(x1, my, x1 - t, my, HudInk.INK, 0.5);
    }

    /** The projector's ground ring: its back half faint, its front half the disclosed hull band's segments. */
    private static void groundRing(HudInk ink, double cx, double cy, double rx, double ry, TargetPageModel.Band hull,
            double strength, AccessibilityConfig accessibility) {
        int steps = 24;
        for (int i = 0; i < steps; i++) {
            double a0 = Math.PI + i * Math.PI / steps;
            double a1 = Math.PI + (i + 1) * Math.PI / steps;
            ink.hair(cx + Math.cos(a0) * rx, cy + Math.sin(a0) * ry, cx + Math.cos(a1) * rx, cy + Math.sin(a1) * ry,
                    HudInk.DIM, 0.35 * strength);
        }
        if (hull.count() <= 0) {
            // No band disclosed: the front half as plain as the back; no segment claims an integrity.
            for (int i = 0; i < steps; i++) {
                double a0 = i * Math.PI / steps;
                double a1 = (i + 1) * Math.PI / steps;
                ink.hair(cx + Math.cos(a0) * rx, cy + Math.sin(a0) * ry, cx + Math.cos(a1) * rx,
                        cy + Math.sin(a1) * ry, HudInk.DIM, 0.5 * strength);
            }
            return;
        }
        double fraction = hull.lit() / (double) hull.count();
        ConsoleState state = fraction > 0.5 ? ConsoleState.NORMAL
                : fraction > 0.25 ? ConsoleState.WARNING : ConsoleState.CRITICAL;
        int rgb = ConsolePalette.stateArgb(state, accessibility) & 0xFFFFFF;
        gauge(ink, cx, cy, rx, ry, Math.PI * 0.9, Math.PI * 0.1, hull.count(), hull.lit(), rgb, strength);
    }

    /**
     * A gauge of {@code count} cells along an ellipse from angle {@code from} to {@code to}, the first {@code lit}
     * bright and the rest a faint track.
     */
    private static void gauge(HudInk ink, double cx, double cy, double rx, double ry, double from, double to,
            int count, int lit, int rgb, double strength) {
        double span = (to - from) / count;
        double gap = span * 0.18;
        for (int i = 0; i < count; i++) {
            double a0 = from + span * i + gap / 2.0;
            double a1 = from + span * (i + 1) - gap / 2.0;
            for (int step = 0; step < 3; step++) {
                double b0 = a0 + (a1 - a0) * step / 3.0;
                double b1 = a0 + (a1 - a0) * (step + 1) / 3.0;
                double px0 = cx + Math.cos(b0) * rx;
                double py0 = cy + Math.sin(b0) * ry;
                double px1 = cx + Math.cos(b1) * rx;
                double py1 = cy + Math.sin(b1) * ry;
                if (i < lit) {
                    ink.glow(px0, py0, px1, py1, rgb, strength);
                    ink.line(px0, py0, px1, py1, rgb, strength * 0.95);
                } else {
                    ink.hair(px0, py0, px1, py1, rgb, strength * 0.2);
                }
            }
        }
    }
}
