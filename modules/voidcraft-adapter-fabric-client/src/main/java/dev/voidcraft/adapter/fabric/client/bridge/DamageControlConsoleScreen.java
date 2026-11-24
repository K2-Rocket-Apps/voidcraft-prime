package dev.voidcraft.adapter.fabric.client.bridge;

import dev.voidcraft.adapter.fabric.bridge.DamageControlConsoleMenu;
import dev.voidcraft.adapter.fabric.client.shield.ShieldImpactClientState;
import dev.voidcraft.client.bridge.AccessibilityConfig;
import dev.voidcraft.client.bridge.ConsoleBar;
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
 * A holographic, hazard-orange console screen for Damage Control: four count tiles across its top, then a
 * card each for every open hazard and repair task this ship currently has (each with its severity as a
 * gauge), every hull breach it still carries, the doors decompression last decided about, and the intact
 * equipment that is dark only because of damage elsewhere.
 *
 * <p>The DRONES tab opens the attended fleet controls. Physical crew repairs retain their own tool interaction.
 *
 * <p>ADR-0068: every section reads the one Damage Control projection. The breach list used to be
 * the decompression channel's pressure sources this tick, so a fully vented room — still open to
 * space — read as having no active breaches; it is now the durable breach cells, each marked venting or open.
 */
public final class DamageControlConsoleScreen extends AbstractContainerScreen<DamageControlConsoleMenu> {

    private final ConsoleAlertStrip alertStrip = new ConsoleAlertStrip();

    private static final int PANEL_BORDER = 0xFFFF8040;
    private static final int HEADING_COLOR = 0xFFFFCBA0;
    private static final int ACCENT = 0xFF8040;

    private static final int WIDTH = 340;
    private static final int ROW = ConsoleSpacing.COMPACT_ROW_HEIGHT;
    private static final int PAD = ConsoleSpacing.PANEL_PADDING;
    private static final int MAX_DISPLAY_TASKS = 5;
    private static final int MAX_DISPLAY_BREACHES = 2;
    private static final int MAX_DISPLAY_BULKHEADS = 2;
    private static final int MAX_DISPLAY_UNPOWERED = 2;
    /** A task's severity gauge, right of its line. */
    private static final int SEVERITY_WIDTH = 44;

    private static final int HEADING_OFFSET = 7;
    private static final int TILES_OFFSET = 21;
    private static final int TILE_HEIGHT = 21;
    private static final int CARD_GAP = 8;
    /** Inside a card: the rows start under its tab and stop above its bottom edge. */
    private static final int CARD_TOP_PAD = 7;
    private static final int CARD_BOTTOM_PAD = 2;
    private static final int TASKS_CARD_OFFSET = TILES_OFFSET + TILE_HEIGHT + CARD_GAP;
    private static final int TASKS_CARD_HEIGHT = CARD_TOP_PAD + MAX_DISPLAY_TASKS * ROW + CARD_BOTTOM_PAD;
    private static final int BREACHES_CARD_OFFSET = TASKS_CARD_OFFSET + TASKS_CARD_HEIGHT + CARD_GAP;
    private static final int BREACHES_CARD_HEIGHT = CARD_TOP_PAD + MAX_DISPLAY_BREACHES * ROW + CARD_BOTTOM_PAD;
    private static final int BULKHEADS_CARD_OFFSET = BREACHES_CARD_OFFSET + BREACHES_CARD_HEIGHT + CARD_GAP;
    private static final int BULKHEADS_CARD_HEIGHT = CARD_TOP_PAD + MAX_DISPLAY_BULKHEADS * ROW + CARD_BOTTOM_PAD;
    private static final int UNPOWERED_CARD_OFFSET = BULKHEADS_CARD_OFFSET + BULKHEADS_CARD_HEIGHT + CARD_GAP;
    private static final int UNPOWERED_CARD_HEIGHT = CARD_TOP_PAD + MAX_DISPLAY_UNPOWERED * ROW + CARD_BOTTOM_PAD;
    /** Under the cards: the transport inhibitors' keys (plan section 5.8). */
    private static final int INHIBITOR_OFFSET = UNPOWERED_CARD_OFFSET + UNPOWERED_CARD_HEIGHT + CARD_GAP;
    private static final int INHIBITOR_HEIGHT = 30;
    private static final int PANEL_HEIGHT = INHIBITOR_OFFSET + INHIBITOR_HEIGHT + PAD;

