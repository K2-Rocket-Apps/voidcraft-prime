package dev.voidcraft.adapter.fabric.client.bridge;

import dev.voidcraft.adapter.fabric.bridge.BridgeStationBlockEntity;
import dev.voidcraft.adapter.fabric.bridge.EngineeringConsoleMenu;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.player.Inventory;

/**
 * A dark, glowing-amber sci-fi console screen for Engineering: reactor mode, ramped/target output,
 * heat and coolant gauges, alarm cause, network overload, and the reactor command surface.
 *
 * <p>Everything drawn here reads {@link EngineeringConsoleMenu#status}, which is vanilla
 * {@link net.minecraft.world.inventory.ContainerData} the server refreshes every tick — no bespoke
 * networking, just ordinary widgets over a hand-drawn panel instead of the vanilla inventory
 * texture Issue #19 was asked not to leave this as a placeholder of.
 */
public final class EngineeringConsoleScreen extends AbstractContainerScreen<EngineeringConsoleMenu> {

    private static final int PANEL_BG = 0xE6111318;
    private static final int PANEL_BORDER = 0xFFFF8C28;
    private static final int TEXT_PRIMARY = 0xFFE8E8EC;
    private static final int TEXT_DIM = 0xFFB0B0BC;
    private static final int BAR_TRACK = 0xFF262A33;

    /**
     * @param menu the synced menu
     * @param inventory the viewing player's inventory
     * @param title the screen title
     */
    public EngineeringConsoleScreen(EngineeringConsoleMenu menu, Inventory inventory, Component title) {
        super(menu, inventory, Component.translatable("screen.voidcraft.engineering_console.title"));
        this.imageWidth = 216;
        this.imageHeight = 196;
        this.inventoryLabelY = Integer.MIN_VALUE;
        this.titleLabelY = Integer.MIN_VALUE;
    }

    @Override
    protected void init() {
        super.init();
        int left = leftPos;
        int top = topPos;
        addRenderableWidget(button(left + 10, top + 140, 60, "voidcraft.engineering.scram",
                BridgeStationBlockEntity.BUTTON_REACTOR_SCRAM, 0xFFB03030));
        addRenderableWidget(button(left + 74, top + 140, 60, "voidcraft.engineering.shutdown",
                BridgeStationBlockEntity.BUTTON_REACTOR_SHUTDOWN, 0xFF505860));
        addRenderableWidget(button(left + 138, top + 140, 60, "voidcraft.engineering.restart",
                BridgeStationBlockEntity.BUTTON_REACTOR_RESTART, 0xFF308050));
        addRenderableWidget(button(left + 10, top + 164, 60, "voidcraft.engineering.flush",
                BridgeStationBlockEntity.BUTTON_REACTOR_FLUSH, 0xFF3070A0));
        addRenderableWidget(button(left + 74, top + 164, 30, "voidcraft.engineering.target_down",
                BridgeStationBlockEntity.BUTTON_REACTOR_TARGET_DOWN, 0xFF505860));
        addRenderableWidget(button(left + 106, top + 164, 30, "voidcraft.engineering.target_up",
                BridgeStationBlockEntity.BUTTON_REACTOR_TARGET_UP, 0xFF505860));
        addRenderableWidget(button(left + 138, top + 164, 60, "voidcraft.engineering.target_auto",
                BridgeStationBlockEntity.BUTTON_REACTOR_TARGET_AUTO, 0xFF505860));
    }

    private Button button(int x, int y, int width, String translationKey, int buttonId, int accent) {
        return Button.builder(Component.translatable(translationKey), b -> {
            if (minecraft != null && minecraft.gameMode != null) {
                minecraft.gameMode.handleInventoryButtonClick(menu.containerId, buttonId);
            }
        }).bounds(x, y, width, 20).build();
    }

