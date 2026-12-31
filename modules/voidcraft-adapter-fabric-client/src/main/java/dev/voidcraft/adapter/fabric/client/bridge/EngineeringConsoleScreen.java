package dev.voidcraft.adapter.fabric.client.bridge;

import dev.voidcraft.adapter.fabric.bridge.BridgeStationBlockEntity;
import dev.voidcraft.adapter.fabric.bridge.EngineeringConsoleMenu;
import dev.voidcraft.adapter.fabric.client.ship.ClientShips;
import dev.voidcraft.adapter.fabric.client.power.PowerPanelScreen;
import dev.voidcraft.client.bridge.AccessibilityConfig;
import dev.voidcraft.client.bridge.ConsoleBar;
import dev.voidcraft.client.bridge.AlertPalette;
import dev.voidcraft.client.bridge.ConsolePalette;
import dev.voidcraft.client.bridge.ConsoleState;
import dev.voidcraft.client.bridge.ConsoleTypography;
import dev.voidcraft.model.shield.ShieldRegion;
import dev.voidcraft.client.bridge.EngineeringConsoleLayout;
import dev.voidcraft.client.bridge.EngineeringReactorReadout;
import dev.voidcraft.client.bridge.ConsoleSelectorLayout;
import dev.voidcraft.adapter.fabric.client.transporter.TransporterStatusClient;
import dev.voidcraft.model.power.ThermalAlarmLevel;
import dev.voidcraft.model.presentation.EnergyFormat;
import dev.voidcraft.model.transporter.TransporterShipStatus;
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
    /** The mode line, under the title. */
    private static final int MODE_Y = 20;
    /** The ring gauges' centre row and radius, relative to the panel's top, above the reactor keys. */
    private static final int GAUGE_Y = 54;
    private static final int GAUGE_RADIUS = 15;
    /** The two rings' centres, from the column's left edge, and where the power rows start beside them. */
    private static final int HEAT_GAUGE_X = 32;
    private static final int COOLANT_GAUGE_X = 91;
    private static final int SIDE_X = 119;
    /** The four power rows' first row and pitch, beside the rings. */
    private static final int POWER_ROWS_Y = GAUGE_Y - 19;
    private static final int POWER_ROW_PITCH = 11;
    /** The reactor status pills' first row, under the gauges' names, and their pitch. */
    private static final int PILLS_Y = 88;
    private static final int PILL_PITCH = 12;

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
    /** One key per {@code ReactorAlarmCause}, in ordinal order. */
    private static final String[] CAUSE_KEYS = {
        "voidcraft.engineering.alarm.cause.thermal_damage",
        "voidcraft.engineering.alarm.cause.thermal_critical",
        "voidcraft.engineering.alarm.cause.thermal_warning",
        "voidcraft.engineering.alarm.cause.scrammed",
        "voidcraft.engineering.alarm.cause.restarting",
        "voidcraft.engineering.alarm.cause.coolant_exhausted",
        "voidcraft.engineering.alarm.cause.cooling_degraded",
        "voidcraft.engineering.alarm.cause.none",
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

    private Button selectPrevious;
    private Button selectNext;
    private Button applyAll;
    private Button transportersKey;
    private long drawnStatus = -1;

    private EngineeringConsoleLayout layout = EngineeringConsoleLayout.of(
            List.of(), 0, 0, ShieldRegion.values().length, 0, 0, 0, 0, 240);
    private int notesLaidOut;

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
        // Room once made is kept, so a note that comes and goes never makes the panel jump.
        notesLaidOut = Math.max(notesLaidOut, notes().size());
        layout = EngineeringConsoleLayout.of(reactorWidths,
                font.width(Component.translatable("voidcraft.engineering.shield_allocation.low")),
                font.width(Component.translatable("voidcraft.engineering.shield_allocation.high")),
                ShieldRegion.values().length,
                Math.max(font.width(Component.translatable("voidcraft.engineering.transporters.standby")),
                        font.width(Component.translatable("voidcraft.engineering.transporters.on"))),
                font.width(Component.translatable("voidcraft.engineering.panel.key")),
                font.width(Component.translatable("voidcraft.warp.panel.key")), notesLaidOut, height);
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
        selectPrevious = addRenderableWidget(button(layout.selector().previous(), "voidcraft.console.select.previous",
                BridgeStationBlockEntity.BUTTON_SELECT_PREVIOUS));
        selectPrevious.setTooltip(Tooltip.create(Component.translatable("voidcraft.engineering.select.tooltip")));
        selectNext = addRenderableWidget(button(layout.selector().next(), "voidcraft.console.select.next",
                BridgeStationBlockEntity.BUTTON_SELECT_NEXT));
        selectNext.setTooltip(Tooltip.create(Component.translatable("voidcraft.engineering.select.tooltip")));
        applyAll = addRenderableWidget(button(layout.selector().applyAll(), "voidcraft.console.apply_all.off",
                BridgeStationBlockEntity.BUTTON_APPLY_ALL));
        applyAll.setTooltip(Tooltip.create(Component.translatable("voidcraft.engineering.apply_all.tooltip")));
        // Plan section 13.5: every transporter of hers to STANDBY, or back ON when every one stands by.
        boolean allStandby = TransporterStatusClient.status().map(status -> !status.loads().isEmpty()
                && status.loads().stream().allMatch(load -> load.state() == TransporterShipStatus.LoadState.STANDBY))
                .orElse(false);
        transportersKey = addRenderableWidget(button(layout.transportersKey(), allStandby
                ? "voidcraft.engineering.transporters.on" : "voidcraft.engineering.transporters.standby",
                BridgeStationBlockEntity.BUTTON_ENGINEERING_TRANSPORTERS));
        transportersKey.setTooltip(
                Tooltip.create(Component.translatable("voidcraft.engineering.transporters.tooltip")));
        transportersKey.visible = TransporterStatusClient.status().map(status -> !status.loads().isEmpty())
                .orElse(false);
        // Issue #43 (ADR-0171 D9): the warp drive's panel, where Engineering confirms the drive or drops her out.
        addRenderableWidget(ConsoleButton.command(Component.translatable("voidcraft.warp.panel.key"),
                b -> {
                    if (minecraft != null) {
                        minecraft.setScreen(new dev.voidcraft.adapter.fabric.client.warp.WarpPanelScreen(this,
                                dev.voidcraft.adapter.fabric.client.warp.WarpPanelScreen.From.ENGINEERING));
                    }
                })
                .bounds(leftPos + layout.warpKey().x(), topPos + layout.warpKey().y(), layout.warpKey().width(),
                        layout.warpKey().height())
                .tooltip(Tooltip.create(Component.translatable("voidcraft.warp.panel.key.tooltip")))
                .build());
        // ADR-0016 Amendment 1: her breakers, batteries, emergency power and the life support lock, on
        // their own page.
        addRenderableWidget(ConsoleButton.command(Component.translatable("voidcraft.engineering.panel.key"),
                b -> {
                    if (minecraft != null) {
                        minecraft.setScreen(new PowerPanelScreen(this, menu));
                    }
                })
                .bounds(leftPos + layout.powerKey().x(), topPos + layout.powerKey().y(), layout.powerKey().width(),
                        layout.powerKey().height())
                .tooltip(Tooltip.create(Component.translatable("voidcraft.engineering.panel.key.tooltip")))
                .build());
        drawnStatus = TransporterStatusClient.received();
    }

    @Override
    protected void containerTick() {
        super.containerTick();
        if (TransporterStatusClient.received() != drawnStatus || notes().size() > notesLaidOut) {
            rebuildWidgets();
        }
    }

    /** One line at the panel's foot, and how severe it is: 0 nothing wrong, 3 worst. */
    private record Note(Component text, int severity) {
        private int colour() {
            return switch (severity) {
                case 3 -> 0xFFFF4040;
                case 2 -> 0xFFFF8000;
                case 1 -> 0xFFFFB000;
                default -> HEADING_COLOR;
            };
        }
    }

    /**
     * What there is to say at the foot of the panel, all of it. ADR-0180: what is outside the hull and what it is
     * doing to her, from the server's own words. Issue #682 (D6): the ship's two weakest inertial dampers: what each
     * can still absorb of a crash pulse, its power and its health. Text, so it reads with colour turned off.
     */
    private List<Note> notes() {
        List<Note> notes = new ArrayList<>();
        int[] words = new int[dev.voidcraft.model.environment.EnvironmentReadout.WORDS];
        for (int i = 0; i < words.length; i++) {
            words[i] = menu.status(BridgeStationBlockEntity.ENG_IDX_ENVIRONMENT + i);
        }
        for (var line : dev.voidcraft.client.environment.EnvironmentConsoleLines.of(words)) {
            notes.add(new Note(Component.translatable(line.key(), line.args().toArray()), line.severity()));
        }
        if (minecraft == null || minecraft.player == null) {
            return notes;
        }
        List<dev.voidcraft.contract.bridge.DamperRowProjection> weakest = new ArrayList<>(
                ClientShips.engine().shipCarrying(minecraft.player)
                        .flatMap(BridgeReadoutClientState::readout)
                        .filter(dev.voidcraft.contract.bridge.BridgeReadoutProjection::available)
                        .map(readout -> readout.engineering().dampers())
                        .orElse(List.of()));
        weakest.sort(java.util.Comparator.comparingInt(row -> row.pulseDecis() == 0 ? -1
                : row.headroomDecis() * 1000 / row.pulseDecis()));
        for (var row : weakest.subList(0, Math.min(2, weakest.size()))) {
            int severity = row.pulseDecis() == 0 || row.headroomDecis() * 4 < row.pulseDecis() ? 3
                    : row.headroomDecis() * 2 < row.pulseDecis() ? 1 : 0;
            notes.add(new Note(Component.literal(row.words()), severity));
        }
        return notes;
    }

    /** The notes there is room for, the worst first to be kept, and how many more the pointer would show. */
    private void drawNotes(GuiGraphics graphics) {
        List<Note> notes = notes();
        List<Integer> shown = EngineeringConsoleLayout.notesShown(notes.stream().map(Note::severity).toList(),
                layout.noteLines());
        int x = leftPos + EngineeringConsoleLayout.LEFT_X;
        int wide = imageWidth - 2 * EngineeringConsoleLayout.LEFT_X;
        for (int line = 0; line < shown.size(); line++) {
            Note note = notes.get(shown.get(line));
            int y = topPos + layout.notesY() + line * EngineeringConsoleLayout.NOTE_PITCH;
            int room = wide;
            if (line == shown.size() - 1 && shown.size() < notes.size()) {
                Component more = Component.literal("+" + (notes.size() - shown.size()));
                room -= font.width(more) + 6;
                ConsoleChrome.text(graphics, font, ConsoleTypography.UNIT, more, x + room + 6, y);
            }
            ConsoleChrome.text(graphics, font, ConsoleTypography.VALUE, ConsoleChrome.fit(font, note.text(), room), x,
                    y, note.colour());
        }
    }

    /** Every note in full where the pointer rests on them, since a small screen shows only the worst. */
    private void drawNotesTooltip(GuiGraphics graphics, int mouseX, int mouseY) {
        if (inside(mouseX, mouseY, leftPos + EngineeringConsoleLayout.LEFT_X, topPos + layout.notesY(),
                imageWidth - 2 * EngineeringConsoleLayout.LEFT_X,
                layout.noteLines() * EngineeringConsoleLayout.NOTE_PITCH)) {
            graphics.renderComponentTooltip(font, notes().stream().map(Note::text).toList(), mouseX, mouseY);
        }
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

        ConsoleChrome.text(graphics, font, ConsoleTypography.HEADING, ConsoleChrome.fit(font, title,
                layout.titleWidth()), left, top, HEADING_COLOR);
        drawSelection(graphics, present);
        drawNotes(graphics);
        if (!present) {
            ConsoleChrome.text(graphics, font, ConsoleTypography.VALUE,
                    Component.translatable("voidcraft.viewport.no_signal"), left, top + 20,
                    ConsolePalette.stateArgb(ConsoleState.DISABLED, accessibility));
            return;
        }

        EngineeringReactorReadout reading = reading();
        int shipAlert = menu.status(BridgeStationBlockEntity.ENG_IDX_SHIP_ALERT);
        boolean overloaded = menu.status(BridgeStationBlockEntity.ENG_IDX_NETWORK_OVERLOADED) != 0;
        int trips = menu.status(BridgeStationBlockEntity.ENG_IDX_QUEUED_TRIPS);

        ConsoleChrome.text(graphics, font, ConsoleTypography.VALUE,
                ConsoleChrome.fit(font, modeLine(reading.modeOrdinal()), barWidth), left, topPos + MODE_Y);

        HoloChrome.band(graphics, left, topPos + GAUGE_Y - 23, barWidth, 2 * 23 + 10, PANEL_BORDER);
        // The reactor's two stocks as ring gauges: stored heat banded where this reactor's own alarms sit
        // (the server sends them, because they differ by class), coolant a plain quantity. Stored heat is
        // not output: a healthy reactor that cools what it makes reads 0%, so what is drawn, made and
        // removed is read out beside and below it.
        ConsoleState heatState = reading.heatState();
        Component heatLabel = heatState == ConsoleState.NORMAL || !accessibility.colorSafePalette()
                ? Component.translatable("voidcraft.engineering.heat")
                : Component.translatable("voidcraft.engineering.heat").copy().append(" ")
                        .append(Component.translatable(ConsolePalette.cueKey(heatState)));
        gauge(graphics, left + HEAT_GAUGE_X, reading.heatPermille(),
                ConsolePalette.stateArgb(heatState, accessibility), heatLabel);
        gauge(graphics, left + COOLANT_GAUGE_X, reading.coolantPermille(), ConsolePalette.INFO_FILL,
                Component.translatable("voidcraft.engineering.coolant"));
        // Beside the rings, four read-outs that keep apart what a reactor is drawing (output), may
        // deliver (ceiling), was told to deliver (target) and is rated for.
        int sideX = left + SIDE_X;
        int sideWidth = barWidth - SIDE_X;
        int rowY = topPos + POWER_ROWS_Y;
        row(graphics, sideX, rowY, sideWidth, "voidcraft.engineering.output", watts(reading.utilizedWatts()));
        row(graphics, sideX, rowY + POWER_ROW_PITCH, sideWidth, "voidcraft.engineering.ceiling",
                watts(reading.ceilingWatts()));
        row(graphics, sideX, rowY + 2 * POWER_ROW_PITCH, sideWidth, "voidcraft.engineering.target",
                reading.targetWatts() < 0 ? Component.translatable("voidcraft.engineering.target_auto")
                        : watts(reading.targetWatts()));
        row(graphics, sideX, rowY + 3 * POWER_ROW_PITCH, sideWidth, "voidcraft.engineering.declared",
                watts(reading.declaredWatts()));

        int pillY = topPos + PILLS_Y;
        HoloChrome.pill(graphics, font, left, pillY, barWidth, alarmLine(reading), stateColor(reading.alarmState()));
        HoloChrome.pill(graphics, font, left, pillY + PILL_PITCH, barWidth, balanceLine(reading),
                stateColor(reading.balanceState()));
        HoloChrome.pill(graphics, font, left, pillY + 2 * PILL_PITCH, barWidth,
                Component.translatable("voidcraft.engineering.heat_flow", reading.heatIn(), reading.heatRemoved()),
                stateColor(reading.balanceState()));
        HoloChrome.pill(graphics, font, left, pillY + 3 * PILL_PITCH, barWidth, marginLine(reading),
                stateColor(reading.marginState()));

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
        // Under the shield card, the ship-wide readings that are not this reactor's own.
        int sidePillY = topPos + layout.sidePillsY();
        HoloChrome.pill(graphics, font, right, sidePillY, EngineeringConsoleLayout.RIGHT_WIDTH,
                networkLine(overloaded, trips), stateColor(overloaded ? ConsoleState.CRITICAL : ConsoleState.NORMAL));
        HoloChrome.pill(graphics, font, right, sidePillY + PILL_PITCH, EngineeringConsoleLayout.RIGHT_WIDTH,
                PowerPanelScreen.emergencyMode(menu), stateColor(PowerPanelScreen.emergencyState(menu)));
        HoloChrome.pill(graphics, font, right, sidePillY + 2 * PILL_PITCH, EngineeringConsoleLayout.RIGHT_WIDTH,
                shipConditionLine(shipAlert), AlertPalette.levelArgb(shipAlert, accessibility));
        List<TransporterShipStatus.Load> loads = TransporterStatusClient.status().map(TransporterShipStatus::loads)
                .orElse(List.of());
        if (!loads.isEmpty()) {
            int pillWidth = layout.transportersKey().x() - EngineeringConsoleLayout.RIGHT_X - 4;
            HoloChrome.pill(graphics, font, right, topPos + layout.transportersKey().y(), pillWidth,
                    transportersLine(loads), stateColor(transportersState(loads)));
        }
    }

    /** The transporters pill: how many are online of how many, and what they ask and are served (plan 13.5). */
    private static Component transportersLine(List<TransporterShipStatus.Load> loads) {
        int online = 0;
        int demand = 0;
        int served = 0;
        for (TransporterShipStatus.Load load : loads) {
            online += load.state() == TransporterShipStatus.LoadState.ONLINE ? 1 : 0;
            demand += load.demandWatts();
            served += load.servedWatts();
        }
        return Component.translatable("voidcraft.engineering.transporters", online, loads.size(), served, demand);
    }

    private static ConsoleState transportersState(List<TransporterShipStatus.Load> loads) {
        ConsoleState state = ConsoleState.NORMAL;
        for (TransporterShipStatus.Load load : loads) {
            if (load.tripped() || load.alarm() == ThermalAlarmLevel.CRITICAL
                    || load.alarm() == ThermalAlarmLevel.DAMAGING) {
                return ConsoleState.CRITICAL;
            }
            if (load.state() == TransporterShipStatus.LoadState.OFFLINE || load.alarm() != ThermalAlarmLevel.NOMINAL) {
                state = ConsoleState.WARNING;
            }
        }
        return state;
    }

    /** Every load, one line each, when the transporters pill is hovered: Engineering lists every load (13.5). */
    private void drawTransporterTooltip(GuiGraphics graphics, int mouseX, int mouseY) {
        List<TransporterShipStatus.Load> loads = TransporterStatusClient.status().map(TransporterShipStatus::loads)
                .orElse(List.of());
        int x = leftPos + EngineeringConsoleLayout.RIGHT_X;
        int y = topPos + layout.transportersKey().y();
        if (loads.isEmpty() || mouseX < x || mouseX >= leftPos + layout.transportersKey().x() || mouseY < y
                || mouseY >= y + EngineeringConsoleLayout.PILL_HEIGHT) {
            return;
        }
        List<Component> lines = new ArrayList<>();
        lines.add(Component.translatable("voidcraft.engineering.transporters.heading"));
        for (int i = 0; i < loads.size(); i++) {
            TransporterShipStatus.Load load = loads.get(i);
            lines.add(Component.translatable("voidcraft.engineering.transporters.load", i + 1,
                    Component.translatable(keyOf("voidcraft.engineering.transporters.grade", load.grade().name())),
                    Component.translatable(keyOf("voidcraft.engineering.transporters.state", load.state().name())),
                    load.servedWatts(), load.demandWatts(), load.heatPermille() / 10,
                    Component.translatable(load.tripped() ? "voidcraft.engineering.transporters.tripped"
                            : keyOf("voidcraft.engineering.transporters.alarm", load.alarm().name()))));
        }
        graphics.renderComponentTooltip(font, lines, mouseX, mouseY);
    }

    /** One power row: its name at the left, its value at the right, a faint rule under it. */
    private void row(GuiGraphics graphics, int x, int y, int width, String labelKey, Component value) {
        Component fittedValue = ConsoleChrome.fit(font, value, width);
        int valueWidth = font.width(fittedValue);
        ConsoleChrome.text(graphics, font, ConsoleTypography.UNIT,
                ConsoleChrome.fit(font, Component.translatable(labelKey), width - valueWidth - 3), x, y);
        ConsoleChrome.text(graphics, font, ConsoleTypography.VALUE, fittedValue, x + width - valueWidth, y);
        graphics.fill(x, y + 9, x + width, y + 10, HoloChrome.argb(0x40, PANEL_BORDER));
    }

    /** The selected reactor as the server's synced status reports it, never as this screen remembers it. */
    private EngineeringReactorReadout reading() {
        return new EngineeringReactorReadout(
                menu.status(BridgeStationBlockEntity.ENG_IDX_MODE),
                menu.status(BridgeStationBlockEntity.ENG_IDX_UTILIZED),
                menu.status(BridgeStationBlockEntity.ENG_IDX_CEILING),
                menu.status(BridgeStationBlockEntity.ENG_IDX_DECLARED),
                menu.status(BridgeStationBlockEntity.ENG_IDX_TARGET),
                menu.status(BridgeStationBlockEntity.ENG_IDX_HEAT_PERMILLE),
                menu.status(BridgeStationBlockEntity.ENG_IDX_COOLANT_PERMILLE),
                menu.status(BridgeStationBlockEntity.ENG_IDX_HEAT_IN),
                menu.status(BridgeStationBlockEntity.ENG_IDX_HEAT_REMOVED),
                menu.status(BridgeStationBlockEntity.ENG_IDX_COOLING_CAPACITY),
                menu.status(BridgeStationBlockEntity.ENG_IDX_COOLING_DAMAGE_PERMILLE),
                menu.status(BridgeStationBlockEntity.ENG_IDX_HEAT_WARNING_PERMILLE),
                menu.status(BridgeStationBlockEntity.ENG_IDX_HEAT_CRITICAL_PERMILLE),
                menu.status(BridgeStationBlockEntity.ENG_IDX_ALARM),
                menu.status(BridgeStationBlockEntity.ENG_IDX_ALARM_CAUSE));
    }

    /** A wattage through the one compact formatter, so a strategic plant's 262,144 W reads 262.1 kW (ADR-0174). */
    private static Component watts(int watts) {
        return Component.translatable("voidcraft.engineering.watts", EnergyFormat.watts(watts));
    }

    private int stateColor(ConsoleState state) {
        return ConsolePalette.stateArgb(state, AccessibilityHolder.get());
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
        Component fitted = ConsoleChrome.fit(font, label, 64);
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
                ConsoleChrome.fit(font, label, layout.selector().left() - EngineeringConsoleLayout.RIGHT_X - 4), x,
                topPos + layout.selector().previous().y() + 4);
    }

    private static String keyOf(String prefix, String constant) {
        return prefix + "." + constant.toLowerCase(Locale.ROOT);
    }

    private static Component modeLine(int mode) {
        Component value = Component.translatable(MODE_KEYS[Math.min(mode, MODE_KEYS.length - 1)]);
        return Component.translatable("voidcraft.console.label_value",
                Component.translatable("voidcraft.engineering.mode"), value);
    }

    private static Component alarmLine(EngineeringReactorReadout reading) {
        Component value = Component.translatable(ALARM_KEYS[Math.min(reading.alarmLevel(), ALARM_KEYS.length - 1)]);
        Component line = Component.translatable("voidcraft.console.label_value",
                Component.translatable("voidcraft.engineering.alarm"), value);
        if (!reading.hasAlarmCause()) {
            return line;
        }
        return Component.translatable("voidcraft.engineering.alarm_with_cause", line,
                Component.translatable(CAUSE_KEYS[Math.min(reading.alarmCauseOrdinal(), CAUSE_KEYS.length - 1)]));
    }

    /**
     * Whether heat is being made and cooled as fast as it comes — which stored heat alone cannot say.
     * Heat made against heat removed is what the reactor is doing; the percentage is what it has kept.
     */
    private static Component balanceLine(EngineeringReactorReadout reading) {
        int stored = reading.heatPermille() / 10;
        return switch (reading.heatBalance()) {
            case NO_HEAT -> Component.translatable("voidcraft.engineering.balance.no_heat");
            case COOLED_AS_MADE -> Component.translatable("voidcraft.engineering.balance.cooled_as_made");
            case STORING -> Component.translatable("voidcraft.engineering.balance.storing", stored);
            case DRAINING -> Component.translatable("voidcraft.engineering.balance.draining", stored);
            case HOLDING -> Component.translatable("voidcraft.engineering.balance.holding", stored);
        };
    }

    /** What cooling could remove against what the reactor makes: spare when positive, short when not. */
    private static Component marginLine(EngineeringReactorReadout reading) {
        int margin = reading.coolingMargin();
        Component signed = Component.translatable(
                margin < 0 ? "voidcraft.engineering.margin.short" : "voidcraft.engineering.margin.spare",
                Math.abs(margin));
        return Component.translatable("voidcraft.engineering.cooling_margin", reading.coolingCapacity(), signed);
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
        drawReactorTooltip(graphics, mouseX, mouseY);
        drawTransporterTooltip(graphics, mouseX, mouseY);
        drawNotesTooltip(graphics, mouseX, mouseY);
    }

    /**
     * Explains a reading where the pointer rests on it, so the panel itself stays uncrowded: the heat
     * ring and the heat lines under it say what stored heat is and where its alarms sit, the coolant ring
     * its loop, and the power rows what each of the four watt figures means.
     */
    private void drawReactorTooltip(GuiGraphics graphics, int mouseX, int mouseY) {
        if (menu.status(BridgeStationBlockEntity.IDX_PRESENT) == 0) {
            return;
        }
        int left = leftPos + EngineeringConsoleLayout.LEFT_X;
        int gaugeY = topPos + GAUGE_Y;
        int reach = GAUGE_RADIUS + 7;
        EngineeringReactorReadout reading = reading();
        List<Component> lines = new ArrayList<>();
        if (within(mouseX, mouseY, left + HEAT_GAUGE_X, gaugeY, reach)
                || inside(mouseX, mouseY, left, topPos + PILLS_Y + PILL_PITCH,
                        EngineeringConsoleLayout.LEFT_WIDTH, 3 * PILL_PITCH - 1)) {
            lines.add(Component.translatable("voidcraft.engineering.tooltip.heat.stored",
                    reading.heatPermille() / 10));
            lines.add(Component.translatable("voidcraft.engineering.tooltip.heat.thresholds",
                    reading.heatWarningPermille() / 10, reading.heatCriticalPermille() / 10));
            lines.add(Component.translatable("voidcraft.engineering.tooltip.heat.flow",
                    reading.heatIn(), reading.heatRemoved()));
            lines.add(Component.translatable("voidcraft.engineering.tooltip.cooling.capacity",
                    reading.coolingCapacity()));
            if (reading.coolingDamagePermille() > 0) {
                lines.add(Component.translatable("voidcraft.engineering.tooltip.cooling.damage",
                        reading.coolingDamagePermille() / 10));
            }
            if (reading.coolingDeficit() && reading.heatIn() > 0) {
                lines.add(Component.translatable("voidcraft.engineering.tooltip.cooling.deficit"));
            }
            if (reading.producingWithNoStoredHeat()) {
                lines.add(Component.translatable("voidcraft.engineering.tooltip.heat.zero"));
            }
        } else if (within(mouseX, mouseY, left + COOLANT_GAUGE_X, gaugeY, reach)) {
            lines.add(Component.translatable("voidcraft.engineering.tooltip.coolant",
                    reading.coolantPermille() / 10));
            if (reading.coolingDamagePermille() > 0) {
                lines.add(Component.translatable("voidcraft.engineering.tooltip.cooling.damage",
                        reading.coolingDamagePermille() / 10));
            }
        } else if (inside(mouseX, mouseY, left + SIDE_X, topPos + POWER_ROWS_Y,
                EngineeringConsoleLayout.LEFT_WIDTH - SIDE_X, 4 * POWER_ROW_PITCH)) {
            lines.add(Component.translatable("voidcraft.engineering.tooltip.output"));
            lines.add(Component.translatable("voidcraft.engineering.tooltip.ceiling"));
            lines.add(Component.translatable("voidcraft.engineering.tooltip.declared"));
        }
        if (!lines.isEmpty()) {
            graphics.renderComponentTooltip(font, lines, mouseX, mouseY);
        }
    }

    private static boolean within(int x, int y, int centreX, int centreY, int radius) {
        int dx = x - centreX;
        int dy = y - centreY;
        return dx * dx + dy * dy <= radius * radius;
    }

    private static boolean inside(int x, int y, int left, int top, int width, int height) {
        return x >= left && x < left + width && y >= top && y < top + height;
    }
}
