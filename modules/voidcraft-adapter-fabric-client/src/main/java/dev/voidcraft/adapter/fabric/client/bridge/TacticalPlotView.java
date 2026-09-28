package dev.voidcraft.adapter.fabric.client.bridge;

import dev.voidcraft.adapter.fabric.client.sensor.ContactPlotPaging;
import dev.voidcraft.adapter.fabric.client.sensor.ContactPlotPanel;
import dev.voidcraft.adapter.fabric.client.sensor.ContactPlotSurface;
import dev.voidcraft.client.bridge.AccessibilityConfig;
import dev.voidcraft.client.bridge.ConsolePalette;
import dev.voidcraft.client.lock.LockTracker;
import dev.voidcraft.client.sensor.ContactPlot;
import dev.voidcraft.client.sensor.ScienceHudPresentation;
import dev.voidcraft.contract.sensor.ScienceProjection;
import java.util.Optional;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;

/**
 * Issue #164: the Tactical console's plot view — the tactical contact plot, drawn over the console's
 * section boxes at {@link TacticalConsolePanel#plotRegion}.
 *
 * <p>It is the same {@link ContactPlotPanel} the corner HUD draws, from the same Science report and
 * the same lock tracker; this class only holds what one console keeps between frames (the plot of
 * the last report, its prepared text, the surface it draws through) and places it. The plot is
 * re-derived only when a new report arrives, its text only when the plot, the locks or the settings
 * change, and the whole view is one managed batch. A vacant report, or none, is drawn as an empty
 * sky: whoever is looking at this is seated at the console.
 */
public final class TacticalPlotView {

    private ScienceProjection plottedReport;
    private ContactPlot plot = ContactPlot.EMPTY;
    private ContactPlotPanel.Prepared prepared;
    private ContactPlotSurface surface;

    /** Where the view goes on the panel; fixed by the panel's layout, so worked out once. */
    private static final TacticalConsolePanel.PlotRegion REGION = TacticalConsolePanel.plotRegion();

    /**
     * How many legend pages the last frame drew.
     *
     * @return at least one
     */
    public int pages() {
        return prepared == null ? 1 : prepared.pages();
    }

    /**
     * Draws the view.
     *
     * @param graphics this frame's graphics
     * @param font the console's font
     * @param left the console panel's left edge
     * @param top the console panel's top edge
     * @param report this seat's Science report, if one has arrived
     * @param locks this seat's own locks
     * @param tick the client tick
     * @param accessibility the viewer's accessibility settings
     * @param page the legend page to show
     */
    public void render(
            GuiGraphics graphics,
            Font font,
            int left,
            int top,
            Optional<ScienceProjection> report,
            LockTracker locks,
            long tick,
            AccessibilityConfig accessibility,
            int page) {
        ScienceProjection current = report.orElse(null);
        if (current != plottedReport) {
            plottedReport = current;
            plot = current == null ? ContactPlot.EMPTY : ScienceHudPresentation.plotOf(current);
        }
        surface = surface == null ? new ContactPlotSurface(graphics, font) : surface.bind(graphics, font);
        prepared = ContactPlotPanel.prepare(prepared, plot, locks, accessibility, surface, ContactPlotPaging.HINT);
        TacticalConsolePanel.PlotRegion region = REGION;
        int x = left + region.x();
        int y = top + region.y();
        graphics.drawManaged(() -> {
            cover(graphics, left, top);
            ContactPlotPanel.render(surface, x, y, prepared, locks, tick, accessibility, page);
        });
    }

    /**
     * Covers the section boxes with the panel's background, opaque where the panel's own is slightly
     * translucent, so nothing of the sections under a view shows through it. The plot view, the
     * Banks page (Issue #272) and the Tractor page (Issue #276) draw over it.
     *
     * <p>The sections' text is batched and drawn when the frame's buffers are flushed, after every
     * fill in the same batch; the lock row's ring flushes the batch part way through the sections, so
     * the lock's own lines, queued after it, would otherwise be drawn on top of this cover. Flushing
     * first draws everything the sections queued, and then covers it.
     *
     * @param graphics this frame's graphics
     * @param left the console panel's left edge
     * @param top the console panel's top edge
     */
    public static void cover(GuiGraphics graphics, int left, int top) {
        int x = left + REGION.x();
        int y = top + REGION.y();
        graphics.flush();
        graphics.fill(x, y, x + REGION.width(), y + REGION.height(), ConsolePalette.BACKGROUND | 0xFF000000);
    }
}
