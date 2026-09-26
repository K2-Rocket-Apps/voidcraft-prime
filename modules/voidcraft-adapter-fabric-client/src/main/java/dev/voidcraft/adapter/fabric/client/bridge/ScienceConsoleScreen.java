package dev.voidcraft.adapter.fabric.client.bridge;

import dev.voidcraft.adapter.fabric.bridge.BridgeStationBlockEntity;
import dev.voidcraft.adapter.fabric.bridge.ScienceConsoleMenu;
import dev.voidcraft.adapter.fabric.client.sensor.ScienceClientState;
import dev.voidcraft.adapter.vs.client.shield.VsClientShipTransforms;
import dev.voidcraft.client.bridge.AccessibilityConfig;
import dev.voidcraft.client.bridge.ConsolePalette;
import dev.voidcraft.client.bridge.ConsoleSpacing;
import dev.voidcraft.client.bridge.ConsoleState;
import dev.voidcraft.client.bridge.ConsoleTypography;
import dev.voidcraft.client.sensor.ScienceHudPresentation;
import dev.voidcraft.contract.bridge.BridgeReadoutProjection;
import dev.voidcraft.contract.bridge.ScienceStationProjection;
import dev.voidcraft.contract.sensor.ScienceProjection;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.stream.IntStream;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.player.Inventory;

/**
 * A dark, glowing-teal sci-fi console screen for Science: this hull's own installed sensor
 * arrays and their commanded mode, and this seat's own disclosed contacts, scan progress and
 * designated firing solution.
 *
 * <p>The array list is Science's own share of {@link BridgeReadoutProjection} ({@link
 * BridgeReadoutClientState}), scoped to whichever ship this player is standing on ({@link
 * VsClientShipTransforms#shipCarrying}); the contact/knowledge picture is this seat's own {@code
 * voidcraft:science} report ({@link ScienceClientState}), the same source {@code ScienceHud} reads,
 * present for any open station session regardless of role. The two are drawn from independent
 * sources deliberately, matching {@link ScienceStationProjection}'s own javadoc: the array list is
 * gated by role, the contact picture is not.
 *
 * <p><b>One primary array.</b> Issue #135 gives a ship exactly one commandable primary sensor
 * array — the three mode buttons below always apply to it, never to whichever row a player happens
 * to be looking at, so unlike the shield-region buttons on {@link TacticalConsoleScreen} there is
 * only ever one set of mode buttons here, not one per row.
 */
public final class ScienceConsoleScreen extends AbstractContainerScreen<ScienceConsoleMenu> {

    private final ConsoleAlertStrip alertStrip = new ConsoleAlertStrip();

    private static final int PANEL_BORDER = 0xFF40FFC0;
    private static final int HEADING_COLOR = 0xFFA0FFE0;

    private static final int MAX_DISPLAY_ARRAYS = 4;
    private static final int MAX_DISPLAY_CONTACTS = 5;

    private static final int HEADING_OFFSET = 8;
    private static final int SENSORS_LABEL_OFFSET = HEADING_OFFSET + 22;
    private static final int MODE_BUTTON_OFFSET = SENSORS_LABEL_OFFSET + ConsoleSpacing.ROW_HEIGHT;
    private static final int BUTTON_HEIGHT = 20;
    private static final int ARRAYS_START_OFFSET = MODE_BUTTON_OFFSET + BUTTON_HEIGHT + ConsoleSpacing.GUTTER;
    private static final int ARRAYS_END_OFFSET =
            ARRAYS_START_OFFSET + MAX_DISPLAY_ARRAYS * ConsoleSpacing.ROW_HEIGHT;
    private static final int CONTACTS_LABEL_OFFSET = ARRAYS_END_OFFSET + ConsoleSpacing.SECTION_GAP;
    private static final int CONTACTS_START_OFFSET = CONTACTS_LABEL_OFFSET + ConsoleSpacing.ROW_HEIGHT;
    private static final int CONTACTS_END_OFFSET =
            CONTACTS_START_OFFSET + MAX_DISPLAY_CONTACTS * ConsoleSpacing.ROW_HEIGHT;
    private static final int SOLUTION_OFFSET = CONTACTS_END_OFFSET;
    private static final int PANEL_HEIGHT =
            SOLUTION_OFFSET + ConsoleSpacing.ROW_HEIGHT + ConsoleSpacing.PANEL_PADDING;

