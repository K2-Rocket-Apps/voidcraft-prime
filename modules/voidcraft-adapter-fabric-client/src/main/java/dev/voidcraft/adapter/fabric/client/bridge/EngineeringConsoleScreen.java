package dev.voidcraft.adapter.fabric.client.bridge;

import dev.voidcraft.adapter.fabric.bridge.BridgeStationBlockEntity;
import dev.voidcraft.adapter.fabric.bridge.EngineeringConsoleMenu;
import dev.voidcraft.client.bridge.AccessibilityConfig;
import dev.voidcraft.client.bridge.AlertPalette;
import dev.voidcraft.client.bridge.ConsolePalette;
import dev.voidcraft.client.bridge.ConsoleSpacing;
import dev.voidcraft.client.bridge.ConsoleState;
import dev.voidcraft.client.bridge.ConsoleTypography;
import dev.voidcraft.model.shield.ShieldRegion;
import java.util.Locale;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.player.Inventory;

/**
 * A dark, glowing-amber sci-fi console screen for Engineering: reactor mode, ramped/target output,
 * heat and coolant gauges, alarm cause, network overload, the reactor command surface, and — Issue
 * #135 — the shield allocation command surface.
 *
 * <p>Everything drawn here reads {@link EngineeringConsoleMenu#status}, which is vanilla
 * {@link net.minecraft.world.inventory.ContainerData} the server refreshes every tick — no bespoke
 * networking, just ordinary widgets over a hand-drawn panel instead of the vanilla inventory
 * texture Issue #19 was asked not to leave this as a placeholder of. Its chrome, colours, and bars
 * come from Issue #148's one console visual language ({@link ConsoleChrome},
 * {@link ConsolePalette}) rather than screen-private constants, and every string is a translation
 * key alongside {@link HelmConsoleScreen}'s own.
 *
 * <p><b>Shield allocation is write-only here.</b> Engineering's own station detail
 * ({@code EngineeringStationProjection}) carries no shield state — that is Tactical's
 * {@code TacticalStationProjection}, gated on {@code SHIELDS}, which Engineering's seat does not
 * hold — so these buttons submit {@code voidcraft:shield.set_allocation} presets exactly as the
 * reactor buttons above submit reactor commands, with no live per-region readout to draw beside
 * them. See ADR-0047 Decision D3 for why this command lives on this console rather than Tactical's.
 */
public final class EngineeringConsoleScreen extends AbstractContainerScreen<EngineeringConsoleMenu> {

    private final ConsoleAlertStrip alertStrip = new ConsoleAlertStrip();

    private static final int PANEL_BORDER = 0xFFFF8C28;
    private static final int HEADING_COLOR = 0xFFFFD080;
    private static final int HEAT_WARNING_PERMILLE = 700;
    private static final int HEAT_CRITICAL_PERMILLE = 1000;

    private static final int ALLOCATION_LABEL_Y = 196;
    private static final int ALLOCATION_ROWS_Y = ALLOCATION_LABEL_Y + ConsoleSpacing.ROW_HEIGHT;
    private static final int ALLOCATION_ROW_HEIGHT = 22;
    private static final int ALLOCATION_BUTTON_HEIGHT = 18;
    private static final int ALLOCATION_BUTTON_WIDTH = 44;

    private static final String[] MODE_KEYS = {
        "voidcraft.engineering.mode.running",
        "voidcraft.engineering.mode.shutting_down",
        "voidcraft.engineering.mode.shutdown",
        "voidcraft.engineering.mode.scrammed",
        "voidcraft.engineering.mode.restarting",
    };
    private static final String[] ALARM_KEYS = {
        "voidcraft.engineering.alarm.nominal",
        "voidcraft.engineering.alarm.warning",
        "voidcraft.engineering.alarm.critical",
        "voidcraft.engineering.alarm.damaging",
    };
    private static final String[] ALERT_KEYS = {
        "voidcraft.alert.nominal", "voidcraft.alert.caution", "voidcraft.alert.warning", "voidcraft.alert.critical",
    };