    @Override
    protected void renderBg(GuiGraphics graphics, float partialTick, int mouseX, int mouseY) {
        boolean present = menu.status(BridgeStationBlockEntity.IDX_PRESENT) != 0;
        int shipAlertForBorder = present ? menu.status(BridgeStationBlockEntity.ENG_IDX_SHIP_ALERT) : 0;
        int border = BridgeAccessibleEffects.borderColor(shipAlertForBorder, PANEL_BORDER);

        graphics.fill(leftPos, topPos, leftPos + imageWidth, topPos + imageHeight, PANEL_BG);
        graphics.fill(leftPos, topPos, leftPos + imageWidth, topPos + 2, border);
        graphics.fill(leftPos, topPos + imageHeight - 2, leftPos + imageWidth, topPos + imageHeight, border);
        graphics.fill(leftPos, topPos, leftPos + 2, topPos + imageHeight, border);
        graphics.fill(leftPos + imageWidth - 2, topPos, leftPos + imageWidth, topPos + imageHeight, border);

        int left = leftPos + 10;
        int top = topPos + 8;

        graphics.drawString(font, title, left, top, 0xFFFFD080, false);
        if (!present) {
            graphics.drawString(font, "NO SIGNAL", left, top + 20, TEXT_DIM, false);
            return;
        }

        int mode = menu.status(BridgeStationBlockEntity.ENG_IDX_MODE);
        int ceiling = menu.status(BridgeStationBlockEntity.ENG_IDX_CEILING);
        int target = menu.status(BridgeStationBlockEntity.ENG_IDX_TARGET);
        int heatPermille = menu.status(BridgeStationBlockEntity.ENG_IDX_HEAT_PERMILLE);
        int coolantPermille = menu.status(BridgeStationBlockEntity.ENG_IDX_COOLANT_PERMILLE);
        int alarm = menu.status(BridgeStationBlockEntity.ENG_IDX_ALARM);
        int shipAlert = menu.status(BridgeStationBlockEntity.ENG_IDX_SHIP_ALERT);
        boolean overloaded = menu.status(BridgeStationBlockEntity.ENG_IDX_NETWORK_OVERLOADED) != 0;
        int trips = menu.status(BridgeStationBlockEntity.ENG_IDX_QUEUED_TRIPS);

        int y = top + 22;
        graphics.drawString(font, "Mode: " + REACTOR_MODES[Math.min(mode, REACTOR_MODES.length - 1)],
                left, y, TEXT_PRIMARY, false);
        y += 12;
        graphics.drawString(font,
                "Output " + ceiling + "W  Target " + (target < 0 ? "AUTO" : target + "W"),
                left, y, TEXT_DIM, false);
        y += 14;

        bar(graphics, left, y, 160, heatPermille, alertColorForFraction(heatPermille), "Heat");
        y += 16;
        bar(graphics, left, y, 160, coolantPermille, 0xFF3090D0, "Coolant");
        y += 18;

        graphics.drawString(font,
                "Alarm: " + ALARM_LEVELS[Math.min(alarm, ALARM_LEVELS.length - 1)],
                left, y, alarm >= 2 ? 0xFFFF6040 : TEXT_DIM, false);
        y += 12;
        graphics.drawString(font,
                "Network: " + (overloaded ? "OVERLOADED" : "nominal") + "  Trips " + trips,
                left, y, overloaded ? 0xFFFF6040 : TEXT_DIM, false);
        y += 12;
        graphics.drawString(font, "Ship condition: " + ALERT_LEVELS[Math.min(shipAlert, ALERT_LEVELS.length - 1)],
                left, y, alertColor(shipAlert), false);
    }

    private void bar(GuiGraphics graphics, int x, int y, int width, int fillPermille, int color, String label) {
        graphics.drawString(font, label, x, y, TEXT_DIM, false);
        int barY = y + 10;
        graphics.fill(x, barY, x + width, barY + 6, BAR_TRACK);
        int filled = Math.max(0, Math.min(width, width * Math.min(1000, fillPermille) / 1000));
        graphics.fill(x, barY, x + filled, barY + 6, color);
    }

    private static int alertColorForFraction(int permille) {
        if (permille >= 1000) {
            return 0xFFFF3030;
        }
        if (permille >= 700) {
            return 0xFFFF8030;
        }
        return 0xFF40C060;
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

    private static final String[] REACTOR_MODES = {"RUNNING", "SHUTTING DOWN", "SHUTDOWN", "SCRAMMED", "RESTARTING"};
    private static final String[] ALARM_LEVELS = {"nominal", "warning", "critical", "DAMAGING"};
    private static final String[] ALERT_LEVELS = {"NOMINAL", "CAUTION", "WARNING", "CRITICAL"};
}
