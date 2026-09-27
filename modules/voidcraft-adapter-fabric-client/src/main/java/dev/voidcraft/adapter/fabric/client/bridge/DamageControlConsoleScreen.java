package dev.voidcraft.adapter.fabric.client.bridge;

import dev.voidcraft.adapter.fabric.bridge.DamageControlConsoleMenu;
import dev.voidcraft.adapter.fabric.client.shield.ShieldImpactClientState;
import dev.voidcraft.client.bridge.AccessibilityConfig;
import dev.voidcraft.client.bridge.ConsolePalette;
import dev.voidcraft.client.bridge.ConsoleSpacing;
import dev.voidcraft.client.bridge.ConsoleState;
import dev.voidcraft.client.bridge.ConsoleTypography;
import dev.voidcraft.client.bridge.DamageControlPresentation;
import dev.voidcraft.contract.atmosphere.DamageControlTaskProjection;
import dev.voidcraft.contract.bridge.BridgeReadoutProjection;
import dev.voidcraft.contract.bridge.DamageControlStationProjection;
import java.util.List;
import java.util.Optional;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.player.Inventory;

/**
 * A dark, glowing-hazard-orange sci-fi console screen for Damage Control: every open hazard and
 * repair task this ship currently has, every hull breach it still carries, the doors decompression
 * last decided about, and the intact equipment that is dark only because of damage elsewhere.
 *
 * <p>Read-only. Per {@link DamageControlStationProjection}'s own javadoc, repair and
 * hazard-suppression work happens through direct physical tool interaction with the damaged block,
 * not a station command, so — matching {@link DamageControlConsoleMenu}'s own javadoc — this screen
 * carries no command buttons at all; it only shows what {@code voidcraft:bridge_readout} says is
 * still open.
 *
 * <p>ADR-0068: every section reads the one Damage Control projection. The breach list used to be
 * the decompression channel's pressure sources this tick, so a fully vented room — still open to
 * space — read as having no active breaches; it is now the durable breach cells, each marked venting or open.
 */
public final class DamageControlConsoleScreen extends AbstractContainerScreen<DamageControlConsoleMenu> {

    private final ConsoleAlertStrip alertStrip = new ConsoleAlertStrip();

    private static final int PANEL_BORDER = 0xFFFF8040;
    private static final int HEADING_COLOR = 0xFFFFCBA0;

    private static final int ROW = ConsoleSpacing.COMPACT_ROW_HEIGHT;
    private static final int GAP = 8;
    private static final int MAX_DISPLAY_TASKS = 8;
    private static final int MAX_DISPLAY_BREACHES = 3;
    private static final int MAX_DISPLAY_BULKHEADS = 3;
    private static final int MAX_DISPLAY_UNPOWERED = 3;

    private static final int HEADING_OFFSET = 8;
    private static final int TASKS_LABEL_OFFSET = HEADING_OFFSET + 20;
    private static final int TASKS_START_OFFSET = TASKS_LABEL_OFFSET + ROW;
    private static final int BREACHES_LABEL_OFFSET = TASKS_START_OFFSET + MAX_DISPLAY_TASKS * ROW + GAP;
    private static final int BREACHES_START_OFFSET = BREACHES_LABEL_OFFSET + ROW;
    private static final int BULKHEADS_LABEL_OFFSET = BREACHES_START_OFFSET + MAX_DISPLAY_BREACHES * ROW + GAP;
    private static final int BULKHEADS_START_OFFSET = BULKHEADS_LABEL_OFFSET + ROW;
    private static final int UNPOWERED_LABEL_OFFSET = BULKHEADS_START_OFFSET + MAX_DISPLAY_BULKHEADS * ROW + GAP;
    private static final int UNPOWERED_START_OFFSET = UNPOWERED_LABEL_OFFSET + ROW;
    private static final int PANEL_HEIGHT =
            UNPOWERED_START_OFFSET + MAX_DISPLAY_UNPOWERED * ROW + ConsoleSpacing.PANEL_PADDING;

    /**
     * @param menu the synced menu
     * @param inventory the viewing player's inventory
     * @param title the screen title
     */
    public DamageControlConsoleScreen(DamageControlConsoleMenu menu, Inventory inventory, Component title) {
        super(menu, inventory, Component.translatable("screen.voidcraft.damage_control_console.title"));
        this.imageWidth = 280;
        this.imageHeight = PANEL_HEIGHT;
        this.inventoryLabelY = Integer.MIN_VALUE;
        this.titleLabelY = Integer.MIN_VALUE;
    }

