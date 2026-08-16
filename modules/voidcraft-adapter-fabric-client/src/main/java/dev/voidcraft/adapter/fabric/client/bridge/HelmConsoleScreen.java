package dev.voidcraft.adapter.fabric.client.bridge;

import dev.voidcraft.adapter.fabric.bridge.BridgeStationBlockEntity;
import dev.voidcraft.adapter.fabric.bridge.HelmConsoleMenu;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.player.Inventory;

/**
 * A dark, glowing-cyan sci-fi console screen for Helm: motion, control authority, saturation,
 * degraded actuators, and the discrete maneuver command surface. See
 * {@link EngineeringConsoleScreen} for the shared vanilla sync/command mechanism this mirrors.
 */
public final class HelmConsoleScreen extends AbstractContainerScreen<HelmConsoleMenu> {

    private static final int PANEL_BG = 0xE60E1420;
    private static final int PANEL_BORDER = 0xFF40C8FF;
    private static final int TEXT_PRIMARY = 0xFFE8F4FF;
    private static final int TEXT_DIM = 0xFFA8C0D0;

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
        maneuver(left + 78, top, "voidcraft.helm.forward", 0);
        maneuver(left + 78, top + 22, "voidcraft.helm.back", 1);
        maneuver(left + 10, top, "voidcraft.helm.port", 4);
        maneuver(left + 146, top, "voidcraft.helm.starboard", 5);
        maneuver(left + 10, top + 22, "voidcraft.helm.yaw_left", 6);
        maneuver(left + 146, top + 22, "voidcraft.helm.yaw_right", 7);
        maneuver(left + 10, top + 44, "voidcraft.helm.up", 2);
        maneuver(left + 78, top + 44, "voidcraft.helm.all_stop", 8);
        maneuver(left + 146, top + 44, "voidcraft.helm.down", 3);
        addRenderableWidget(Button.builder(Component.translatable("voidcraft.helm.emergency_stop"), b -> {
            if (minecraft != null && minecraft.gameMode != null) {
                minecraft.gameMode.handleInventoryButtonClick(
                        menu.containerId, BridgeStationBlockEntity.BUTTON_HELM_EMERGENCY_STOP);
            }
        }).bounds(left + 10, top + 66, 196, 20).build());
    }

    private void maneuver(int x, int y, String translationKey, int offset) {
        int buttonId = BridgeStationBlockEntity.BUTTON_HELM_MANEUVER_BASE + offset;
        addRenderableWidget(Button.builder(Component.translatable(translationKey), b -> {
            if (minecraft != null && minecraft.gameMode != null) {
                minecraft.gameMode.handleInventoryButtonClick(menu.containerId, buttonId);
            }
        }).bounds(x, y, 60, 20).build());
    }

    @Override
    protected void renderBg(GuiGraphics graphics, float partialTick, int mouseX, int mouseY) {
        boolean present = menu.status(BridgeStationBlockEntity.IDX_PRESENT) != 0;
        int shipAlertForBorder = present ? menu.status(BridgeStationBlockEntity.HELM_IDX_SHIP_ALERT) : 0;
        int border = BridgeAccessibleEffects.borderColor(shipAlertForBorder, PANEL_BORDER);

        graphics.fill(leftPos, topPos, leftPos + imageWidth, topPos + imageHeight, PANEL_BG);
        graphics.fill(leftPos, topPos, leftPos + imageWidth, topPos + 2, border);
        graphics.fill(leftPos, topPos + imageHeight - 2, leftPos + imageWidth, topPos + imageHeight, border);
        graphics.fill(leftPos, topPos, leftPos + 2, topPos + imageHeight, border);
        graphics.fill(leftPos + imageWidth - 2, topPos, leftPos + imageWidth, topPos + imageHeight, border);

        int left = leftPos + 10;
        int top = topPos + 8;
        graphics.drawString(font, title, left, top, 0xFF90E0FF, false);

        if (!present) {
            graphics.drawString(font, "NO SIGNAL", left, top + 20, TEXT_DIM, false);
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
        graphics.drawString(font, "Control: " + (tokenHeld ? "HELD" : "NONE")
                + "  Status: " + HELM_STATUSES[Math.min(status, HELM_STATUSES.length - 1)],
                left, y, TEXT_PRIMARY, false);
        y += 12;
        graphics.drawString(font, String.format("Velocity %.1f m/s  (%.1f, %.1f, %.1f)",
                speed, velX, velY, velZ), left, y, TEXT_DIM, false);
        y += 12;
        graphics.drawString(font, "Actuators: " + feasible + " feasible, " + excluded + " excluded"
                + (saturated ? "  SATURATED" : ""),
                left, y, saturated ? 0xFFFF8030 : TEXT_DIM, false);
        y += 12;
        graphics.drawString(font, "Degraded actuators: " + degraded,
                left, y, degraded > 0 ? 0xFFFF8030 : TEXT_DIM, false);
        y += 12;
        graphics.drawString(font, "Ship condition: " + ALERT_LEVELS[Math.min(shipAlert, ALERT_LEVELS.length - 1)],
                left, y, alertColor(shipAlert), false);
    }

    private static int alertColor(int level) {
        return switch (Math.min(level, 3)) {
            case 1 -> 0xFFE0C040;
            case 2 -> 0xFFFF8030;
            case 3 -> 0xFFFF3030;
            default -> 0xFF60E080;
        };
    }

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        renderBackground(graphics);
        super.render(graphics, mouseX, mouseY, partialTick);
    }

    // Order matches dev.voidcraft.model.helm.HelmStatus exactly; HELM_IDX_STATUS is that enum's
    // raw ordinal (see BridgeStatusSourceImpl), so this array must track it value-for-value.
    private static final String[] HELM_STATUSES = {
        "IDLE", "UNDER CONTROL", "E-STOP", "ACHIEVED", "SATURATED",
        "INFEASIBLE", "POWER STARVED", "ALLOCATOR FAILED", "DISCONNECTED", "UNLOADED",
    };
    private static final String[] ALERT_LEVELS = {"NOMINAL", "CAUTION", "WARNING", "CRITICAL"};
}
