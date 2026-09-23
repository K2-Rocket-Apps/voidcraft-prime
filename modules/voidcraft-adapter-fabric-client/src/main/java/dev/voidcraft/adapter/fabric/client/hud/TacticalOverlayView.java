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

    /**
     * The round speed the lead pip is solved for. None today: the seat's selected mount, and with it the
     * round it fires, is #211's, which is still open. Until it lands the pip is hidden rather than
     * solved for a guessed speed.
     */
    public static final double NO_SELECTED_MOUNT = Double.NaN;

    private ScienceProjection decodedReport;
    private OverlayContacts contacts = OverlayContacts.EMPTY;
    private final OverlayFrame frame = new OverlayFrame();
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
    private final Runnable draw = () -> TacticalOverlayPanel.render(surface, drawLeft, drawTop, drawWidth,
            drawHeight, frame, prepared, drawLocks, drawTick, drawAccessibility);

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
     * @param roundSpeed the selected mount's round speed, or {@link #NO_SELECTED_MOUNT}
     */
    public void render(GuiGraphics graphics, Font font, int left, int top, ViewPose pose,
            Optional<ScienceProjection> report, LockTracker locks, long tick, AccessibilityConfig accessibility,
            double roundSpeed) {
        ScienceProjection current = report.orElse(null);
        if (current != decodedReport) {
            decodedReport = current;
            contacts = current == null ? OverlayContacts.EMPTY : OverlayContacts.of(current);
        }
        TacticalOverlay.compute(pose, contacts, accessibility, roundSpeed, tick, frame);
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
     * The frame drawn last, for a caller that reports on it.
     *
     * @return the pooled frame, overwritten by the next {@link #render}
     */
    public OverlayFrame frame() {
        return frame;
    }
}
