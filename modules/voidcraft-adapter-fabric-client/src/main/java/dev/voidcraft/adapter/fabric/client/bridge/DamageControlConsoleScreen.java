package dev.voidcraft.adapter.fabric.client.bridge;

import dev.voidcraft.adapter.fabric.bridge.DamageControlConsoleMenu;
import dev.voidcraft.adapter.fabric.client.atmosphere.DecompressionClientState;
import dev.voidcraft.adapter.fabric.client.shield.ShieldImpactClientState;
import dev.voidcraft.client.atmosphere.DecompressionHudPresentation;
import dev.voidcraft.client.bridge.AccessibilityConfig;
import dev.voidcraft.client.bridge.AlertPalette;
import dev.voidcraft.client.bridge.ConsolePalette;
import dev.voidcraft.client.bridge.ConsoleSpacing;
import dev.voidcraft.client.bridge.ConsoleState;
import dev.voidcraft.client.bridge.ConsoleTypography;
import dev.voidcraft.contract.atmosphere.BulkheadProjection;
import dev.voidcraft.contract.atmosphere.DamageControlTaskProjection;
import dev.voidcraft.contract.atmosphere.DecompressionShipProjection;
import dev.voidcraft.contract.atmosphere.DecompressionSourceProjection;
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

    private final ConsoleAlertStrip alertStrip = new ConsoleAlertStrip();

    private static final int PANEL_BORDER = 0xFFFF8040;
    private static final int HEADING_COLOR = 0xFFFFCBA0;

    private static final int MAX_DISPLAY_TASKS = 10;
    private static final int MAX_DISPLAY_BREACHES = 4;
    private static final int MAX_DISPLAY_BULKHEADS = 4;

    private static final int HEADING_OFFSET = 8;
    private static final int TASKS_LABEL_OFFSET = HEADING_OFFSET + 22;
    private static final int TASKS_START_OFFSET = TASKS_LABEL_OFFSET + ConsoleSpacing.ROW_HEIGHT;
    private static final int TASKS_BLOCK_HEIGHT = MAX_DISPLAY_TASKS * ConsoleSpacing.ROW_HEIGHT;
    private static final int BREACHES_LABEL_OFFSET =
            TASKS_START_OFFSET + TASKS_BLOCK_HEIGHT + ConsoleSpacing.SECTION_GAP;
    private static final int BREACHES_START_OFFSET = BREACHES_LABEL_OFFSET + ConsoleSpacing.ROW_HEIGHT;
    private static final int BREACHES_BLOCK_HEIGHT = MAX_DISPLAY_BREACHES * ConsoleSpacing.ROW_HEIGHT;
    private static final int BULKHEADS_LABEL_OFFSET =
            BREACHES_START_OFFSET + BREACHES_BLOCK_HEIGHT + ConsoleSpacing.SECTION_GAP;
    private static final int BULKHEADS_START_OFFSET = BULKHEADS_LABEL_OFFSET + ConsoleSpacing.ROW_HEIGHT;
    private static final int BULKHEADS_BLOCK_HEIGHT = MAX_DISPLAY_BULKHEADS * ConsoleSpacing.ROW_HEIGHT;
    private static final int PANEL_HEIGHT =
            BULKHEADS_START_OFFSET + BULKHEADS_BLOCK_HEIGHT + ConsoleSpacing.PANEL_PADDING;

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

        ConsoleChrome.text(graphics, font, ConsoleTypography.LABEL,
                Component.translatable("voidcraft.damagecontrol.tasks"), left, topPos + TASKS_LABEL_OFFSET);

        List<DamageControlTaskProjection> tasks = damageControl.get().tasks();
        if (tasks.isEmpty()) {
            ConsoleChrome.text(graphics, font, ConsoleTypography.LABEL,
                    Component.translatable("voidcraft.damagecontrol.no_tasks"), left, topPos + TASKS_START_OFFSET);
        } else {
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

        // Issue #160's decompression readout: the same DAMAGE_CONTROL entitlement that gates the
        // task list above (checked by DecompressionEntitlements server-side) also gates this
        // ship's decompression channel, so an entitled Damage Control seat is exactly who this
        // section is drawn for. Read straight from DecompressionClientState rather than from the
        // bridge readout above: it is a separate wire channel with its own projector, not a field
        // of DamageControlStationProjection.
        Optional<DecompressionShipProjection> decompression = currentDecompression(aboard);
        renderBreaches(graphics, accessibility, decompression, left, topPos);
        renderBulkheads(graphics, accessibility, decompression, left, topPos);
    }

    private void renderBreaches(
            GuiGraphics graphics,
            AccessibilityConfig accessibility,
            Optional<DecompressionShipProjection> decompression,
            int left,
            int top) {
        ConsoleChrome.text(graphics, font, ConsoleTypography.LABEL,
                Component.translatable("voidcraft.damagecontrol.breaches"), left, top + BREACHES_LABEL_OFFSET);
        List<DecompressionSourceProjection> sources = decompression.map(DecompressionShipProjection::sources)
                .orElseGet(List::of);
        if (sources.isEmpty()) {
            ConsoleChrome.text(graphics, font, ConsoleTypography.LABEL,
                    Component.translatable("voidcraft.damagecontrol.no_breaches"), left, top + BREACHES_START_OFFSET);
            return;
        }
        int shown = Math.min(sources.size(), MAX_DISPLAY_BREACHES);
        for (int i = 0; i < shown; i++) {
            int y = top + BREACHES_START_OFFSET + i * ConsoleSpacing.ROW_HEIGHT;
            boolean lastTruncated = i == MAX_DISPLAY_BREACHES - 1 && sources.size() > MAX_DISPLAY_BREACHES;
            Component line = lastTruncated
                    ? Component.translatable(
                            "voidcraft.console.more_rows", sources.size() - (MAX_DISPLAY_BREACHES - 1))
                    : breachLine(sources.get(i));
            int level = lastTruncated ? 0 : DecompressionHudPresentation.alertLevelOrdinal(sources.get(i).severity());
            ConsoleChrome.text(graphics, font, ConsoleTypography.LABEL, line, left, y,
                    lastTruncated ? ConsolePalette.textArgb(ConsoleTypography.LABEL)
                            : AlertPalette.levelArgb(level, accessibility));
        }
    }

    private void renderBulkheads(
            GuiGraphics graphics,
            AccessibilityConfig accessibility,
            Optional<DecompressionShipProjection> decompression,
            int left,
            int top) {
        ConsoleChrome.text(graphics, font, ConsoleTypography.LABEL,
                Component.translatable("voidcraft.damagecontrol.bulkheads"), left, top + BULKHEADS_LABEL_OFFSET);
        List<BulkheadProjection> bulkheads = decompression.map(DecompressionShipProjection::bulkheads)
                .orElseGet(List::of);
        if (bulkheads.isEmpty()) {
            ConsoleChrome.text(graphics, font, ConsoleTypography.LABEL,
                    Component.translatable("voidcraft.damagecontrol.no_bulkheads"), left, top + BULKHEADS_START_OFFSET);
            return;
        }
        int shown = Math.min(bulkheads.size(), MAX_DISPLAY_BULKHEADS);
        for (int i = 0; i < shown; i++) {
            int y = top + BULKHEADS_START_OFFSET + i * ConsoleSpacing.ROW_HEIGHT;
            boolean lastTruncated = i == MAX_DISPLAY_BULKHEADS - 1 && bulkheads.size() > MAX_DISPLAY_BULKHEADS;
            Component line = lastTruncated
                    ? Component.translatable(
                            "voidcraft.console.more_rows", bulkheads.size() - (MAX_DISPLAY_BULKHEADS - 1))
                    : bulkheadLine(bulkheads.get(i));
            int level = lastTruncated
                    ? 0
                    : DecompressionHudPresentation.bulkheadAlertOrdinal(
                            bulkheads.get(i).open(), bulkheads.get(i).outcome());
            ConsoleChrome.text(graphics, font, ConsoleTypography.LABEL, line, left, y,
                    lastTruncated ? ConsolePalette.textArgb(ConsoleTypography.LABEL)
                            : AlertPalette.levelArgb(level, accessibility));
        }
    }

    private static Component taskLine(DamageControlTaskProjection task) {
        int severityPercent = (int) Math.round(task.severity() * 100.0);
        return Component.translatable("voidcraft.damagecontrol.task_line",
                task.kind(), task.cellX(), task.cellY(), task.cellZ(), severityPercent);
    }

    private static Component breachLine(DecompressionSourceProjection source) {
        int severityPercent = (int) Math.round(source.severity() * 100.0);
        return Component.translatable("voidcraft.damagecontrol.breach_line",
                source.kind(), source.cellX(), source.cellY(), source.cellZ(), severityPercent);
    }

    private static Component bulkheadLine(BulkheadProjection bulkhead) {
        Component state = Component.translatable(bulkhead.open()
                ? "voidcraft.damagecontrol.bulkhead_open_state"
                : "voidcraft.damagecontrol.bulkhead_closed_state");
        return Component.translatable("voidcraft.damagecontrol.bulkhead_line",
                bulkhead.cellX(), bulkhead.cellY(), bulkhead.cellZ(), state, bulkhead.outcome());
    }

    private static Optional<DecompressionShipProjection> currentDecompression(Optional<Long> aboard) {
        return aboard.flatMap(DecompressionClientState::state)
                .filter(DecompressionShipProjection::available);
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
