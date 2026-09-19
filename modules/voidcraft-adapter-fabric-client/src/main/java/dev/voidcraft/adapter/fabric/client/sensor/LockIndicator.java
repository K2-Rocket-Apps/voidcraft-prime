package dev.voidcraft.adapter.fabric.client.sensor;

import dev.voidcraft.client.bridge.AccessibilityConfig;
import dev.voidcraft.client.lock.LockArc;
import dev.voidcraft.client.lock.LockIndicatorPresentation;
import dev.voidcraft.client.lock.LockIndicatorPresentation.Readout;
import dev.voidcraft.client.lock.LockIndicatorPresentation.Tone;
import dev.voidcraft.client.lock.LockMotion;
import dev.voidcraft.client.lock.LockPalette;
import dev.voidcraft.client.lock.LockTracker;
import dev.voidcraft.model.ewar.InterferenceBand;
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
 * own origin. Nothing here decides anything: which words, which colours, how full the ring is, and
 * how loud the lock reads all come from {@link LockIndicatorPresentation}, {@link LockPalette},
 * {@link LockArc} and the {@link LockTracker.Track}. What is left is turning them into rectangles
 * and text.
 *
 * <p><b>Every value drawn is one the server published.</b> The state word, the reason, the
 * percentages and the band are read from the track's {@link Readout} and are never eased. Only the
 * ring's fill and the quality meter's fill ease, and only towards the published number, so a viewer
 * with reduced motion sees the same numbers, words, and end state without waiting for a bar.
 *
 * <p>Text is built once per published change and kept on the track, so a steady frame builds no
 * {@link Component}s. The ring is a ring of small squares because the engine has no arc primitive.
 */
public final class LockIndicator {

    /** Width of one indicator row, in scaled GUI pixels, so a caller can lay out beside it. */
    public static final int WIDTH = 200;

    /** Height of a row without a detail line. */
    public static final int ROW_HEIGHT = 24;

    /** Extra height when the reason or the jamming marker is shown. */
    public static final int DETAIL_HEIGHT = 10;

    private static final int RING_RADIUS = 9;
    private static final int RING_CENTRE = RING_RADIUS + 3;
    private static final int SEGMENT_REACH = 1;
    private static final int SETTLE_GROWTH_PIXELS = 3;
    private static final int TEXT_X = 2 * RING_CENTRE + 4;
    private static final int METER_WIDTH = 60;
    private static final int METER_HEIGHT = 4;
    private static final double DIM_RING_ALPHA = 0.35;
    private static final double DIM_METER_ALPHA = 0.5;
    private static final int JAM_GAP = 8;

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
        Lines lines = linesOf(track, font);
        Readout readout = lines.readout();
        int tone = LockPalette.toneArgb(readout.tone(), config);
        boolean pulses = readout.tone() == Tone.WARNING || readout.tone() == Tone.CRITICAL;
        int drawn = LockPalette.scaleAlpha(tone, pulses ? LockMotion.pulse(tick, config) : 1.0);

        drawRing(graphics, x + RING_CENTRE, y + RING_CENTRE, track, tone, drawn, config);

        graphics.drawString(font, lines.head(), x + TEXT_X, y + 1, drawn, true);
        drawMeter(graphics, x + TEXT_X, y + 13, track, config);
        graphics.drawString(font, lines.status(), x + TEXT_X + METER_WIDTH + 4, y + 11, drawn, true);

