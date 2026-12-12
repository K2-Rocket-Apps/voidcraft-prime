package dev.voidcraft.adapter.fabric.client.hud;

import dev.voidcraft.client.bridge.AccessibilityConfig;
import dev.voidcraft.client.hud.OverlayContacts;
import dev.voidcraft.client.hud.OverlayFrame;
import dev.voidcraft.client.hud.TacticalOverlay;
import dev.voidcraft.client.hud.ViewPose;
import dev.voidcraft.client.lock.LockTracker;
import dev.voidcraft.contract.sensor.ScienceProjection;
import java.util.Optional;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;

/**
 * Issue #216: one surface's conformal overlay, kept between frames — the report it last decoded, the
 * pooled frame, the prepared text and the surface it draws through — and drawn over a viewport.
 *
 * <p>The seated Tactical console uses one today, over the whole screen, as the world is rendered
 * behind it. The sibling surfaces of #214 (the viewscreen, the glass and the gunner's sight) each keep
 * their own and hand it their own view.
 *
 * <p>Per frame it does three things and allocates nothing of its own: re-decodes the report only when a
 * new one has arrived, decides the frame ({@link TacticalOverlay#compute}), and draws it in one managed
 * batch.
 */
public final class TacticalOverlayView {

    private ScienceProjection decodedReport;
    private OverlayContacts contacts = OverlayContacts.EMPTY;
    private final OverlayFrame frame = new OverlayFrame();
    /** Whether the selected contact's bracket and ring are left to the caller's own reticle (Issue #505). */
    private boolean reticleElsewhere;
    private TacticalOverlayPanel.Prepared prepared;
    private GuiOverlaySurface surface;

    /** What the managed draw reads; set just before it runs, so the draw itself is one pre-built object. */
    private int drawLeft;
    private int drawTop;
    private int drawWidth;
    private int drawHeight;
    private LockTracker drawLocks;
    private long drawTick;
    private AccessibilityConfig drawAccessibility;
    /** Negative for the full layout; otherwise the compact layout, keeping this many pixels at the top clear. */
    private int drawReservedTop = -1;
    /** In the full layout, the pixels at the foot of the view the caller's own controls occupy. */
    private int drawReservedBottom;
    private final Runnable draw = () -> {
        if (drawReservedTop < 0) {
            TacticalOverlayPanel.render(surface, drawLeft, drawTop, drawWidth, drawHeight, frame, prepared, drawLocks,
                    drawTick, drawAccessibility, drawReservedBottom);
        } else {
            TacticalOverlayPanel.renderCompact(surface, drawLeft, drawTop, drawWidth, drawHeight, frame, prepared,
                    drawLocks, drawTick, drawAccessibility, drawReservedTop, reticleElsewhere);
        }
    };

    /**
     * Draws the overlay.
     *
     * @param graphics this frame's graphics
     * @param font the font
     * @param left the viewport's left edge
     * @param top the viewport's top edge
     * @param pose the view, whose width and height are the viewport's
     * @param report this seat's Science report, if one has arrived
     * @param locks this seat's own lock tracker
     * @param tick the client tick
     * @param accessibility the viewer's accessibility settings
     * @param roundSpeed the fire-control mount's round speed ({@code FireControlMount.roundSpeed}), NaN
     *     when there is none — in which case no pip is drawn
     * @param reportHeldTicks client ticks since the report arrived, which the pip is carried forward over
     */
    public void render(GuiGraphics graphics, Font font, int left, int top, ViewPose pose,
            Optional<ScienceProjection> report, LockTracker locks, long tick, AccessibilityConfig accessibility,
            double roundSpeed, int reportHeldTicks) {
        render(graphics, font, left, top, pose, report, locks, tick, accessibility, roundSpeed, reportHeldTicks,
                TacticalOverlay.LineOfSight.CLEAR, -1);
    }

