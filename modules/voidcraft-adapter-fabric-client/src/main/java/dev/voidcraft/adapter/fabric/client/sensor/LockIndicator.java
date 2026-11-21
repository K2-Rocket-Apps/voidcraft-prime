package dev.voidcraft.adapter.fabric.client.sensor;

import dev.voidcraft.client.bridge.AccessibilityConfig;
import dev.voidcraft.client.lock.LockArc;
import dev.voidcraft.client.lock.LockIndicatorLayout;
import dev.voidcraft.client.lock.LockIndicatorLayout.RingMode;
import dev.voidcraft.client.lock.LockIndicatorPresentation;
import dev.voidcraft.client.lock.LockIndicatorPresentation.Readout;
import dev.voidcraft.client.lock.LockIndicatorPresentation.Tone;
import dev.voidcraft.client.lock.LockMotion;
import dev.voidcraft.client.lock.LockPalette;
import dev.voidcraft.client.lock.LockTracker;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.network.chat.Component;

/**
 * Draws one target lock: an acquisition ring, the state, the quality, and — whenever the lock is not
 * clean — the reason and how hard it is being jammed.
 *
 * <p>This is the one lock indicator. It draws into whatever {@link GuiGraphics} and origin it is
 * handed and owns no screen position, no registration, and no state of its own, so the corner HUD
 * uses it today and the Tactical console's own layout (Issue #162) calls the same method with its
 * own origin, stacking rows by the height {@link #render} returns.
 *
 * <p><b>It draws; it does not decide.</b> Which words, which colours, how full the ring is, which
 * segments are lit, how the meter fills, and how tall a row is all come from
 * {@link LockIndicatorPresentation}, {@link LockIndicatorLayout}, {@link LockPalette},
 * {@link LockArc} and the {@link LockTracker.Track}, and are proved by unit tests. What is left here
 * is placing them and calling the engine, which is the part nobody can test without a screen.
 *
 * <p><b>Every value drawn is one the server published.</b> The state word, the reason, the
 * percentages and the band are read from the track's {@link Readout} and are never eased. Only the
 * ring's fill and the quality meter's fill ease, and only towards the published number, so a viewer
 * with reduced motion sees the same numbers, words, and end state without waiting for a bar.
 *
 * <p>Text is built when the published lock changes and kept on the track, so a frame between changes
 * builds no {@link Component}s of its own. The ring is a ring of small squares because the engine has
 * no arc primitive; they are drawn opaque so squares that overlap do not blend twice.
 */
public final class LockIndicator {

    /**
     * The width the indicator is laid out to, in scaled GUI pixels, so a caller can place it. It is
     * the room the longest English string needs beside the ring plus a few pixels, measured with a
     * real client's font rather than estimated: the widest is 179, see {@code docs/target-lock-ui.md}.
     */
    public static final int WIDTH = 184;

    /** Height of a row without a detail line. */
    public static final int ROW_HEIGHT = LockIndicatorLayout.ROW_HEIGHT;

    private static final int HEAD_Y = 2;
    private static final int STATUS_Y = 13;
    private static final int METER_Y = 15;
    private static final int METER_HEIGHT = 4;
    /** One cell of the quality meter, GUI pixels; cells are a pixel apart. */
    private static final int METER_CELL = 3;
    private static final int STATUS_GAP = 4;
    private static final double DIM_RING_BLEND = 0.4;
    private static final double METER_BACKING_ALPHA = 0.5;

    private LockIndicator() {
    }