    private long drawnInhibitors = -1;

    /**
     * @param menu the synced menu
     * @param inventory the viewing player's inventory
     * @param title the screen title
     */
    public DamageControlConsoleScreen(DamageControlConsoleMenu menu, Inventory inventory, Component title) {
        super(menu, inventory, Component.translatable("screen.voidcraft.damage_control_console.title"));
        this.imageWidth = WIDTH;
        this.imageHeight = PANEL_HEIGHT;
        this.inventoryLabelY = Integer.MIN_VALUE;
        this.titleLabelY = Integer.MIN_VALUE;
        dev.voidcraft.adapter.fabric.client.defense.DefenseClient.reset();
    }

    /**
     * Plan section 5.8: Damage Control steps the ship's transport inhibitors too. Their rows arrive in the hull-field
     * report the server also sends this console, one key each, each press stepping OFF, HOSTILE ONLY, LOCKDOWN.
     */
    @Override
    protected void init() {
        super.init();
        addRenderableWidget(HoloButton.holo(Component.translatable("voidcraft.drones.tab"), button -> {
            if (minecraft != null) {
                minecraft.setScreen(new dev.voidcraft.adapter.fabric.client.drone.DroneConsoleScreen(this, menu, 0));
            }
        }).bounds(leftPos + imageWidth - 65, topPos + 3, 57, 14).build().accent(ACCENT));
        List<dev.voidcraft.model.hullfield.HullFieldReport.Inhibitor> inhibitors =
                dev.voidcraft.adapter.fabric.client.defense.DefenseClient.report()
                        .map(dev.voidcraft.model.hullfield.HullFieldReport::inhibitors).orElse(List.of());
        int inner = imageWidth - 2 * PAD;
        int per = dev.voidcraft.model.hullfield.HullFieldReport.MAX_INHIBITORS;
        int keyWidth = (inner - 3 * (per - 1)) / per;
        for (int index = 0; index < inhibitors.size(); index++) {
            dev.voidcraft.model.hullfield.HullFieldReport.Inhibitor inhibitor = inhibitors.get(index);
            int button = dev.voidcraft.adapter.fabric.transporter.TransporterConsoles.BUTTON_INHIBITOR_BASE + index;
            String mode = net.minecraft.client.resources.language.I18n.get(
                    inhibitorModeKey(inhibitor.mode().name()));
            addRenderableWidget(dev.voidcraft.adapter.fabric.client.bridge.HoloButton.holo(
                            Component.literal((index + 1) + " " + mode), ignored -> {
                                if (minecraft != null && minecraft.gameMode != null) {
                                    minecraft.gameMode.handleInventoryButtonClick(menu.containerId, button);
                                }
                            })
                    .bounds(leftPos + PAD + index * (keyWidth + 3), topPos + INHIBITOR_OFFSET + 12, keyWidth, 14)
                    .build().accent(inhibitor.mode() == dev.voidcraft.model.transporter.InhibitorMode.OFF ? 0x8A96A0
                            : !inhibitor.working() ? 0xFF4D5E
                            : inhibitor.mode() == dev.voidcraft.model.transporter.InhibitorMode.LOCKDOWN ? 0xFFB347
                            : 0x60EB82)
                    .selected(inhibitor.mode() != dev.voidcraft.model.transporter.InhibitorMode.OFF));
        }
        drawnInhibitors = dev.voidcraft.adapter.fabric.client.defense.DefenseClient.received();
    }