    /**
     * @param menu the synced menu
     * @param inventory the viewing player's inventory
     * @param title the screen title
     */
    public ScienceConsoleScreen(ScienceConsoleMenu menu, Inventory inventory, Component title) {
        super(menu, inventory, Component.translatable("screen.voidcraft.science_console.title"));
        this.imageWidth = 300;
        this.imageHeight = PANEL_HEIGHT;
        this.inventoryLabelY = Integer.MIN_VALUE;
        this.titleLabelY = Integer.MIN_VALUE;
    }

    @Override
    protected void init() {
        super.init();
        int left = leftPos;
        int top = topPos;
        int modeButtonY = top + MODE_BUTTON_OFFSET;
        addRenderableWidget(commandButton(left + ConsoleSpacing.PANEL_PADDING, modeButtonY, 80,
                "voidcraft.science.sensor_mode.passive",
                BridgeStationBlockEntity.BUTTON_SCIENCE_SENSOR_MODE_PASSIVE));
        addRenderableWidget(commandButton(left + ConsoleSpacing.PANEL_PADDING + 84, modeButtonY, 80,
                "voidcraft.science.sensor_mode.active",
                BridgeStationBlockEntity.BUTTON_SCIENCE_SENSOR_MODE_ACTIVE));
        addRenderableWidget(commandButton(left + ConsoleSpacing.PANEL_PADDING + 168, modeButtonY, 80,
                "voidcraft.science.sensor_mode.focused",
                BridgeStationBlockEntity.BUTTON_SCIENCE_SENSOR_MODE_FOCUSED));
    }

    private Button commandButton(int x, int y, int width, String translationKey, int buttonId) {
        return Button.builder(Component.translatable(translationKey), b -> {
            if (minecraft != null && minecraft.gameMode != null) {
                minecraft.gameMode.handleInventoryButtonClick(menu.containerId, buttonId);
            }
        }).bounds(x, y, width, BUTTON_HEIGHT).build();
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

        ConsoleChrome.text(graphics, font, ConsoleTypography.LABEL,
                Component.translatable("voidcraft.science.sensors"), left, topPos + SENSORS_LABEL_OFFSET);

        Optional<ScienceStationProjection> science = readout
                .map(BridgeReadoutProjection::science)
                .filter(ScienceStationProjection::present);
        List<Component> arrayLines = science.map(ScienceConsoleScreen::arrayLinesOf).orElseGet(List::of);
        drawCappedRows(graphics, arrayLines, Component.translatable("voidcraft.science.no_arrays"),
                MAX_DISPLAY_ARRAYS, left, topPos + ARRAYS_START_OFFSET);

        Optional<ScienceProjection> ownReport = ScienceClientState.current();
        List<ScienceHudPresentation.ContactRow> contacts =
                ownReport.map(ScienceHudPresentation::rowsOf).orElseGet(List::of);
        ConsoleChrome.text(graphics, font, ConsoleTypography.LABEL,
                Component.translatable("voidcraft.console.label_value_plain",
                        Component.translatable("voidcraft.science.contacts"), contacts.size()),
                left, topPos + CONTACTS_LABEL_OFFSET);
        List<Component> contactLines = contacts.stream().map(ScienceConsoleScreen::contactLine).toList();
        drawCappedRows(graphics, contactLines, Component.translatable("voidcraft.science.no_contacts"),
                MAX_DISPLAY_CONTACTS, left, topPos + CONTACTS_START_OFFSET);

        Optional<ScienceHudPresentation.SolutionRow> solution =
                ownReport.flatMap(ScienceHudPresentation::solutionRowOf);
        if (solution.isPresent()) {
            ConsoleChrome.text(graphics, font, ConsoleTypography.LABEL,
                    solutionLine(solution.get()), left, topPos + SOLUTION_OFFSET);
        }
    }

