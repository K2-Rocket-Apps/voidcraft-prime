package dev.voidcraft.adapter.fabric.client.sensor;

import dev.voidcraft.adapter.fabric.client.bridge.AccessibilityHolder;
import dev.voidcraft.adapter.fabric.client.bridge.ConsoleScreens;
import dev.voidcraft.adapter.fabric.client.damage.HullImpactClientState;
import dev.voidcraft.client.bridge.AccessibilityConfig;
import dev.voidcraft.client.bridge.ConsolePalette;
import dev.voidcraft.client.lock.LockTracker;
import dev.voidcraft.client.sensor.ContactPlot;
import dev.voidcraft.client.sensor.ScienceHudPresentation;
import dev.voidcraft.contract.sensor.ScienceProjection;
import dev.voidcraft.model.shield.ShieldRegion;
import java.util.Locale;
import java.util.Optional;
import net.fabricmc.fabric.api.client.rendering.v1.HudRenderCallback;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.network.chat.Component;

/**
 * The Science and Tactical corner readout: Issue #164's tactical plot of every contact this player
 * holds — where each is, how well it is known, how stale it is, how deeply it is classified and how
 * much another scan would buy, and whether it is locked — plus their own designated solution when
 * they hold one, their own locks, their own suite's interference band when it has anything to say,
 * and — for a seat that may command it — how their own hull's point-defense array is set.
 *
 * <p>Every value drawn here is one this player's own client already received in {@link
 * ScienceClientState} — nothing is computed from anywhere else, only derived and formatted,
 * matching {@code ShieldImpactHud}'s own split between decoding and presentation. The plot is drawn
 * by {@link ContactPlotPanel} from {@code ContactPlotPresentation}'s reading of the report; locks
 * are drawn by {@link LockIndicator}, the one lock component, which the plot rings contacts with and
 * the Tactical console calls the same way.
 *
 * <p>Its colours come from Issue #148's shared {@link ConsolePalette} rather than private
 * constants, so a plain HUD readout line reads the same white as a bridge console's own high-value
 * text instead of the two ever drifting apart by hand.
 */
public final class ScienceHud {

    private static final int LINE_COLOR = ConsolePalette.TEXT_PRIMARY;
    private static final int LINE_HEIGHT = 10;

    /**
     * How many client ticks a hull-impact station readout stays on screen after arriving, ten
     * seconds — long enough for a Damage Control seat to read it, short enough that a hit from
     * minutes ago cannot be mistaken for a current one.
     */
    private static final long HULL_IMPACT_READOUT_MAX_AGE_TICKS = 200L;

    /** Space between the plot and the lines under it. */
    private static final int PLOT_GAP = 4;

    /**
     * The report the plot was last derived from, compared by identity: a new report is a new object,
     * and a frame between reports re-derives nothing.
     */
    private static ScienceProjection plottedReport;

    private static ContactPlot plot = ContactPlot.EMPTY;

    private static ContactPlotPanel.Prepared prepared;

    /** The height the plot used on the frame just drawn, read back out of the managed draw. */
    private static int plotHeight;

    /** Real pixels per HUD unit this frame, which the holotank's pen draws in. */
    private static double unit = 1.0;

    /** Where this frame's plot goes, and under which settings: what {@link #DRAW_PLOT} reads. */
    private static int plotX;
    private static int plotY;
    private static AccessibilityConfig plotAccessibility;

    /**
     * The one surface the plot is drawn through, rebound to each frame's graphics: the game makes a
     * new {@link GuiGraphics} every frame, and a new surface with it would be an allocation per frame
     * for nothing.
     */
    private static ContactPlotSurface surface;

    /**
     * The plot's managed draw, built once. A lambda capturing this frame's locals would be a new
     * object every frame; this one reads the statics above, which the frame sets just before it runs.
     */
    private static final Runnable DRAW_PLOT = () -> plotHeight = ContactPlotPanel.render(surface, plotX, plotY,
            prepared, ScienceClientState.locks(), ScienceClientState.tick(), plotAccessibility,
            ContactPlotPaging.page(), HudLayout.density() == HudLayout.Density.COMPACT, true);