    @Override
    protected void containerTick() {
        super.containerTick();
        if (dev.voidcraft.adapter.fabric.client.defense.DefenseClient.received() != drawnInhibitors) {
            rebuildWidgets();
        }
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

        int left = leftPos + PAD;
        int top = topPos + HEADING_OFFSET;
        ConsoleChrome.text(graphics, font, ConsoleTypography.HEADING, title, left, top, HEADING_COLOR);

        Optional<DamageControlStationProjection> damageControl = readout
                .map(BridgeReadoutProjection::damageControl)
                .filter(DamageControlStationProjection::present);
        if (damageControl.isEmpty()) {
            ConsoleChrome.text(graphics, font, ConsoleTypography.VALUE,
                    Component.translatable("voidcraft.viewport.no_signal"), left, top + 22,
                    ConsolePalette.stateArgb(ConsoleState.DISABLED, accessibility));
            return;
        }
        DamageControlStationProjection projection = damageControl.get();
        List<DamageControlTaskProjection> tasks = projection.tasks();
        int totalTasks = tasks.size() + projection.omittedTasks();

        // The four counts, as tiles across the top: what is open, at a glance.
        int tileWidth = (imageWidth - 2 * PAD - 3 * 6) / 4;
        tile(graphics, accessibility, left, "voidcraft.damagecontrol.tile.tasks", totalTasks, ConsoleState.WARNING,
                false);
        tile(graphics, accessibility, left + (tileWidth + 6), "voidcraft.damagecontrol.tile.breaches",
                projection.breachTotal(), ConsoleState.CRITICAL, false);
        // The projection carries the doors it lists, at most MAX_BULKHEADS, and no total: a full list
        // reads as at least that many.
        tile(graphics, accessibility, left + 2 * (tileWidth + 6), "voidcraft.damagecontrol.tile.doors",
                projection.bulkheads().size(), ConsoleState.SELECTED,
                projection.bulkheads().size() >= DamageControlStationProjection.MAX_BULKHEADS);
        tile(graphics, accessibility, left + 3 * (tileWidth + 6), "voidcraft.damagecontrol.tile.offline",
                projection.unpoweredTotal(), ConsoleState.WARNING, false);

        int cardWidth = imageWidth - 2 * PAD;
        HoloChrome.card(graphics, font, left, topPos + INHIBITOR_OFFSET, cardWidth, INHIBITOR_HEIGHT,
                Component.translatable("screen.voidcraft.defense.inhibitors"), ACCENT);
        if (dev.voidcraft.adapter.fabric.client.defense.DefenseClient.report()
                .map(report -> report.inhibitors().isEmpty()).orElse(true)) {
            ConsoleChrome.text(graphics, font, ConsoleTypography.VALUE,
                    Component.translatable("screen.voidcraft.transporter.inhibitors_none"), left + 4,
                    topPos + INHIBITOR_OFFSET + 14, ConsolePalette.stateArgb(ConsoleState.DISABLED, accessibility));
        }
        HoloChrome.card(graphics, font, left, topPos + TASKS_CARD_OFFSET, cardWidth, TASKS_CARD_HEIGHT,
                Component.translatable("voidcraft.damagecontrol.tasks"), ACCENT);
        int rowLeft = left + 6;
        int tasksTop = topPos + TASKS_CARD_OFFSET + CARD_TOP_PAD;
        if (totalTasks == 0) {
            ConsoleChrome.text(graphics, font, ConsoleTypography.LABEL,
                    Component.translatable("voidcraft.damagecontrol.no_tasks"), rowLeft, tasksTop,
                    ConsolePalette.stateArgb(ConsoleState.NORMAL, accessibility));
        } else {
            boolean truncated = totalTasks > MAX_DISPLAY_TASKS || tasks.size() < totalTasks;
            int listed = truncated ? Math.min(tasks.size(), MAX_DISPLAY_TASKS - 1) : tasks.size();
            int textWidth = cardWidth - 12 - SEVERITY_WIDTH - 6;
            for (int i = 0; i < listed; i++) {
                DamageControlTaskProjection task = tasks.get(i);
                int y = tasksTop + i * ROW;
                ConsoleChrome.text(graphics, font, ConsoleTypography.LABEL,
                        ConsoleChrome.fit(font, taskLine(task), textWidth), rowLeft, y);
                int permille = (int) Math.round(Math.max(0.0, Math.min(1.0, task.severity())) * 1000.0);
                ConsoleState state = ConsoleBar.stateFor(permille, 340, 670);
                HoloChrome.bar(graphics, left + cardWidth - 6 - SEVERITY_WIDTH, y + 2, SEVERITY_WIDTH, 4,
                        ConsoleBar.filledWidth(SEVERITY_WIDTH, permille),
                        ConsolePalette.stateArgb(state, accessibility));
            }
            if (truncated) {
                ConsoleChrome.text(graphics, font, ConsoleTypography.LABEL,
                        Component.translatable("voidcraft.console.more_rows", totalTasks - listed), rowLeft,
                        tasksTop + listed * ROW);
            }
        }

        section(graphics, accessibility, "voidcraft.damagecontrol.hull_breaches",
                DamageControlPresentation.breaches(projection, MAX_DISPLAY_BREACHES), left,
                BREACHES_CARD_OFFSET, BREACHES_CARD_HEIGHT);
        section(graphics, accessibility, "voidcraft.damagecontrol.bulkheads",
                DamageControlPresentation.bulkheads(projection, MAX_DISPLAY_BULKHEADS), left,
                BULKHEADS_CARD_OFFSET, BULKHEADS_CARD_HEIGHT);
        section(graphics, accessibility, "voidcraft.damagecontrol.unpowered",
                DamageControlPresentation.unpowered(projection, MAX_DISPLAY_UNPOWERED), left,
                UNPOWERED_CARD_OFFSET, UNPOWERED_CARD_HEIGHT);
    }