    /**
     * @param menu the synced menu
     * @param inventory the viewing player's inventory
     * @param title the screen title
     */
    public EngineeringConsoleScreen(EngineeringConsoleMenu menu, Inventory inventory, Component title) {
        super(menu, inventory, Component.translatable("screen.voidcraft.engineering_console.title"));
        this.imageWidth = 216;
        this.imageHeight = ALLOCATION_ROWS_Y + ShieldRegion.values().length * ALLOCATION_ROW_HEIGHT
                + ConsoleSpacing.PANEL_PADDING;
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

        int allocationButtonX = left + imageWidth - ConsoleSpacing.PANEL_PADDING
                - (2 * ALLOCATION_BUTTON_WIDTH + 2);
        for (ShieldRegion region : ShieldRegion.values()) {
            int rowTop = top + ALLOCATION_ROWS_Y + region.ordinal() * ALLOCATION_ROW_HEIGHT;
            int buttonY = rowTop + (ALLOCATION_ROW_HEIGHT - ALLOCATION_BUTTON_HEIGHT) / 2;
            int lowId = BridgeStationBlockEntity.BUTTON_ENGINEERING_SHIELD_ALLOCATION_BASE + region.ordinal() * 2;
            int highId = lowId + 1;
            addRenderableWidget(allocationButton(
                    allocationButtonX, buttonY, "voidcraft.engineering.shield_allocation.low", lowId));
            addRenderableWidget(allocationButton(allocationButtonX + ALLOCATION_BUTTON_WIDTH + 2, buttonY,
                    "voidcraft.engineering.shield_allocation.high", highId));
        }
    }

    private Button button(int x, int y, int width, String translationKey, int buttonId, int accent) {
        return Button.builder(Component.translatable(translationKey), b -> {
            if (minecraft != null && minecraft.gameMode != null) {
                minecraft.gameMode.handleInventoryButtonClick(menu.containerId, buttonId);
            }
        }).bounds(x, y, width, 20).build();
    }

    private Button allocationButton(int x, int y, String translationKey, int buttonId) {
        return Button.builder(Component.translatable(translationKey), b -> {
            if (minecraft != null && minecraft.gameMode != null) {
                minecraft.gameMode.handleInventoryButtonClick(menu.containerId, buttonId);
            }
        }).bounds(x, y, ALLOCATION_BUTTON_WIDTH, ALLOCATION_BUTTON_HEIGHT).build();
    }

