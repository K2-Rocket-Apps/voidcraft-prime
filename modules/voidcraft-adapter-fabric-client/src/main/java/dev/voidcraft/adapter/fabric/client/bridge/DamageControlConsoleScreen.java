package dev.voidcraft.adapter.fabric.client.bridge;

import dev.voidcraft.adapter.fabric.bridge.DamageControlConsoleMenu;
import dev.voidcraft.adapter.vs.client.shield.VsClientShipTransforms;
import dev.voidcraft.client.bridge.AccessibilityConfig;
import dev.voidcraft.client.bridge.ConsolePalette;
import dev.voidcraft.client.bridge.ConsoleSpacing;
import dev.voidcraft.client.bridge.ConsoleState;
import dev.voidcraft.client.bridge.ConsoleTypography;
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
 * repair task this ship currently has.
 *
 * <p>Read-only. Per {@link DamageControlStationProjection}'s own javadoc, repair and
 * hazard-suppression work happens through direct physical tool interaction with the damaged block,
 * not a station command, so — matching {@link DamageControlConsoleMenu}'s own javadoc — this screen
 * carries no command buttons at all; it only shows what {@code voidcraft:bridge_readout} says is
 * still open.
 */
public final class DamageControlConsoleScreen extends AbstractContainerScreen<DamageControlConsoleMenu> {

    private static final int PANEL_BORDER = 0xFFFF8040;
    private static final int HEADING_COLOR = 0xFFFFCBA0;

    private static final int MAX_DISPLAY_TASKS = 10;

    private static final int HEADING_OFFSET = 8;
    private static final int TASKS_LABEL_OFFSET = HEADING_OFFSET + 22;
    private static final int TASKS_START_OFFSET = TASKS_LABEL_OFFSET + ConsoleSpacing.ROW_HEIGHT;
    private static final int PANEL_HEIGHT = TASKS_START_OFFSET
            + MAX_DISPLAY_TASKS * ConsoleSpacing.ROW_HEIGHT + ConsoleSpacing.PANEL_PADDING;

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
        Optional<BridgeReadoutProjection> readout = currentReadout();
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

        ConsoleChrome.text(graphics, font, ConsoleTypography.LABEL,
                Component.translatable("voidcraft.damagecontrol.tasks"), left, topPos + TASKS_LABEL_OFFSET);

        List<DamageControlTaskProjection> tasks = damageControl.get().tasks();
        if (tasks.isEmpty()) {
            ConsoleChrome.text(graphics, font, ConsoleTypography.LABEL,
                    Component.translatable("voidcraft.damagecontrol.no_tasks"), left, topPos + TASKS_START_OFFSET);
            return;
        }

        int shown = Math.min(tasks.size(), MAX_DISPLAY_TASKS);
        for (int i = 0; i < shown; i++) {
            int y = topPos + TASKS_START_OFFSET + i * ConsoleSpacing.ROW_HEIGHT;
            boolean lastTruncated = i == MAX_DISPLAY_TASKS - 1 && tasks.size() > MAX_DISPLAY_TASKS;
            Component line = lastTruncated
                    ? Component.translatable(
                            "voidcraft.console.more_rows", tasks.size() - (MAX_DISPLAY_TASKS - 1))
                    : taskLine(tasks.get(i));
            ConsoleChrome.text(graphics, font, ConsoleTypography.LABEL, line, left, y);
        }
    }

    private static Component taskLine(DamageControlTaskProjection task) {
        int severityPercent = (int) Math.round(task.severity() * 100.0);
        return Component.translatable("voidcraft.damagecontrol.task_line",
                task.kind(), task.cellX(), task.cellY(), task.cellZ(), severityPercent);
    }

    private Optional<BridgeReadoutProjection> currentReadout() {
        if (minecraft == null || minecraft.player == null) {
            return Optional.empty();
        }
        return VsClientShipTransforms.shipCarrying(minecraft.player)
                .flatMap(BridgeReadoutClientState::readout)
                .filter(BridgeReadoutProjection::available);
    }

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        renderBackground(graphics);
        super.render(graphics, mouseX, mouseY, partialTick);
    }
}