    /**
     * One count tile: a big figure, its name beside it, lit in its state's colour while it is not zero. A count
     * that is only as many as the projection lists, not a total, reads as at least that many when the list is full.
     */
    private void tile(GuiGraphics graphics, AccessibilityConfig accessibility, int x, String labelKey, int count,
            ConsoleState whenOpen, boolean atLeast) {
        int width = (imageWidth - 2 * PAD - 3 * 6) / 4;
        int y = topPos + TILES_OFFSET;
        int color = ConsolePalette.stateArgb(count > 0 ? whenOpen : ConsoleState.NORMAL, accessibility);
        HoloChrome.card(graphics, font, x, y, width, TILE_HEIGHT, null, color);
        Component figure = Component.translatable(atLeast ? "voidcraft.damagecontrol.tile.count_at_least"
                : "voidcraft.damagecontrol.tile.count", count);
        graphics.pose().pushPose();
        graphics.pose().translate(x + 6, y + 3, 0.0f);
        graphics.pose().scale(1.5f, 1.5f, 1.0f);
        HoloChrome.glowText(graphics, font, figure, 0, 0, color);
        graphics.pose().popPose();
        Component label = ConsoleChrome.fit(font, Component.translatable(labelKey), width - 8);
        ConsoleChrome.text(graphics, font, ConsoleTypography.UNIT, label, x + width - 4 - font.width(label),
                y + TILE_HEIGHT - 10);
    }

    private void section(GuiGraphics graphics, AccessibilityConfig accessibility, String titleKey,
            List<DamageControlPresentation.Line> lines, int left, int cardOffset, int cardHeight) {
        int cardWidth = imageWidth - 2 * PAD;
        HoloChrome.card(graphics, font, left, topPos + cardOffset, cardWidth, cardHeight,
                Component.translatable(titleKey), ACCENT);
        for (int i = 0; i < lines.size(); i++) {
            DamageControlPresentation.Line line = lines.get(i);
            ConsoleChrome.text(graphics, font, ConsoleTypography.LABEL,
                    ConsoleChrome.fit(font, TacticalConsolePanel.componentOf(line.text()), cardWidth - 12),
                    left + 6, topPos + cardOffset + CARD_TOP_PAD + i * ROW,
                    line.state() == ConsoleState.NORMAL
                            ? ConsolePalette.textArgb(ConsoleTypography.LABEL)
                            : ConsolePalette.stateArgb(line.state(), accessibility));
        }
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

    private static String inhibitorModeKey(String mode) {
        return "screen.voidcraft.transporter.inhibitor_mode" + "." + mode.toLowerCase(java.util.Locale.ROOT);
    }
}
