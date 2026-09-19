package dev.voidcraft.adapter.fabric.client.sensor;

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
 * split between decoding and presentation.
 */
public final class ScienceHud {

    private static final int LINE_COLOR = 0xFFE0E0E0;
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
        List<ScienceHudPresentation.LockRow> locks =
                ScienceHudPresentation.lockRowsOf(report.get());
        Optional<InterferenceBand> interference =
                ScienceHudPresentation.interferenceRowOf(report.get());
        Optional<ScienceHudPresentation.PointDefenseRow> pointDefense =
                ScienceHudPresentation.pointDefenseRowOf(report.get());
        if (rows.isEmpty() && solution.isEmpty() && locks.isEmpty() && interference.isEmpty()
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
        for (ScienceHudPresentation.LockRow lock : locks) {
            graphics.drawString(client.font, lockLine(lock), x, y, LINE_COLOR, true);
            y += LINE_HEIGHT;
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

    private static Component lockLine(ScienceHudPresentation.LockRow row) {
        return Component.translatable(
                "voidcraft.lock.line",
                row.contact().value(),
                Component.translatable(keyOf("voidcraft.lock.state", row.state().name())),
                row.cause().name(),
                permillePercent(row.qualityPermille()),
                permillePercent(row.progressPermille()),
                Component.translatable(keyOf("voidcraft.ewar.band", row.interference().name())));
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
     * One translation key per enum constant, so a band or a lock state reads as a word rather than
     * as a shouted identifier. The lock cause is deliberately not translated the same way: it is
     * much the widest of these enumerations, and a key that went missing would render as the key
     * itself rather than as the fact, which on the one line that explains why a lock failed is
     * worse than the raw constant name.
     */
    private static String keyOf(String prefix, String constant) {
        return prefix + "." + constant.toLowerCase(Locale.ROOT);
    }

    private static int permillePercent(int permille) {
        return permille / 10;
    }
}
