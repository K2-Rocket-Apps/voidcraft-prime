package dev.voidcraft.adapter.fabric.client.bridge;

import dev.voidcraft.adapter.fabric.bridge.BridgeStationBlockEntity;
import dev.voidcraft.adapter.fabric.bridge.EngineeringConsoleMenu;
import dev.voidcraft.client.bridge.AccessibilityConfig;
import dev.voidcraft.client.bridge.ConsoleBar;
import dev.voidcraft.client.bridge.AlertPalette;
import dev.voidcraft.client.bridge.ConsolePalette;
import dev.voidcraft.client.bridge.ConsoleState;
import dev.voidcraft.client.bridge.ConsoleTypography;
import dev.voidcraft.model.shield.ShieldRegion;
import dev.voidcraft.client.bridge.EngineeringConsoleLayout;
import dev.voidcraft.client.bridge.ConsoleSelectorLayout;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.Tooltip;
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
 * <p><b>Two columns, sized from the labels</b> ({@link EngineeringConsoleLayout}): reactor readouts
 * and commands on the left, shield allocation on the right, so the whole panel fits a 240-pixel GUI
 * and no button label is ever cut short.
 *
 * <p><b>Shield allocation is write-only here.</b> Engineering's own station detail
 * ({@code EngineeringStationProjection}) carries no shield state — that is Tactical's
 * {@code TacticalStationProjection}, gated on {@code SHIELDS}, which Engineering's seat does not
 * hold — so these buttons submit {@code voidcraft:shield.set_allocation} presets exactly as the
 * reactor buttons above submit reactor commands, with no live per-region readout to draw beside
 * them. See ADR-0047 Decision D3 for why this command lives on this console rather than Tactical's.
 *
 * <p><b>Which reactor</b> (Issue #272, ADR-0071): a ship may carry several. The keys at the top of
 * the right column ask the server to select the previous or next one, or to send the next command to
 * all of them; the selection is held by the console on the server, and every reading on this screen is
 * the selected reactor's, as the synced status reports it.
 */
public final class EngineeringConsoleScreen extends AbstractContainerScreen<EngineeringConsoleMenu> {

    private final ConsoleAlertStrip alertStrip = new ConsoleAlertStrip();

    private static final int PANEL_BORDER = 0xFFFF8C28;
    private static final int HEADING_COLOR = 0xFFFFD080;
    private static final int HEAT_WARNING_PERMILLE = 700;
    private static final int HEAT_CRITICAL_PERMILLE = 1000;
    /** The ring gauges' centre row and radius, relative to the panel's top, above the reactor keys. */
    private static final int GAUGE_Y = 64;
    private static final int GAUGE_RADIUS = 15;
    /** The status pills' first row, under the gauges' names. */
    private static final int PILLS_Y = 96;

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

    /** The reactor command buttons, in the order the layout flows them onto rows. */
    private static final String[] REACTOR_KEYS = {
        "voidcraft.engineering.scram",
        "voidcraft.engineering.shutdown",
        "voidcraft.engineering.restart",
        "voidcraft.engineering.flush",
        "voidcraft.engineering.target_down",
        "voidcraft.engineering.target_up",
        "voidcraft.engineering.target_auto",
    };

    private static final int[] REACTOR_BUTTON_IDS = {
        BridgeStationBlockEntity.BUTTON_REACTOR_SCRAM,
        BridgeStationBlockEntity.BUTTON_REACTOR_SHUTDOWN,
        BridgeStationBlockEntity.BUTTON_REACTOR_RESTART,
        BridgeStationBlockEntity.BUTTON_REACTOR_FLUSH,
        BridgeStationBlockEntity.BUTTON_REACTOR_TARGET_DOWN,
        BridgeStationBlockEntity.BUTTON_REACTOR_TARGET_UP,
        BridgeStationBlockEntity.BUTTON_REACTOR_TARGET_AUTO,
    };

    /** The reactor selection keys (Issue #272), right-aligned on the right column's top row. */
    private static final ConsoleSelectorLayout SELECTOR = ConsoleSelectorLayout.endingAt(
            EngineeringConsoleLayout.RIGHT_X + EngineeringConsoleLayout.RIGHT_WIDTH, 6, 16);

    private Button selectPrevious;
    private Button selectNext;
    private Button applyAll;

    private EngineeringConsoleLayout layout = EngineeringConsoleLayout.of(
            List.of(), 0, 0, ShieldRegion.values().length);

    /**
     * @param menu the synced menu
     * @param inventory the viewing player's inventory
     * @param title the screen title
     */
    public EngineeringConsoleScreen(EngineeringConsoleMenu menu, Inventory inventory, Component title) {
        super(menu, inventory, Component.translatable("screen.voidcraft.engineering_console.title"));
        this.imageWidth = EngineeringConsoleLayout.WIDTH;
        this.imageHeight = layout.height();
        this.inventoryLabelY = Integer.MIN_VALUE;
        this.titleLabelY = Integer.MIN_VALUE;
    }

    @Override
    protected void init() {
        // The layout needs the font, which the screen only has once it is initialised; it is laid out
        // here, before super.init() centres the panel, so the centring uses the real height.
        List<Integer> reactorWidths = new ArrayList<>(REACTOR_KEYS.length);
        for (String key : REACTOR_KEYS) {
            reactorWidths.add(font.width(Component.translatable(key)));
        }
        layout = EngineeringConsoleLayout.of(reactorWidths,
                font.width(Component.translatable("voidcraft.engineering.shield_allocation.low")),
                font.width(Component.translatable("voidcraft.engineering.shield_allocation.high")),
                ShieldRegion.values().length);
        this.imageWidth = layout.width();
        this.imageHeight = layout.height();
        super.init();
        for (int i = 0; i < REACTOR_KEYS.length; i++) {
            EngineeringConsoleLayout.Rect rect = layout.reactorButtons().get(i);
            addRenderableWidget(button(rect, REACTOR_KEYS[i], REACTOR_BUTTON_IDS[i]));
        }
        for (ShieldRegion region : ShieldRegion.values()) {
            EngineeringConsoleLayout.AllocationRow row = layout.allocationRows().get(region.ordinal());
            int lowId = BridgeStationBlockEntity.BUTTON_ENGINEERING_SHIELD_ALLOCATION_BASE + region.ordinal() * 2;
            addRenderableWidget(button(row.low(), "voidcraft.engineering.shield_allocation.low", lowId));
            addRenderableWidget(button(row.high(), "voidcraft.engineering.shield_allocation.high", lowId + 1));
        }
        selectPrevious = addRenderableWidget(button(SELECTOR.previous(), "voidcraft.console.select.previous",
                BridgeStationBlockEntity.BUTTON_SELECT_PREVIOUS));
        selectPrevious.setTooltip(Tooltip.create(Component.translatable("voidcraft.engineering.select.tooltip")));
        selectNext = addRenderableWidget(button(SELECTOR.next(), "voidcraft.console.select.next",
                BridgeStationBlockEntity.BUTTON_SELECT_NEXT));
        selectNext.setTooltip(Tooltip.create(Component.translatable("voidcraft.engineering.select.tooltip")));
        applyAll = addRenderableWidget(button(SELECTOR.applyAll(), "voidcraft.console.apply_all.off",
                BridgeStationBlockEntity.BUTTON_APPLY_ALL));
        applyAll.setTooltip(Tooltip.create(Component.translatable("voidcraft.engineering.apply_all.tooltip")));
    }

    private Button button(EngineeringConsoleLayout.Rect rect, String translationKey, int buttonId) {
        return ConsoleButton.command(Component.translatable(translationKey), b -> {
            if (minecraft != null && minecraft.gameMode != null) {
                minecraft.gameMode.handleInventoryButtonClick(menu.containerId, buttonId);
            }
        }).bounds(leftPos + rect.x(), topPos + rect.y(), rect.width(), rect.height()).accent(keyAccent(buttonId))
                .build();
    }

    /** Engineering's keys glow in its own orange; SCRAM, the one that stops the reactor dead, in red. */
    private static int keyAccent(int buttonId) {
        return buttonId == BridgeStationBlockEntity.BUTTON_REACTOR_SCRAM ? 0xFF4A3A : PANEL_BORDER & 0xFFFFFF;
    }

    @Override
    protected void renderBg(GuiGraphics graphics, float partialTick, int mouseX, int mouseY) {
        AccessibilityConfig accessibility = AccessibilityHolder.get();
        boolean present = menu.status(BridgeStationBlockEntity.IDX_PRESENT) != 0;
        int shipAlertForBorder = present ? menu.status(BridgeStationBlockEntity.ENG_IDX_SHIP_ALERT) : 0;

        ConsoleChrome.panel(graphics, leftPos, topPos, imageWidth, imageHeight, PANEL_BORDER, shipAlertForBorder);

        int left = leftPos + EngineeringConsoleLayout.LEFT_X;
        int top = topPos + 8;
        int barWidth = EngineeringConsoleLayout.LEFT_WIDTH;

        ConsoleChrome.text(graphics, font, ConsoleTypography.HEADING, title, left, top, HEADING_COLOR);
        drawSelection(graphics, present);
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

        ConsoleChrome.text(graphics, font, ConsoleTypography.VALUE, ConsoleChrome.fit(font, modeLine(mode), barWidth),
                left, topPos + 24);

        HoloChrome.band(graphics, left, topPos + GAUGE_Y - 23, barWidth, 2 * 23 + 10, PANEL_BORDER);
        // The reactor's two quantities as ring gauges: heat banded by severity, coolant a plain quantity.
        ConsoleState heatState = ConsoleBar.stateFor(heatPermille, HEAT_WARNING_PERMILLE, HEAT_CRITICAL_PERMILLE);
        Component heatLabel = heatState == ConsoleState.NORMAL || !accessibility.colorSafePalette()
                ? Component.translatable("voidcraft.engineering.heat")
                : Component.translatable("voidcraft.engineering.heat").copy().append(" ")
                        .append(Component.translatable(ConsolePalette.cueKey(heatState)));
        gauge(graphics, left + 24, heatPermille, ConsolePalette.stateArgb(heatState, accessibility), heatLabel);
        gauge(graphics, left + 76, coolantPermille, ConsolePalette.INFO_FILL,
                Component.translatable("voidcraft.engineering.coolant"));
        // Beside the rings, the output and the target as read-outs of their own.
        int sideX = left + 104;
        int sideWidth = barWidth - 104;
        readout(graphics, sideX, topPos + GAUGE_Y - 20, sideWidth, "voidcraft.engineering.output",
                Component.translatable("voidcraft.engineering.watts", ceiling));
        readout(graphics, sideX, topPos + GAUGE_Y + 2, sideWidth, "voidcraft.engineering.target",
                target < 0 ? Component.translatable("voidcraft.engineering.target_auto")
                        : Component.translatable("voidcraft.engineering.watts", target));

        int alarmColor = alarm >= 2
                ? ConsolePalette.stateArgb(ConsoleState.CRITICAL, accessibility)
                : alarm == 1 ? ConsolePalette.stateArgb(ConsoleState.WARNING, accessibility)
                : ConsolePalette.stateArgb(ConsoleState.NORMAL, accessibility);
        HoloChrome.pill(graphics, font, left, topPos + PILLS_Y, barWidth, alarmLine(alarm), alarmColor);
        int networkColor = overloaded
                ? ConsolePalette.stateArgb(ConsoleState.CRITICAL, accessibility)
                : ConsolePalette.stateArgb(ConsoleState.NORMAL, accessibility);
        HoloChrome.pill(graphics, font, left, topPos + PILLS_Y + 13, barWidth, networkLine(overloaded, trips),
                networkColor);
        HoloChrome.pill(graphics, font, left, topPos + PILLS_Y + 26, barWidth, shipConditionLine(shipAlert),
                AlertPalette.levelArgb(shipAlert, accessibility));

        int right = leftPos + EngineeringConsoleLayout.RIGHT_X;
        EngineeringConsoleLayout.AllocationRow lastRow = layout.allocationRows().get(ShieldRegion.values().length - 1);
        int cardTop = topPos + layout.allocationHeadingY() - 5;
        HoloChrome.card(graphics, font, right - 5, cardTop, EngineeringConsoleLayout.RIGHT_WIDTH + 10,
                topPos + lastRow.top() + EngineeringConsoleLayout.ALLOCATION_ROW_HEIGHT + 2 - cardTop, null,
                PANEL_BORDER);
        HoloChrome.rule(graphics, right, topPos + layout.allocationHeadingY() + 10,
                EngineeringConsoleLayout.RIGHT_WIDTH, PANEL_BORDER);
        ConsoleChrome.text(graphics, font, ConsoleTypography.LABEL,
                Component.translatable("voidcraft.engineering.shield_allocation"), right,
                topPos + layout.allocationHeadingY());
        for (ShieldRegion region : ShieldRegion.values()) {
            EngineeringConsoleLayout.AllocationRow row = layout.allocationRows().get(region.ordinal());
            int textY = topPos + row.top() + (EngineeringConsoleLayout.ALLOCATION_ROW_HEIGHT - font.lineHeight) / 2;
            ConsoleChrome.text(graphics, font, ConsoleTypography.LABEL,
                    Component.translatable(keyOf("voidcraft.shields.region", region.name())),
                    leftPos + row.labelX(), textY);
        }
    }

    /** A small read-out: its name over its value, with a lit rule between. */
    private void readout(GuiGraphics graphics, int x, int y, int width, String labelKey, Component value) {
        ConsoleChrome.text(graphics, font, ConsoleTypography.UNIT,
                ConsoleChrome.fit(font, Component.translatable(labelKey), width), x, y);
        graphics.fill(x, y + 9, x + width, y + 10, HoloChrome.argb(0x70, PANEL_BORDER));
        graphics.fill(x, y + 9, x + 6, y + 10, PANEL_BORDER);
        ConsoleChrome.text(graphics, font, ConsoleTypography.VALUE, ConsoleChrome.fit(font, value, width), x, y + 12);
    }

    /** One ring gauge on the gauge row, its percentage in its middle and its name under it. */
    private void gauge(GuiGraphics graphics, int centreX, int permille, int colorArgb, Component label) {
        int centreY = topPos + GAUGE_Y;
        HoloChrome.ring(graphics, centreX, centreY, GAUGE_RADIUS, 4, permille, colorArgb);
        Component value = Component.translatable("voidcraft.console.permille_percent", permille / 10);
        graphics.pose().pushPose();
        graphics.pose().translate(centreX - font.width(value) * 0.4f, centreY - 3.0f, 0.0f);
        graphics.pose().scale(0.8f, 0.8f, 1.0f);
        graphics.drawString(font, value, 0, 0, ConsolePalette.textArgb(ConsoleTypography.VALUE), false);
        graphics.pose().popPose();
        Component fitted = ConsoleChrome.fit(font, label, 58);
        ConsoleChrome.text(graphics, font, ConsoleTypography.LABEL, fitted, centreX - font.width(fitted) / 2,
                centreY + GAUGE_RADIUS + 6);
    }

    /**
     * The selected reactor, of how many, and whether the next command goes to all of them — as the
     * server's synced status says, never as this screen remembers pressing.
     */
    private void drawSelection(GuiGraphics graphics, boolean present) {
        int selected = present ? menu.status(BridgeStationBlockEntity.ENG_IDX_SELECTED) : 0;
        int count = present ? menu.status(BridgeStationBlockEntity.ENG_IDX_COUNT) : 0;
        boolean all = present && menu.status(BridgeStationBlockEntity.ENG_IDX_APPLY_ALL) != 0;
        selectPrevious.active = count > 1;
        selectNext.active = count > 1;
        applyAll.active = count > 1 || all;
        applyAll.setMessage(Component.translatable(all ? "voidcraft.console.apply_all.on"
                : "voidcraft.console.apply_all.off"));
        Component label = count == 0
                ? Component.translatable("voidcraft.engineering.selected.none")
                : Component.translatable("voidcraft.engineering.selected", selected, count);
        int x = leftPos + EngineeringConsoleLayout.RIGHT_X;
        ConsoleChrome.text(graphics, font, ConsoleTypography.LABEL,
                ConsoleChrome.fit(font, label, SELECTOR.left() - EngineeringConsoleLayout.RIGHT_X - 4), x,
                topPos + SELECTOR.previous().y() + 4);
    }

    private static String keyOf(String prefix, String constant) {
        return prefix + "." + constant.toLowerCase(Locale.ROOT);
    }

    private static Component modeLine(int mode) {
        Component value = Component.translatable(MODE_KEYS[Math.min(mode, MODE_KEYS.length - 1)]);
        return Component.translatable("voidcraft.console.label_value",
                Component.translatable("voidcraft.engineering.mode"), value);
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
        return network.copy().append("  ").append(Component.translatable("voidcraft.engineering.trips_short", trips));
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