    private ScienceHud() {
    }

    /** Registers the HUD overlay. Called once at client start. */
    public static void registerAll() {
        HudRenderCallback.EVENT.register(ScienceHud::render);
    }

    private static int right;
    private static int bottom;

    /** Right edge of this frame's contact readout in GUI pixels. */
    public static int right() {
        return right;
    }

    /** Lower edge of this frame's contact readout in GUI pixels. */
    public static int bottom() {
        return bottom;
    }

    private static void render(GuiGraphics graphics, float tickDelta) {
        right = 0;
        bottom = 0;
        Minecraft client = Minecraft.getInstance();
        if (client.player == null || client.options.hideGui || HudLayout.density() == HudLayout.Density.OFF) {
            return;
        }
        // ADR-0094: drawn at the size it has at GUI scale 2 at most, so it never fills a large-scale screen.
        float factor = HudLayout.push(graphics);
        unit = client.getWindow().getGuiScale() * factor;
        try {
            draw(graphics, client);
        } finally {
            graphics.pose().popPose();
        }
    }

    private static void draw(GuiGraphics graphics, Minecraft client) {
        if (dev.voidcraft.adapter.fabric.client.seat.holo.SeatHoloRenderer.lit()) {
            // A seated pilot's rig carries this seat's picture on its own glass and canopy (ADR-0131): the corner
            // read-out would be a third copy of it over the view.
            return;
        }
        if (ConsoleScreens.isConsole(client.screen)) {
            // An open console is the operator's whole view: this corner readout drew through its
            // translucent panel as ghost text (ConsoleScreens), and the Tactical console's overlay
            // view draws this seat's picture over the whole window with its own listing.
            return;
        }
        Optional<ScienceProjection> report = ScienceClientState.current();
        Optional<HullImpactClientState.StationReadout> hullImpact =
                HullImpactClientState.lastStationReadout(HULL_IMPACT_READOUT_MAX_AGE_TICKS);
        if (report.isEmpty() && hullImpact.isEmpty()) {
            return;
        }
        if (hullImpact.isPresent() || report.isPresent() && !ScienceHudPresentation.vacant(report.orElseThrow())) {
            int[] box = HudLayout.reservedBox(client.getWindow().getGuiScale());
            right = box[0];
            bottom = box[1];
        }
        // A Damage Control seat's readout does not depend on this player also holding a live
        // sensor contact, so every row below folds an absent report to an empty value rather than
        // short-circuiting the whole HUD the way the report-only early return above used to.
        Optional<ScienceHudPresentation.SolutionRow> solution =
                report.flatMap(ScienceHudPresentation::solutionRowOf);
        LockTracker locks = ScienceClientState.locks();
        Optional<ScienceHudPresentation.PointDefenseRow> pointDefense =
                report.flatMap(ScienceHudPresentation::pointDefenseRowOf);
        int x = 6;
        int y = 6;
        AccessibilityConfig accessibility = AccessibilityHolder.get();
        if (report.isPresent() && !ScienceHudPresentation.vacant(report.get())) {
            // A vacant report is what a seat that stood up is sent last, so it draws nothing here; the
            // Tactical console's plot view is where a seated crew member sees an empty sky.
            if (report.get() != plottedReport) {
                plottedReport = report.get();
                plot = ScienceHudPresentation.plotOf(plottedReport);
            }
            surface = surface == null
                    ? new ContactPlotSurface(graphics, client.font)
                    : surface.bind(graphics, client.font);
            prepared = ContactPlotPanel.prepare(
                    prepared, plot, locks, accessibility, surface, ContactPlotPaging.HINT);
            plotX = x;
            plotY = y;
            plotAccessibility = accessibility;
            // The Tactical console's own holotank, small, in the plot's square (Issue #505): the legend beside it
            // is the plot's, so its words and its order are unchanged.
            dev.voidcraft.adapter.fabric.client.bridge.HudHoloTank.draw(graphics, client, x, y,
                    ContactPlotPanel.PLOT_SIZE, unit, accessibility);
            // One managed batch: the plot is hundreds of one-pixel fills, and outside a managed draw
            // every fill and every string flushes the GUI buffer on its own.
            graphics.drawManaged(DRAW_PLOT);
            y += plotHeight + PLOT_GAP;
        }
        if (solution.isPresent()) {
            graphics.drawString(client.font, solutionLine(solution.get()), x, y, LINE_COLOR, true);
            y += LINE_HEIGHT;
        }
        for (int i = 0; i < locks.size(); i++) {
            y += LockIndicator.render(
                    graphics, client.font, x, y, locks.track(i), ScienceClientState.tick(), accessibility);
        }
        // The Tactical console shows point defense; the compact HUD leaves that room to the view.
        if (pointDefense.isPresent() && HudLayout.density() == HudLayout.Density.FULL) {
            graphics.drawString(
                    client.font, pointDefenseLine(pointDefense.get()), x, y, LINE_COLOR, true);
            y += LINE_HEIGHT;
        }
        if (hullImpact.isPresent()) {
            graphics.drawString(client.font, hullImpactLine(hullImpact.get()), x, y, LINE_COLOR, true);
        }
    }