    private static List<Component> arrayLinesOf(ScienceStationProjection detail) {
        List<ScienceStationProjection.SensorArrayRow> rows = detail.arrays();
        return IntStream.range(0, rows.size())
                .<Component>mapToObj(index -> Component.translatable("voidcraft.console.label_value",
                        Component.translatable("voidcraft.science.array", index + 1),
                        Component.translatable(keyOf("voidcraft.science.sensor_mode", rows.get(index).mode().name()))))
                .toList();
    }

    /**
     * Draws up to {@code maxRows} lines starting at {@code y}, always advancing by exactly
     * {@code maxRows} rows regardless of how many were actually drawn, so the fixed layout below it
     * (button rows, the next section) never drifts with how much data arrived this tick. A list
     * longer than {@code maxRows} has its last slot replaced with a count of the rest, and an empty
     * list draws {@code emptyMessage} in the first slot instead.
     */
    private void drawCappedRows(
            GuiGraphics graphics, List<Component> lines, Component emptyMessage, int maxRows, int x, int y) {
        if (lines.isEmpty()) {
            ConsoleChrome.text(graphics, font, ConsoleTypography.LABEL, emptyMessage, x, y);
            return;
        }
        int shown = Math.min(lines.size(), maxRows);
        for (int i = 0; i < shown; i++) {
            boolean lastTruncated = i == maxRows - 1 && lines.size() > maxRows;
            Component line = lastTruncated
                    ? Component.translatable("voidcraft.console.more_rows", lines.size() - (maxRows - 1))
                    : lines.get(i);
            ConsoleChrome.text(graphics, font, ConsoleTypography.LABEL, line, x, y + i * ConsoleSpacing.ROW_HEIGHT);
        }
    }

    /**
     * One contact's compact summary line, reusing the exact {@code voidcraft.science.contact}
     * format {@code ScienceHud} draws on the world HUD, since {@link ScienceHudPresentation} itself
     * hands back rows, not formatted text, for either surface to word for itself.
     */
    private static Component contactLine(ScienceHudPresentation.ContactRow row) {
        return Component.translatable(
                "voidcraft.science.contact",
                row.token().value(),
                permillePercent(row.confidencePermille()),
                row.ageTicks(),
                row.tier().name(),
                row.deepestReachable().name(),
                permillePercent(row.progressPermille()),
                row.uncertaintyBand() + 1,
                row.uncertaintyBandCount(),
                String.join(", ", row.facts()));
    }

    private static Component solutionLine(ScienceHudPresentation.SolutionRow row) {
        Component subsystem = row.hasSubsystem()
                ? Component.translatable(row.staleSubsystem()
                        ? "voidcraft.science.solution.subsystem_stale"
                        : "voidcraft.science.solution.subsystem")
                : Component.translatable("voidcraft.science.solution.whole_hull");
        return Component.translatable(
                "voidcraft.science.solution", permillePercent(row.qualityPermille()), row.ageTicks(), subsystem);
    }

    private Optional<BridgeReadoutProjection> currentReadout() {
        if (minecraft == null || minecraft.player == null) {
            return Optional.empty();
        }
        return VsClientShipTransforms.shipCarrying(minecraft.player)
                .flatMap(BridgeReadoutClientState::readout)
                .filter(BridgeReadoutProjection::available);
    }

    private static String keyOf(String prefix, String constant) {
        return prefix + "." + constant.toLowerCase(Locale.ROOT);
    }

    private static int permillePercent(int permille) {
        return permille / 10;
    }

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        renderBackground(graphics);
        super.render(graphics, mouseX, mouseY, partialTick);
        alertStrip.draw(graphics, minecraft, leftPos, topPos, imageWidth, imageHeight);
    }
}
