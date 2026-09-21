package dev.voidcraft.adapter.fabric.client.sensor;

import dev.voidcraft.adapter.fabric.client.bridge.AccessibilityHolder;
import dev.voidcraft.client.bridge.AccessibilityConfig;
import dev.voidcraft.client.bridge.ConsolePalette;
import dev.voidcraft.client.lock.LockTracker;
import dev.voidcraft.client.sensor.ScienceHudPresentation;
import dev.voidcraft.contract.sensor.ScienceProjection;
import dev.voidcraft.model.ewar.InterferenceBand;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import net.fabricmc.fabric.api.client.rendering.v1.HudRenderCallback;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.network.chat.Component;

/**
 * The Science and Tactical corner readout: contact confidence, freshness, scan progress, every
 * disclosed fact, and uncertainty for every contact this player holds, plus their own designated
 * solution when they hold one, their own locks, their own suite's interference band when it has
 * anything to say, and — for a seat that may command it — how their own hull's point-defense array
 * is set.
 *
 * <p>Every value drawn here is one this player's own client already received in {@link
 * ScienceClientState} — nothing is computed, only formatted, matching {@code ShieldImpactHud}'s own
 * split between decoding and presentation. Locks are drawn by {@link LockIndicator}, the one lock
 * component, which the Tactical console calls the same way.
 *
 * <p>Its one colour comes from Issue #148's shared {@link ConsolePalette} rather than a private
 * constant, so a plain HUD readout line reads the same white as a bridge console's own high-value
 * text instead of the two ever drifting apart by hand.
 */
public final class ScienceHud {

    private static final int LINE_COLOR = ConsolePalette.TEXT_PRIMARY;
    private static final int LINE_HEIGHT = 10;

    private ScienceHud() {
    }

    /** Registers the HUD overlay. Called once at client start. */
    public static void registerAll() {
        HudRenderCallback.EVENT.register(ScienceHud::render);
    }

    private static void render(GuiGraphics graphics, float tickDelta) {
        Minecraft client = Minecraft.getInstance();
        if (client.player == null || client.options.hideGui) {
            return;
        }
        Optional<ScienceProjection> report = ScienceClientState.current();
        if (report.isEmpty()) {
            return;
        }
        List<ScienceHudPresentation.ContactRow> rows = ScienceHudPresentation.rowsOf(report.get());
        Optional<ScienceHudPresentation.SolutionRow> solution =
                ScienceHudPresentation.solutionRowOf(report.get());
        LockTracker locks = ScienceClientState.locks();
        Optional<InterferenceBand> interference =
                ScienceHudPresentation.interferenceRowOf(report.get());
        Optional<ScienceHudPresentation.PointDefenseRow> pointDefense =
                ScienceHudPresentation.pointDefenseRowOf(report.get());
        if (rows.isEmpty() && solution.isEmpty() && locks.size() == 0 && interference.isEmpty()
                && pointDefense.isEmpty()) {
            return;
        }
        int x = 6;
        int y = 6;
        for (ScienceHudPresentation.ContactRow row : rows) {
            graphics.drawString(client.font, contactLine(row), x, y, LINE_COLOR, true);
            y += LINE_HEIGHT;
        }
        if (solution.isPresent()) {
            graphics.drawString(client.font, solutionLine(solution.get()), x, y, LINE_COLOR, true);
            y += LINE_HEIGHT;
        }
        AccessibilityConfig accessibility = AccessibilityHolder.get();
        for (int i = 0; i < locks.size(); i++) {
            y += LockIndicator.render(
                    graphics, client.font, x, y, locks.track(i), ScienceClientState.tick(), accessibility);
        }
        if (interference.isPresent()) {
            graphics.drawString(
                    client.font, interferenceLine(interference.get()), x, y, LINE_COLOR, true);
            y += LINE_HEIGHT;
        }
        if (pointDefense.isPresent()) {
            graphics.drawString(
                    client.font, pointDefenseLine(pointDefense.get()), x, y, LINE_COLOR, true);
        }
    }

    private static Component contactLine(ScienceHudPresentation.ContactRow row) {
        return Component.translatable(
                "voidcraft.science.contact",
                row.token().value(),
                permillePercent(row.confidencePermille()),
                row.ageTicks(),
                row.tier().name(),
                row.deepestReachable().name(),
                permillePercent(row.progressPermille()),
                row.uncertaintyBand() + 1,
                row.uncertaintyBandCount(),
                String.join(", ", row.facts()));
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

    private static Component interferenceLine(InterferenceBand band) {
        return Component.translatable(
                "voidcraft.ewar.interference",
                Component.translatable(keyOf("voidcraft.ewar.band", band.name())));
    }

    /**
     * One translation key per enum constant, so an interference band reads as a word rather than
     * as a shouted identifier. Locks are drawn by {@link LockIndicator}, which reads a lock's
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
