package dev.voidcraft.adapter.fabric.client.bridge;

import dev.voidcraft.client.bridge.AccessibilityConfig;
import dev.voidcraft.client.hud.OverlayFrame;
import dev.voidcraft.client.hud.OverlayKeys;
import dev.voidcraft.client.hud.OverlayMark;
import dev.voidcraft.client.lock.LockTracker;
import dev.voidcraft.client.tactical.holo.ReticleMotion;
import dev.voidcraft.model.lock.LockState;
import net.minecraft.Util;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.network.chat.Component;

/**
 * The Tactical console's target reticle (ADR-0135 Amendment 3), for the surfaces outside the console that mark the
 * designated contact over a view: the seated pilot's canopy and the main viewscreen (Issue #505). It is the View
 * page's own reticle, with the same sequence: it flies from the last target to the new one, its brackets slam shut,
 * its rings close as the lock fills, it flashes when the lock is made, turns amber and shakes when it degrades and
 * breaks into shards when it is lost.
 *
 * <p>It draws only the mark the surface's own {@code TacticalOverlay.compute} decided was the selected one, at the
 * place and size that decision gave it, with that mark's own lock state and progress: it decides nothing. Each
 * surface keeps its own instance, so each has its own motion.
 */
public final class HoloTargetReticle {

    private final ReticleMotion motion = new ReticleMotion();

    /**
     * Draws the reticle on the frame's selected contact, if it has one in view, and the shards of a lost one.
     *
     * @param graphics the surface's graphics, whose pose is in the surface's own pixels
     * @param font the font
     * @param unit real pixels per surface pixel
     * @param guiScale real pixels per GUI pixel
     * @param frame the marks the surface's own overlay decided this frame
     * @param locks the tracker the surface's lock cues come from, whose eased progress the rings close by
     * @param width the view's width, surface pixels
     * @param height the view's height, surface pixels
     * @param config the viewer's settings
     * @param alpha how much of it is drawn
     * @param words whether the lock's word is written under it: where nothing else on the surface says it
     */
    public void draw(GuiGraphics graphics, Font font, double unit, double guiScale, OverlayFrame frame,
            LockTracker locks, int width, int height, AccessibilityConfig config, double alpha, boolean words) {
        long nowMs = Util.getMillis();
        OverlayMark selected = null;
        OverlayMark lostMark = null;
        OverlayMark previous = null;
        for (int index = 0; index < frame.size(); index++) {
            OverlayMark mark = frame.mark(index);
            if (mark.emphasis() == OverlayMark.Emphasis.SELECTED) {
                selected = mark;
            }
            if (mark.token().value() == motion.lost() && mark.kind() == OverlayMark.Kind.BRACKET) {
                lostMark = mark;
            }
            if (mark.token().value() == motion.previous()) {
                previous = mark;
            }
        }
        LockState lock = selected == null || selected.lockOrNull() == null ? LockState.UNLOCKED
                : selected.lockOrNull();
        motion.update(selected == null ? ReticleMotion.NONE : selected.token().value(), lock, nowMs);
        boolean still = config.motionReduced();
        double shatter = motion.shatter(nowMs);
        boolean drawsReticle = selected != null && selected.kind() == OverlayMark.Kind.BRACKET;
        if (!drawsReticle && !(shatter >= 0 && !still && lostMark != null)) {
            return;
        }
        HoloPen pen = new HoloPen(graphics, font, unit, guiScale);
        pen.alpha = alpha;
        try {
            if (drawsReticle) {
                double before = pen.alpha;
                // As faint as the overlay's own mark for it would be: an old or failing fix fades.
                pen.alpha *= selected.drawnOpacity();
                reticle(pen, selected, previous, lock, progressOf(selected, lock, locks), nowMs, still, width, height,
                        config, words);
                pen.alpha = before;
            }
            if (shatter >= 0 && !still && lostMark != null) {
                HoloReticle.shards(pen, lostMark.x(), lostMark.y(), Math.max(12, lostMark.halfSize()), shatter);
            }
            pen.flushText();
        } finally {
            pen.reset();
        }
    }

    /** @return the lock's progress as the lock component eases it, the report's own figure when it has no track */
    private static double progressOf(OverlayMark mark, LockState lock, LockTracker locks) {
        double progress = mark.lockProgressPermille() / 1000.0;
        if (lock == LockState.ACQUIRING && locks != null) {
            for (int index = 0; index < locks.size(); index++) {
                LockTracker.Track track = locks.track(index);
                if (track.readout().contact().equals(mark.token())) {
                    progress = track.shownProgress();
                }
            }
        }
        return Math.max(0.0, Math.min(1.0, progress));
    }

    private void reticle(HoloPen pen, OverlayMark mark, OverlayMark previous, LockState lock, double progress,
            long nowMs, boolean still, int width, int height, AccessibilityConfig config, boolean words) {
        double x = mark.x();
        double y = mark.y();
        // Hugging the hull as the console's does: from the size band's believed half-size, never larger than a
        // tenth of the view's width, so it fits a small panel as it fits a window.
        double radius = Math.max(12, Math.min(Math.min(64, width * 0.1), mark.halfSize() * 0.45));
        double fly = still ? 1.0 : motion.fly(nowMs);
        if (fly < 1.0) {
            // From the contact it leaves, as the console's does, or from the middle of the view.
            double fromX = previous != null ? previous.x() : width / 2.0;
            double fromY = previous != null ? previous.y() : height / 2.0;
            pen.additive();
            pen.line(fromX, fromY, x, y, HoloPen.CYAN, 0.5 * (1 - fly), 0.6);
            x = fromX + (x - fromX) * fly;
            y = fromY + (y - fromY) * fly;
        }
        if (mark.fuzzy() && mark.halfSize() > radius * 1.5) {
            // A loose fix: the box it is believed to be in, as a broken ring, so the reticle claims no more.
            pen.additive();
            int rgb = HoloReticle.lockRgb(lock, config);
            for (int i = 0; i < 12; i++) {
                double from = i * Math.PI / 6;
                pen.arc(mark.x(), mark.y(), mark.halfSize(), from, from + 0.26, rgb, 0.5, 0.6);
            }
        }
        if (mark.occluded()) {
            // Seen through a hull: where the contact is believed to be, not a contact in plain sight.
            double before = pen.alpha;
            pen.alpha *= 0.4;
            HoloReticle.draw(pen, x, y, radius, lock, progress, motion, nowMs, true, config);
            pen.alpha = before;
            return;
        }
        HoloReticle.draw(pen, x, y, radius, lock, progress, motion, nowMs, false, config);
        if (words) {
            Component word = lock == LockState.ACQUIRING
                    ? Component.translatable("voidcraft.tactical.holo.lock.acquiring", (int) Math.round(progress * 100))
                    : Component.translatable(OverlayKeys.cardLockKey(lock));
            pen.text(word, x, Math.min(y + radius * 1.45 + 6, height - pen.lineHeight() - 2),
                    HoloReticle.lockRgb(lock, config), HoloPen.CENTRE);
        }
    }
}