    private static Component solutionLine(ScienceHudPresentation.SolutionRow row) {
        Component subsystem = row.hasSubsystem()
                ? Component.translatable(row.staleSubsystem()
                        ? "voidcraft.science.solution.subsystem_stale"
                        : "voidcraft.science.solution.subsystem")
                : Component.translatable("voidcraft.science.solution.whole_hull");
        return Component.translatable(
                "voidcraft.science.solution",
                permillePercent(row.qualityPermille()), row.ageTicks(), subsystem);
    }

    /**
     * How this seat's own point-defense array is set: the one word a crew reads first, then the
     * counts behind it. The headline is one translation key per constant, for the same reason the
     * lock state and the interference band are: a mode reads as a word, not a shouted identifier.
     */
    private static Component pointDefenseLine(ScienceHudPresentation.PointDefenseRow row) {
        return Component.translatable(
                "voidcraft.pointdefense.line",
                Component.translatable(keyOf("voidcraft.pointdefense.headline", row.headline().name())),
                row.mounts(),
                row.auto(),
                row.manual(),
                row.off());
    }

    /**
     * Issue #158's Damage Control readout: which side took a hit and which system it struck. The
     * server sends this payload only to a seat holding {@code CommandDomain.DAMAGE_CONTROL} on the
     * struck ship — an unentitled seat's client never receives it, so there is nothing to gate here.
     * The system name is the type's raw namespace-free path, not a translation key: component types
     * are an open, ever-growing registry, not a closed enum a lang file could exhaustively cover.
     */
    private static Component hullImpactLine(HullImpactClientState.StationReadout readout) {
        Component region = Component.translatable(
                keyOf("voidcraft.shields.region", regionName(readout.regionOrdinal())));
        return Component.translatable(
                "voidcraft.damage.hull_impact", region, readout.systemPath());
    }

    /**
     * An out-of-range ordinal cannot happen in practice: the server only ever sends one of
     * {@link ShieldRegion}'s own ordinals. Rather than invent a fallback lang key naming an unknown
     * region for a state that should never occur, an out-of-range value silently falls back to the
     * first region — defensive, not diagnostic; a real disagreement would show as a wrong-but-valid
     * region, never as a crash or a raw string literal reaching this issue's translation-only screen.
     */
    private static String regionName(int ordinal) {
        ShieldRegion[] values = ShieldRegion.values();
        return ordinal >= 0 && ordinal < values.length ? values[ordinal].name() : values[0].name();
    }

    /**
     * One translation key per enum constant, so a point-defense headline or a shield region reads as
     * a word rather than as a shouted identifier. The interference band is worded by the plot's own
     * legend. Locks are drawn by {@link LockIndicator}, which reads a lock's
     * cause as a reason sentence; {@code LockLangKeysTest} walks every state, cause and band to
     * prove no key it can ask for is missing.
     */
    private static String keyOf(String prefix, String constant) {
        return prefix + "." + constant.toLowerCase(Locale.ROOT);
    }

    private static int permillePercent(int permille) {
        return permille / 10;
    }
}
