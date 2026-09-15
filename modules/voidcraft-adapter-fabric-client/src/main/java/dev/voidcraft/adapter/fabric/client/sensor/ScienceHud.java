package dev.voidcraft.adapter.fabric.client.sensor;

import dev.voidcraft.client.sensor.ScienceHudPresentation;
import dev.voidcraft.contract.sensor.ScienceProjection;
import java.util.List;
import java.util.Optional;
import net.fabricmc.fabric.api.client.rendering.v1.HudRenderCallback;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.network.chat.Component;

/**
 * The Science and Tactical corner readout: contact confidence, freshness, scan progress, every
 * disclosed fact, and uncertainty for every contact this player holds, plus their own designated
 * solution when they hold one.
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
        if (rows.isEmpty() && solution.isEmpty()) {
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

    private static int permillePercent(int permille) {
        return permille / 10;
    }
}
