package dev.voidcraft.adapter.fabric.client.bridge;

import dev.voidcraft.adapter.fabric.bridge.BridgeStationBlockEntity;
import dev.voidcraft.adapter.fabric.bridge.HelmConsoleMenu;
import dev.voidcraft.adapter.fabric.bridge.HelmManeuvers;
import dev.voidcraft.client.bridge.AccessibilityConfig;
import dev.voidcraft.client.bridge.AlertPalette;
import dev.voidcraft.client.bridge.ConsolePalette;
import dev.voidcraft.client.bridge.ConsoleSpacing;
import dev.voidcraft.client.bridge.ConsoleState;
import dev.voidcraft.client.bridge.ConsoleTypography;
import java.util.Locale;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.player.Inventory;

/**
 * A dark, glowing-cyan sci-fi console screen for Helm: motion, control authority, saturation,
 * degraded actuators, and the discrete maneuver command surface. See
 * {@link EngineeringConsoleScreen} for the shared vanilla sync/command mechanism this mirrors, and
 * for Issue #148's one console visual language ({@link ConsoleChrome}, {@link ConsolePalette})
 * both screens now draw through instead of screen-private constants.
 */
public final class HelmConsoleScreen extends AbstractContainerScreen<HelmConsoleMenu> {

    private static final int PANEL_BORDER = 0xFF40C8FF;
    private static final int HEADING_COLOR = 0xFF90E0FF;

    // Order matches dev.voidcraft.model.helm.HelmStatus exactly; HELM_IDX_STATUS is that enum's
    // raw ordinal (see BridgeStatusSourceImpl), so this array must track it value-for-value.
    // Index 4 (SATURATED) reuses voidcraft.helm.saturated rather than a duplicate key with the
    // same English text.
    private static final String[] HELM_STATUS_KEYS = {
        "voidcraft.helm.status.idle",
        "voidcraft.helm.status.under_control",
        "voidcraft.helm.status.e_stop",
        "voidcraft.helm.status.achieved",
        "voidcraft.helm.saturated",
        "voidcraft.helm.status.infeasible",
        "voidcraft.helm.status.power_starved",
        "voidcraft.helm.status.allocator_failed",
        "voidcraft.helm.status.disconnected",
        "voidcraft.helm.status.unloaded",
    };
    private static final String[] ALERT_KEYS = {
        "voidcraft.alert.nominal", "voidcraft.alert.caution", "voidcraft.alert.warning", "voidcraft.alert.critical",
    };

    /**
     * @param menu the synced menu
     * @param inventory the viewing player's inventory
     * @param title the screen title
     */
    public HelmConsoleScreen(HelmConsoleMenu menu, Inventory inventory, Component title) {
        super(menu, inventory, Component.translatable("screen.voidcraft.helm_console.title"));
        this.imageWidth = 216;
        this.imageHeight = 196;
        this.inventoryLabelY = Integer.MIN_VALUE;
        this.titleLabelY = Integer.MIN_VALUE;
    }

    @Override
    protected void init() {
        super.init();
        int left = leftPos;
        int top = topPos + 118;
        // The label and the button id come from HelmManeuvers, so a key cannot say one
        // thing and send another: the same constants are what forButton reads, and
        // HelmManeuversTest pins each to the intent it promises. Only the layout is here.
        maneuver(left + 78, top, HelmManeuvers.FORWARD);
        maneuver(left + 78, top + 22, HelmManeuvers.BACK);
        maneuver(left + 10, top, HelmManeuvers.PORT);
        maneuver(left + 146, top, HelmManeuvers.STARBOARD);
        maneuver(left + 10, top + 22, HelmManeuvers.YAW_LEFT);
        maneuver(left + 146, top + 22, HelmManeuvers.YAW_RIGHT);
        maneuver(left + 10, top + 44, HelmManeuvers.UP);
        maneuver(left + 78, top + 44, HelmManeuvers.ALL_STOP);
        maneuver(left + 146, top + 44, HelmManeuvers.DOWN);
        addRenderableWidget(Button.builder(
                Component.translatable(HelmManeuvers.EMERGENCY_STOP.translationKey()), b -> {
                    if (minecraft != null && minecraft.gameMode != null) {
                        minecraft.gameMode.handleInventoryButtonClick(
                                menu.containerId, HelmManeuvers.EMERGENCY_STOP.buttonId());
                    }
                }).bounds(left + 10, top + 66, 196, 20).build());
    }

    private void maneuver(int x, int y, HelmManeuvers.Key key) {
        addRenderableWidget(Button.builder(Component.translatable(key.translationKey()), b -> {
            if (minecraft != null && minecraft.gameMode != null) {
                minecraft.gameMode.handleInventoryButtonClick(menu.containerId, key.buttonId());
            }
        }).bounds(x, y, 60, 20).build());
    }