    /**
     * Draws one lock.
     *
     * @param graphics the surface to draw on
     * @param font the font for its text
     * @param x the left edge of the row
     * @param y the top edge of the row
     * @param track the lock to draw
     * @param tick the client tick, for the pulse
     * @param config the viewer's accessibility settings
     * @return the height the row used, so a caller can stack the next below it
     */
    public static int render(
            GuiGraphics graphics,
            Font font,
            int x,
            int y,
            LockTracker.Track track,
            long tick,
            AccessibilityConfig config) {
        Lines lines = linesOf(track);
        Readout readout = lines.readout();
        int tone = LockPalette.toneArgb(readout.tone(), config);
        double pulse = LockIndicatorLayout.pulses(readout.tone()) ? LockMotion.pulse(tick, config) : 1.0;
        int drawn = LockPalette.scaleAlpha(tone, pulse);

        int textX = x + LockIndicatorLayout.TEXT_X;
        drawRing(graphics, x + LockIndicatorLayout.RING_CENTRE, y + LockIndicatorLayout.RING_CENTRE,
                track, tone, pulse, config, LockIndicatorLayout.ringRadius(track.settle()));
        graphics.drawString(font, lines.head(), textX, y + HEAD_Y, drawn, true);
        drawMeter(graphics, textX, y + METER_Y, track, config);
        // The quality readout takes its meter's colour, so the number never contradicts the bar beside it.
        int statusColour = LockIndicatorLayout.statusOf(readout) == LockIndicatorLayout.StatusKind.QUALITY
                ? LockPalette.qualityArgb(readout.qualityBand(), config)
                : drawn;
        graphics.drawString(font, lines.status(),
                textX + LockIndicatorLayout.METER_WIDTH + STATUS_GAP, y + STATUS_Y, statusColour, true);

        int detailY = y + LockIndicatorLayout.ROW_HEIGHT;
        if (lines.reason() != null) {
            graphics.drawString(font, lines.reason(), textX, detailY, drawn, true);
            detailY += LockIndicatorLayout.DETAIL_HEIGHT;
        }
        if (lines.jam() != null) {
            int jamColour = LockPalette.toneArgb(LockIndicatorLayout.jamTone(readout.jamming()), config);
            graphics.drawString(font, lines.jam(), textX, detailY, jamColour, true);
        }
        return LockIndicatorLayout.rowHeight(readout);
    }

    /**
     * Draws only one lock's acquisition ring, centred on a point — the same ring, colour, pulse,
     * fill and settle the row draws, for a surface that marks a lock where its contact is.
     *
     * <p>Issue #164's tactical plot rings each locked contact with this rather than drawing a lock
     * of its own, so a lock reads the same on the plot as in the row beside it.
     *
     * @param graphics the surface to draw on
     * @param centreX the ring's centre
     * @param centreY the ring's centre
     * @param track the lock to draw
     * @param tick the client tick, for the pulse
     * @param config the viewer's accessibility settings
     */
    public static void renderRing(
            GuiGraphics graphics,
            int centreX,
            int centreY,
            LockTracker.Track track,
            long tick,
            AccessibilityConfig config) {
        Readout readout = track.readout();
        int tone = LockPalette.toneArgb(readout.tone(), config);
        double pulse = LockIndicatorLayout.pulses(readout.tone()) ? LockMotion.pulse(tick, config) : 1.0;
        drawRing(graphics, centreX, centreY, track, tone, pulse, config,
                LockIndicatorLayout.ringRadius(track.settle()));
    }

    /**
     * Issue #216: the same ring, drawn around a contact's bracket on the conformal overlay rather than
     * at a lock row's own size. Everything but the radius is the row's: the fill, the colours, the
     * pulse, the settle and the loss decay, from the same tracker, so the overlay's ring and the lock
     * row can never disagree and no ring animation exists twice.
     *
     * <p>ADR-0078 D5 (lock-on v2): around a bracket an acquiring ring starts outside its settled radius
     * and closes on the target as the acquisition fills ({@link LockIndicatorLayout#closingRadius}), and
     * when the lock is made it snaps with a brief outer flash ({@link LockIndicatorLayout#snapFlash}).
     * Reduced motion keeps the ring at its settled radius; reduced motion or flashing drops the flash.
     *
     * @param graphics the surface to draw on
     * @param centreX the ring's centre
     * @param centreY the ring's centre
     * @param baseRadius the settled radius in pixels, positive
     * @param track the lock to draw
     * @param tick the client tick, for the pulse
     * @param config the viewer's accessibility settings
     */
    public static void renderRing(
            GuiGraphics graphics,
            int centreX,
            int centreY,
            int baseRadius,
            LockTracker.Track track,
            long tick,
            AccessibilityConfig config) {
        Readout readout = track.readout();
        int tone = LockPalette.toneArgb(readout.tone(), config);
        double pulse = LockIndicatorLayout.pulses(readout.tone()) ? LockMotion.pulse(tick, config) : 1.0;
        int closing = LockIndicatorLayout.closingRadius(baseRadius, readout.state(), track.shownProgress(),
                config.motionReduced());
        drawRing(graphics, centreX, centreY, track, tone, pulse, config,
                LockIndicatorLayout.ringRadiusAround(closing, track.settle()));
        double snap = LockIndicatorLayout.snapFlash(readout.state(), track.settle(), config.motionReduced(),
                config.flashReduced());
        if (snap > 0.0) {
            int flash = LockPalette.scaleAlpha(0xFFFFFFFF, 0.8 * snap);
            int radius = baseRadius + 3 + (int) Math.round(6.0 * snap);
            for (int segment = 0; segment < LockArc.SEGMENTS; segment++) {
                int sx = centreX + LockArc.offsetX(segment, radius);
                int sy = centreY + LockArc.offsetY(segment, radius);
                graphics.fill(sx, sy, sx + 1, sy + 1, flash);
            }
        }
    }