        int height = ROW_HEIGHT;
        if (lines.reason() != null || lines.jam() != null) {
            int detailY = y + ROW_HEIGHT;
            int detailX = x + TEXT_X;
            if (lines.reason() != null) {
                graphics.drawString(font, lines.reason(), detailX, detailY, drawn, true);
                detailX += lines.reasonWidth() + JAM_GAP;
            }
            if (lines.jam() != null) {
                int jamColour = LockPalette.toneArgb(jamTone(readout.jamming()), config);
                graphics.drawString(font, lines.jam(), detailX, detailY, jamColour, true);
            }
            height += DETAIL_HEIGHT;
        }
        return height;
    }

    private static void drawRing(
            GuiGraphics graphics,
            int centreX,
            int centreY,
            LockTracker.Track track,
            int tone,
            int drawn,
            AccessibilityConfig config) {
        Readout readout = track.readout();
        int radius = RING_RADIUS + (int) Math.round(SETTLE_GROWTH_PIXELS * track.settle());
        int dim = LockPalette.scaleAlpha(LockPalette.toneArgb(Tone.IDLE, config), DIM_RING_ALPHA);

        int lit;
        double partial = 0.0;
        int litColour = drawn;
        switch (readout.state()) {
            case ACQUIRING -> {
                lit = LockArc.litSegments(track.shownProgress());
                partial = LockArc.partialSegment(track.shownProgress());
            }
            case LOCKED, DEGRADED -> lit = LockArc.SEGMENTS;
            case BROKEN -> {
                lit = LockArc.SEGMENTS;
                litColour = LockPalette.scaleAlpha(drawn, 0.55 + 0.45 * track.lossFade());
            }
            default -> lit = 0;
        }
        for (int segment = 0; segment < LockArc.SEGMENTS; segment++) {
            int colour;
            if (segment < lit) {
                colour = litColour;
            } else if (segment == lit && partial > 0.0) {
                colour = LockPalette.scaleAlpha(tone, Math.max(partial, DIM_RING_ALPHA));
            } else {
                colour = dim;
            }
            int sx = centreX + LockArc.offsetX(segment, radius);
            int sy = centreY + LockArc.offsetY(segment, radius);
            graphics.fill(sx - SEGMENT_REACH, sy - SEGMENT_REACH, sx + SEGMENT_REACH, sy + SEGMENT_REACH, colour);
        }
    }

    private static void drawMeter(
            GuiGraphics graphics, int x, int y, LockTracker.Track track, AccessibilityConfig config) {
        Readout readout = track.readout();
        int backing = LockPalette.scaleAlpha(LockPalette.toneArgb(Tone.IDLE, config), DIM_METER_ALPHA);
        graphics.fill(x, y, x + METER_WIDTH, y + METER_HEIGHT, backing);
        if (readout.qualityVisible()) {
            int filled = (int) Math.round(track.shownQuality() * METER_WIDTH);
            graphics.fill(x, y, x + filled, y + METER_HEIGHT, LockPalette.qualityArgb(readout.qualityBand(), config));
        }
    }

    private static Tone jamTone(InterferenceBand band) {
        return band == InterferenceBand.LIGHT ? Tone.WARNING : Tone.CRITICAL;
    }

    private static Lines linesOf(LockTracker.Track track, Font font) {
        Readout readout = track.readout();
        if (track.renderCache() instanceof Lines cached && cached.readout() == readout) {
            return cached;
        }
        Component head = Component.translatable(
                LockIndicatorPresentation.HEAD_KEY,
                readout.contact().value(),
                Component.translatable(readout.stateKey()));
        Component status;
        if (readout.qualityVisible()) {
            status = Component.translatable(
                    LockIndicatorPresentation.QUALITY_LABEL_KEY,
                    readout.qualityPercent(),
                    Component.translatable(readout.qualityKey()));
        } else if (readout.progressVisible()) {
            status = Component.translatable(
                    LockIndicatorPresentation.PROGRESS_LABEL_KEY, readout.progressPermille() / 10);
        } else {
            status = Component.translatable(readout.qualityKey());
        }
        Component reason = readout.causeVisible() ? Component.translatable(readout.causeKey()) : null;
        Component jam = readout.jamVisible()
                ? Component.translatable(
                        LockIndicatorPresentation.JAM_LABEL_KEY, Component.translatable(readout.jamKey()))
                : null;
        int reasonWidth = reason == null ? 0 : font.width(reason);
        Lines built = new Lines(readout, head, status, reason, reasonWidth, jam);
        track.renderCache(built);
        return built;
    }

    /** Text built from one published readout, kept on its track until the readout changes. */
    private record Lines(
            Readout readout, Component head, Component status, Component reason, int reasonWidth, Component jam) {
    }
}