    @Override
    protected void renderBg(GuiGraphics graphics, float partialTick, int mouseX, int mouseY) {
        AccessibilityConfig accessibility = AccessibilityHolder.get();
        boolean present = menu.status(BridgeStationBlockEntity.IDX_PRESENT) != 0;
        int shipAlertForBorder = present ? menu.status(BridgeStationBlockEntity.HELM_IDX_SHIP_ALERT) : 0;

        ConsoleChrome.panel(graphics, leftPos, topPos, imageWidth, imageHeight, PANEL_BORDER, shipAlertForBorder);

        int left = leftPos + ConsoleSpacing.PANEL_PADDING;
        int top = topPos + 8;
        ConsoleChrome.text(graphics, font, ConsoleTypography.HEADING, title, left, top, HEADING_COLOR);

        if (!present) {
            ConsoleChrome.text(graphics, font, ConsoleTypography.VALUE,
                    Component.translatable("voidcraft.viewport.no_signal"), left, top + 20,
                    ConsolePalette.stateArgb(ConsoleState.DISABLED, accessibility));
            return;
        }

        boolean tokenHeld = menu.status(BridgeStationBlockEntity.HELM_IDX_TOKEN_HELD) != 0;
        int status = menu.status(BridgeStationBlockEntity.HELM_IDX_STATUS);
        boolean saturated = menu.status(BridgeStationBlockEntity.HELM_IDX_SATURATED) != 0;
        int feasible = menu.status(BridgeStationBlockEntity.HELM_IDX_FEASIBLE);
        int excluded = menu.status(BridgeStationBlockEntity.HELM_IDX_EXCLUDED);
        double velX = menu.status(BridgeStationBlockEntity.HELM_IDX_VEL_X) / 100.0;
        double velY = menu.status(BridgeStationBlockEntity.HELM_IDX_VEL_Y) / 100.0;
        double velZ = menu.status(BridgeStationBlockEntity.HELM_IDX_VEL_Z) / 100.0;
        double speed = Math.sqrt(velX * velX + velY * velY + velZ * velZ);
        int degraded = menu.status(BridgeStationBlockEntity.HELM_IDX_DEGRADED_COUNT);
        int shipAlert = menu.status(BridgeStationBlockEntity.HELM_IDX_SHIP_ALERT);

        int y = top + 22;
        ConsoleChrome.text(graphics, font, ConsoleTypography.VALUE, controlLine(tokenHeld, status), left, y);
        y += ConsoleSpacing.ROW_HEIGHT;
        ConsoleChrome.text(graphics, font, ConsoleTypography.LABEL, velocityLine(speed, velX, velY, velZ), left, y);
        y += ConsoleSpacing.ROW_HEIGHT;

        int actuatorsColor = saturated
                ? ConsolePalette.stateArgb(ConsoleState.WARNING, accessibility)
                : ConsolePalette.textArgb(ConsoleTypography.LABEL);
        ConsoleChrome.text(graphics, font, ConsoleTypography.LABEL,
                actuatorsLine(feasible, excluded, saturated), left, y, actuatorsColor);
        y += ConsoleSpacing.ROW_HEIGHT;

        int degradedColor = degraded > 0
                ? ConsolePalette.stateArgb(ConsoleState.WARNING, accessibility)
                : ConsolePalette.textArgb(ConsoleTypography.LABEL);
        ConsoleChrome.text(graphics, font, ConsoleTypography.LABEL, degradedLine(degraded), left, y, degradedColor);
        y += ConsoleSpacing.ROW_HEIGHT;

        ConsoleChrome.text(graphics, font, ConsoleTypography.LABEL, shipConditionLine(shipAlert), left, y,
                AlertPalette.levelArgb(shipAlert, accessibility));
    }

    private static Component controlLine(boolean tokenHeld, int status) {
        Component control = Component.translatable("voidcraft.console.label_value",
                Component.translatable("voidcraft.helm.token"),
                Component.translatable(tokenHeld ? "voidcraft.helm.token.held" : "voidcraft.helm.token.free"));
        Component statusValue = Component.translatable(HELM_STATUS_KEYS[Math.min(status, HELM_STATUS_KEYS.length - 1)]);
        Component statusLine = Component.translatable("voidcraft.console.label_value",
                Component.translatable("voidcraft.helm.status"), statusValue);
        return control.copy().append("  ").append(statusLine);
    }

    private static Component velocityLine(double speed, double velX, double velY, double velZ) {
        Component value = Component.translatable("voidcraft.helm.velocity_line",
                format(speed), format(velX), format(velY), format(velZ));
        return Component.translatable("voidcraft.console.label_value_plain",
                Component.translatable("voidcraft.helm.velocity"), value);
    }

    private static Component actuatorsLine(int feasible, int excluded, boolean saturated) {
        Component value = Component.translatable("voidcraft.helm.actuators_line", feasible, excluded);
        Component line = Component.translatable("voidcraft.console.label_value",
                Component.translatable("voidcraft.helm.actuators"), value);
        return saturated ? line.copy().append("  ").append(Component.translatable("voidcraft.helm.saturated")) : line;
    }

    private static Component degradedLine(int degraded) {
        return Component.translatable("voidcraft.console.label_value",
                Component.translatable("voidcraft.helm.degraded"), degraded);
    }

    private static Component shipConditionLine(int shipAlert) {
        Component value = Component.translatable(ALERT_KEYS[Math.min(shipAlert, ALERT_KEYS.length - 1)]);
        return Component.translatable("voidcraft.console.label_value",
                Component.translatable("voidcraft.bridge.ship_condition"), value);
    }

    private static String format(double value) {
        return String.format(Locale.ROOT, "%.1f", value);
    }

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        renderBackground(graphics);
        super.render(graphics, mouseX, mouseY, partialTick);
    }
}