    private static void drawRing(
            GuiGraphics graphics,
            int centreX,
            int centreY,
            LockTracker.Track track,
            int tone,
            double pulse,
            AccessibilityConfig config,
            int radius) {
        Readout readout = track.readout();
        RingMode mode = LockIndicatorLayout.ringModeOf(readout.state());
        int dim = LockPalette.mix(0xFF000000, LockPalette.toneArgb(Tone.IDLE, config), DIM_RING_BLEND);
        int lit = LockPalette.mix(
                dim, tone, LockIndicatorLayout.ringIntensity(readout.state(), track.lossFade(), pulse));

        int litSegments;
        double partial = 0.0;
        switch (mode) {
            case EMPTY -> litSegments = 0;
            case PROGRESS -> {
                litSegments = LockArc.litSegments(track.shownProgress());
                partial = LockArc.partialSegment(track.shownProgress());
            }
            case CLOSED, BROKEN -> litSegments = LockArc.SEGMENTS;
            default -> throw new IllegalStateException("unhandled ring mode " + mode);
        }
        int partialColour = LockPalette.mix(dim, tone, partial);
        boolean broken = mode == RingMode.BROKEN;
        int reach = LockIndicatorLayout.SEGMENT_REACH;
        for (int segment = 0; segment < LockArc.SEGMENTS; segment++) {
            if (broken && LockIndicatorLayout.brokenGap(segment)) {
                // A lost lock's ring is broken: its gaps are not drawn at all, not even dim.
                continue;
            }
            int colour = segment < litSegments ? lit : (segment == litSegments && partial > 0.0 ? partialColour : dim);
            int sx = centreX + LockArc.offsetX(segment, radius);
            int sy = centreY + LockArc.offsetY(segment, radius);
            graphics.fill(sx - reach, sy - reach, sx + reach, sy + reach, colour);
        }
    }

    private static void drawMeter(
            GuiGraphics graphics, int x, int y, LockTracker.Track track, AccessibilityConfig config) {
        Readout readout = track.readout();
        int backing = LockPalette.scaleAlpha(LockPalette.toneArgb(Tone.IDLE, config), METER_BACKING_ALPHA);
        int filled = readout.qualityVisible() ? LockIndicatorLayout.meterFill(track.shownQuality()) : 0;
        int quality = LockPalette.qualityArgb(readout.qualityBand(), config);
        int end = x + LockIndicatorLayout.METER_WIDTH;
        // In cells, as every holographic Tactical bar is (Issue #505): the same fill, the same colours.
        for (int cell = x; cell < end; cell += METER_CELL + 1) {
            int right = Math.min(end, cell + METER_CELL);
            graphics.fill(cell, y, right, y + METER_HEIGHT, backing);
            int lit = Math.min(right, x + filled);
            if (lit > cell) {
                graphics.fill(cell, y, lit, y + METER_HEIGHT, quality);
            }
        }
    }

    private static Lines linesOf(LockTracker.Track track) {
        Readout readout = track.readout();
        if (track.renderCache() instanceof Lines cached && cached.readout() == readout) {
            return cached;
        }
        Component head = Component.translatable(
                LockIndicatorPresentation.HEAD_KEY,
                readout.contact().value(),
                Component.translatable(readout.stateKey()));
        Component status = switch (LockIndicatorLayout.statusOf(readout)) {
            case QUALITY -> Component.translatable(
                    LockIndicatorPresentation.QUALITY_LABEL_KEY,
                    readout.qualityPercent(),
                    Component.translatable(readout.qualityKey()));
            case PROGRESS -> Component.translatable(
                    LockIndicatorPresentation.PROGRESS_LABEL_KEY, readout.progressPermille() / 10);
            case NONE -> Component.translatable(readout.qualityKey());
        };
        Component reason = readout.causeVisible() ? Component.translatable(readout.causeKey()) : null;
        Component jam = readout.jamVisible()
                ? Component.translatable(
                        LockIndicatorPresentation.JAM_LABEL_KEY, Component.translatable(readout.jamKey()))
                : null;
        Lines built = new Lines(readout, head, status, reason, jam);
        track.renderCache(built);
        return built;
    }

    /** Text built from one published readout, kept on its track until the readout changes. */
    private record Lines(Readout readout, Component head, Component status, Component reason, Component jam) {
    }
}