    @Override
    protected void renderBg(GuiGraphics graphics, float partialTick, int mouseX, int mouseY) {
        AccessibilityConfig accessibility = AccessibilityHolder.get();
        Optional<Long> aboard = minecraft == null
                ? Optional.empty()
                : ShieldImpactClientState.aboard(minecraft.player);
        Optional<BridgeReadoutProjection> readout = currentReadout(aboard);
        int shipAlertForBorder = readout.map(r -> r.alerts().shipLevel().ordinal()).orElse(0);

        ConsoleChrome.panel(graphics, leftPos, topPos, imageWidth, imageHeight, PANEL_BORDER, shipAlertForBorder);

        int left = leftPos + ConsoleSpacing.PANEL_PADDING;
        int top = topPos + HEADING_OFFSET;
        ConsoleChrome.text(graphics, font, ConsoleTypography.HEADING, title, left, top, HEADING_COLOR);

        Optional<DamageControlStationProjection> damageControl = readout
                .map(BridgeReadoutProjection::damageControl)
                .filter(DamageControlStationProjection::present);
        if (damageControl.isEmpty()) {
            ConsoleChrome.text(graphics, font, ConsoleTypography.VALUE,
                    Component.translatable("voidcraft.viewport.no_signal"), left, top + 20,
                    ConsolePalette.stateArgb(ConsoleState.DISABLED, accessibility));
            return;
        }
        DamageControlStationProjection projection = damageControl.get();

        ConsoleChrome.text(graphics, font, ConsoleTypography.LABEL,
                Component.translatable("voidcraft.damagecontrol.tasks"), left, topPos + TASKS_LABEL_OFFSET);
        List<DamageControlTaskProjection> tasks = projection.tasks();
        int totalTasks = tasks.size() + projection.omittedTasks();
        if (totalTasks == 0) {
            ConsoleChrome.text(graphics, font, ConsoleTypography.LABEL,
                    Component.translatable("voidcraft.damagecontrol.no_tasks"), left, topPos + TASKS_START_OFFSET);
        } else {
            boolean truncated = totalTasks > MAX_DISPLAY_TASKS || tasks.size() < totalTasks;
            int listed = truncated ? Math.min(tasks.size(), MAX_DISPLAY_TASKS - 1) : tasks.size();
            for (int i = 0; i < listed; i++) {
                ConsoleChrome.text(graphics, font, ConsoleTypography.LABEL, fitted(taskLine(tasks.get(i))), left,
                        topPos + TASKS_START_OFFSET + i * ROW);
            }
            if (truncated) {
                ConsoleChrome.text(graphics, font, ConsoleTypography.LABEL,
                        Component.translatable("voidcraft.console.more_rows", totalTasks - listed), left,
                        topPos + TASKS_START_OFFSET + listed * ROW);
            }
        }

        section(graphics, accessibility, "voidcraft.damagecontrol.hull_breaches",
                DamageControlPresentation.breaches(projection, MAX_DISPLAY_BREACHES), left,
                BREACHES_LABEL_OFFSET, BREACHES_START_OFFSET);
        section(graphics, accessibility, "voidcraft.damagecontrol.bulkheads",
                DamageControlPresentation.bulkheads(projection, MAX_DISPLAY_BULKHEADS), left,
                BULKHEADS_LABEL_OFFSET, BULKHEADS_START_OFFSET);
        section(graphics, accessibility, "voidcraft.damagecontrol.unpowered",
                DamageControlPresentation.unpowered(projection, MAX_DISPLAY_UNPOWERED), left,
                UNPOWERED_LABEL_OFFSET, UNPOWERED_START_OFFSET);
    }

    private void section(GuiGraphics graphics, AccessibilityConfig accessibility, String titleKey,
            List<DamageControlPresentation.Line> lines, int left, int labelOffset, int startOffset) {
        ConsoleChrome.text(graphics, font, ConsoleTypography.LABEL, fitted(Component.translatable(titleKey)), left,
                topPos + labelOffset);
        for (int i = 0; i < lines.size(); i++) {
            DamageControlPresentation.Line line = lines.get(i);
            ConsoleChrome.text(graphics, font, ConsoleTypography.LABEL,
                    fitted(TacticalConsolePanel.componentOf(line.text())),
                    left, topPos + startOffset + i * ROW,
                    line.state() == ConsoleState.NORMAL
                            ? ConsolePalette.textArgb(ConsoleTypography.LABEL)
                            : ConsolePalette.stateArgb(line.state(), accessibility));
        }
    }

    /** A line cut to the panel's inner width with the client's own font, so nothing runs off its edge. */
    private Component fitted(Component line) {
        return ConsoleChrome.fit(font, line, imageWidth - 2 * ConsoleSpacing.PANEL_PADDING);
    }

    private static Component taskLine(DamageControlTaskProjection task) {
        int severityPercent = (int) Math.round(task.severity() * 100.0);
        // The server sends the task's offset from this seat's console; it is worded along the ship's axes.
        return Component.translatable("voidcraft.damagecontrol.task_line", task.kind(),
                TacticalConsolePanel.componentOf(
                        DamageControlPresentation.position(task.cellX(), task.cellY(), task.cellZ())),
                severityPercent);
    }

    private static Optional<BridgeReadoutProjection> currentReadout(Optional<Long> aboard) {
        return aboard.flatMap(BridgeReadoutClientState::readout)
                .filter(BridgeReadoutProjection::available);
    }

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        renderBackground(graphics);
        super.render(graphics, mouseX, mouseY, partialTick);
        alertStrip.draw(graphics, minecraft, leftPos, topPos, imageWidth, imageHeight);
    }
}