    @Override
    protected void renderBg(GuiGraphics graphics, float partialTick, int mouseX, int mouseY) {
        AccessibilityConfig accessibility = AccessibilityHolder.get();
        boolean present = menu.status(BridgeStationBlockEntity.IDX_PRESENT) != 0;
        int shipAlertForBorder = present ? menu.status(BridgeStationBlockEntity.ENG_IDX_SHIP_ALERT) : 0;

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
        ConsoleChrome.text(graphics, font, ConsoleTypography.VALUE, modeLine(mode), left, y);
        y += ConsoleSpacing.ROW_HEIGHT;
        ConsoleChrome.text(graphics, font, ConsoleTypography.LABEL, outputLine(ceiling, target), left, y);
        y += ConsoleSpacing.SECTION_GAP;

        ConsoleChrome.bar(graphics, font, left, y, 160, heatPermille, HEAT_WARNING_PERMILLE, HEAT_CRITICAL_PERMILLE,
                Component.translatable("voidcraft.engineering.heat"), accessibility);
        y += ConsoleSpacing.SECTION_GAP + 2;
        ConsoleChrome.bar(graphics, font, left, y, 160, coolantPermille,
                Component.translatable("voidcraft.engineering.coolant"));
        y += ConsoleSpacing.SECTION_GAP + 4;

        int alarmColor = alarm >= 2
                ? ConsolePalette.stateArgb(ConsoleState.CRITICAL, accessibility)
                : ConsolePalette.textArgb(ConsoleTypography.LABEL);
        ConsoleChrome.text(graphics, font, ConsoleTypography.LABEL, alarmLine(alarm), left, y, alarmColor);
        y += ConsoleSpacing.ROW_HEIGHT;

        int networkColor = overloaded
                ? ConsolePalette.stateArgb(ConsoleState.CRITICAL, accessibility)
                : ConsolePalette.textArgb(ConsoleTypography.LABEL);
        ConsoleChrome.text(graphics, font, ConsoleTypography.LABEL,
                networkLine(overloaded, trips), left, y, networkColor);
        y += ConsoleSpacing.ROW_HEIGHT;

        ConsoleChrome.text(graphics, font, ConsoleTypography.LABEL, shipConditionLine(shipAlert), left, y,
                AlertPalette.levelArgb(shipAlert, accessibility));

        ConsoleChrome.text(graphics, font, ConsoleTypography.LABEL,
                Component.translatable("voidcraft.engineering.shield_allocation"), left, topPos + ALLOCATION_LABEL_Y);
        for (ShieldRegion region : ShieldRegion.values()) {
            int rowTop = topPos + ALLOCATION_ROWS_Y + region.ordinal() * ALLOCATION_ROW_HEIGHT;
            int textY = rowTop + (ALLOCATION_ROW_HEIGHT - font.lineHeight) / 2;
            ConsoleChrome.text(graphics, font, ConsoleTypography.LABEL,
                    Component.translatable(keyOf("voidcraft.shields.region", region.name())), left, textY);
        }
    }

    private static String keyOf(String prefix, String constant) {
        return prefix + "." + constant.toLowerCase(Locale.ROOT);
    }

    private static Component modeLine(int mode) {
        Component value = Component.translatable(MODE_KEYS[Math.min(mode, MODE_KEYS.length - 1)]);
        return Component.translatable("voidcraft.console.label_value",
                Component.translatable("voidcraft.engineering.mode"), value);
    }

    private static Component outputLine(int ceiling, int target) {
        Component output = Component.translatable("voidcraft.console.label_value_plain",
                Component.translatable("voidcraft.engineering.output"),
                Component.translatable("voidcraft.engineering.watts", ceiling));
        Component targetValue = target < 0
                ? Component.translatable("voidcraft.engineering.target_auto")
                : Component.translatable("voidcraft.engineering.watts", target);
        Component targetLine = Component.translatable("voidcraft.console.label_value_plain",
                Component.translatable("voidcraft.engineering.target"), targetValue);
        return output.copy().append("  ").append(targetLine);
    }

    private static Component alarmLine(int alarm) {
        Component value = Component.translatable(ALARM_KEYS[Math.min(alarm, ALARM_KEYS.length - 1)]);
        return Component.translatable("voidcraft.console.label_value",
                Component.translatable("voidcraft.engineering.alarm"), value);
    }

    private static Component networkLine(boolean overloaded, int trips) {
        Component networkValue = Component.translatable(
                overloaded ? "voidcraft.engineering.network.overloaded" : "voidcraft.engineering.network.nominal");
        Component network = Component.translatable("voidcraft.console.label_value",
                Component.translatable("voidcraft.engineering.network"), networkValue);
        Component tripsLine = Component.translatable("voidcraft.console.label_value_plain",
                Component.translatable("voidcraft.engineering.trips"), trips);
        return network.copy().append("  ").append(tripsLine);
    }

    private static Component shipConditionLine(int shipAlert) {
        Component value = Component.translatable(ALERT_KEYS[Math.min(shipAlert, ALERT_KEYS.length - 1)]);
        return Component.translatable("voidcraft.console.label_value",
                Component.translatable("voidcraft.bridge.ship_condition"), value);
    }

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        renderBackground(graphics);
        super.render(graphics, mouseX, mouseY, partialTick);
        alertStrip.draw(graphics, minecraft, leftPos, topPos, imageWidth, imageHeight);
    }
}