    /**
     * Draws the overlay, with a line-of-sight test and a choice of layout.
     *
     * @param graphics this frame's graphics
     * @param font the font
     * @param left the viewport's left edge
     * @param top the viewport's top edge
     * @param pose the view, whose width and height are the viewport's
     * @param report the picture, if one has arrived
     * @param locks the lock tracker the rings are drawn from
     * @param tick the client tick
     * @param accessibility the viewer's accessibility settings
     * @param roundSpeed the fire-control mount's round speed, NaN when there is none
     * @param reportHeldTicks client ticks since the report arrived
     * @param sight what blocks the view's line of sight to a believed position
     * @param reservedTop negative for the full layout with its text column; otherwise the compact layout,
     *     keeping this many pixels at the top of the view free of tags for the caller's status strip
     */
    public void render(GuiGraphics graphics, Font font, int left, int top, ViewPose pose,
            Optional<ScienceProjection> report, LockTracker locks, long tick, AccessibilityConfig accessibility,
            double roundSpeed, int reportHeldTicks, TacticalOverlay.LineOfSight sight, int reservedTop) {
        render(graphics, font, left, top, pose, report, locks, tick, accessibility, roundSpeed, reportHeldTicks, sight,
                reservedTop, 0);
    }

    /**
     * Draws the overlay, with a line-of-sight test, a choice of layout, and room kept at the foot of the view
     * for the caller's own controls.
     *
     * @param graphics this frame's graphics
     * @param font the font
     * @param left the viewport's left edge
     * @param top the viewport's top edge
     * @param pose the view, whose width and height are the viewport's
     * @param report the picture, if one has arrived
     * @param locks the lock tracker the rings are drawn from
     * @param tick the client tick
     * @param accessibility the viewer's accessibility settings
     * @param roundSpeed the fire-control mount's round speed, NaN when there is none
     * @param reportHeldTicks client ticks since the report arrived
     * @param sight what blocks the view's line of sight to a believed position
     * @param reservedTop negative for the full layout with its text column; otherwise the compact layout,
     *     keeping this many pixels at the top of the view free of tags for the caller's status strip
     * @param reservedBottom in the full layout, how many pixels at the foot of the view the caller's own
     *     controls occupy, which the overlay's words stay above ({@link TacticalOverlayPanel#render})
     */
    public void render(GuiGraphics graphics, Font font, int left, int top, ViewPose pose,
            Optional<ScienceProjection> report, LockTracker locks, long tick, AccessibilityConfig accessibility,
            double roundSpeed, int reportHeldTicks, TacticalOverlay.LineOfSight sight, int reservedTop,
            int reservedBottom) {
        ScienceProjection current = report.orElse(null);
        if (current != decodedReport) {
            decodedReport = current;
            contacts = current == null ? OverlayContacts.EMPTY : OverlayContacts.of(current);
        }
        TacticalOverlay.compute(pose, contacts, accessibility, roundSpeed, tick, reportHeldTicks, sight, frame);
        drawReservedTop = reservedTop;
        drawReservedBottom = Math.max(0, reservedBottom);
        surface = surface == null ? new GuiOverlaySurface(graphics, font) : surface.bind(graphics, font);
        prepared = TacticalOverlayPanel.prepare(prepared, contacts, accessibility, surface);
        drawLeft = left;
        drawTop = top;
        drawWidth = pose.width();
        drawHeight = pose.height();
        drawLocks = locks;
        drawTick = tick;
        drawAccessibility = accessibility;
        // Hundreds of one-pixel fills: outside a managed draw each would flush the GUI buffer on its own.
        graphics.drawManaged(draw);
    }

    /**
     * Leaves the selected contact's bracket and lock ring, in the compact layout, to a reticle the caller draws
     * over the same frame (the main viewscreen's, Issue #505).
     *
     * @param elsewhere whether the caller draws it
     */
    public void reticleElsewhere(boolean elsewhere) {
        reticleElsewhere = elsewhere;
    }

    /**
     * The frame drawn last, for a caller that reports on it.
     *
     * @return the pooled frame, overwritten by the next {@link #render}
     */
    public OverlayFrame frame() {
        return frame;
    }
}
