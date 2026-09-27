package dev.voidcraft.adapter.fabric.client.bridge;

import dev.voidcraft.adapter.fabric.bridge.BridgeStationBlockEntity;
import dev.voidcraft.adapter.fabric.bridge.ScienceConsoleMenu;
import dev.voidcraft.adapter.fabric.client.sensor.ContactPlotPanel;
import dev.voidcraft.adapter.fabric.client.sensor.ScienceClientState;
import dev.voidcraft.adapter.vs.client.shield.VsClientShipTransforms;
import dev.voidcraft.client.bridge.AccessibilityConfig;
import dev.voidcraft.client.bridge.ConsolePalette;
import dev.voidcraft.client.bridge.ConsoleRowFlow;
import dev.voidcraft.client.bridge.ConsoleSpacing;
import dev.voidcraft.client.bridge.ConsoleState;
import dev.voidcraft.client.bridge.ConsoleTypography;
import dev.voidcraft.client.sensor.ScienceHudPresentation;
import dev.voidcraft.contract.bridge.BridgeReadoutProjection;
import dev.voidcraft.contract.bridge.ScienceStationProjection;
import dev.voidcraft.contract.sensor.ScanProgressProjection;
import dev.voidcraft.contract.sensor.ScienceProjection;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.stream.IntStream;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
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

    /** The panel's width: as wide as the smallest GUI a 1.20.1 client scales to (427) comfortably holds. */
    private static final int PANEL_WIDTH = 340;

    /** What each row of text may use: the panel less its padding either side. */
    private static final int TEXT_WIDTH = PANEL_WIDTH - 2 * ConsoleSpacing.PANEL_PADDING;

    private static final int MAX_DISPLAY_ARRAYS = 2;

    /** Rows for contacts: a contact takes two, its headline and its facts, and the last may count the rest. */
    private static final int MAX_CONTACT_ROWS = 7;
    /** The most rows one contact's scan and facts take under its headline. */
    private static final int MAX_DETAIL_ROWS = 2;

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
            CONTACTS_START_OFFSET + MAX_CONTACT_ROWS * ConsoleSpacing.ROW_HEIGHT;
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
        this.imageWidth = PANEL_WIDTH;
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
        return ConsoleButton.command(Component.translatable(translationKey), b -> {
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
        List<List<Component>> contactEntries = contacts.stream().map(this::contactLines).toList();
        drawFlowedRows(graphics, contactEntries, Component.translatable("voidcraft.science.no_contacts"),
                MAX_CONTACT_ROWS, left, topPos + CONTACTS_START_OFFSET);

        Optional<ScienceHudPresentation.SolutionRow> solution =
                ownReport.flatMap(ScienceHudPresentation::solutionRowOf);
        if (solution.isPresent()) {
            ConsoleChrome.text(graphics, font, ConsoleTypography.LABEL,
                    fitted(solutionLine(solution.get())), left, topPos + SOLUTION_OFFSET);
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
     * Draws up to {@code maxRows} one-line entries starting at {@code y}; see {@link #drawFlowedRows}.
     */
    private void drawCappedRows(
            GuiGraphics graphics, List<Component> lines, Component emptyMessage, int maxRows, int x, int y) {
        drawFlowedRows(graphics, lines.stream().map(List::of).toList(), emptyMessage, maxRows, x, y);
    }

    /**
     * Draws entries of one or more lines into {@code maxRows} rows starting at {@code y}, laid out by
     * {@link ConsoleRowFlow}: no row wider than the panel, entries whole, and a count of the rest in
     * the last row when they do not all fit. The section always takes exactly {@code maxRows} rows
     * whatever it drew, so the fixed layout below it never drifts with how much data arrived this
     * tick. An empty list draws {@code emptyMessage} in the first row instead.
     */
    private void drawFlowedRows(
            GuiGraphics graphics, List<List<Component>> entries, Component emptyMessage, int maxRows, int x, int y) {
        if (entries.isEmpty()) {
            ConsoleChrome.text(graphics, font, ConsoleTypography.LABEL, emptyMessage, x, y);
            return;
        }
        List<List<String>> text = entries.stream()
                .map(entry -> entry.stream().map(Component::getString).toList())
                .toList();
        List<String> rows = ConsoleRowFlow.flow(text, maxRows, TEXT_WIDTH, measure(),
                left -> Component.translatable("voidcraft.console.more_rows", left).getString());
        for (int i = 0; i < rows.size(); i++) {
            ConsoleChrome.text(graphics, font, ConsoleTypography.LABEL, Component.literal(rows.get(i)),
                    x, y + i * ConsoleSpacing.ROW_HEIGHT);
        }
    }

    private Component fitted(Component line) {
        return Component.literal(ConsoleRowFlow.fit(line.getString(), TEXT_WIDTH, measure()));
    }

    private ConsoleRowFlow.Measure measure() {
        return new ConsoleRowFlow.Measure() {
            @Override
            public int width(String text) {
                return font.width(text);
            }

            @Override
            public String cut(String text, int width) {
                return font.plainSubstrByWidth(text, width);
            }
        };
    }

    /**
     * One contact's lines: a headline (token, confidence, age, how tight its position fix is), then
     * the scan tier and what the scan has established about it, packed into as few rows as the panel
     * width allows and cut with an ellipsis past {@link #MAX_DETAIL_ROWS}. {@link
     * ScienceHudPresentation} hands back rows, not formatted text, for each surface to word for itself.
     */
    private List<Component> contactLines(ScienceHudPresentation.ContactRow row) {
        Component fix = row.uncertaintyBandCount() == ScanProgressProjection.DEFAULT_UNCERTAINTY_BANDS
                ? Component.translatable(
                        keyOf("voidcraft.tactical.uncertainty", Integer.toString(row.uncertaintyBand())))
                : Component.translatable("voidcraft.tactical.band",
                        row.uncertaintyBand() + 1, row.uncertaintyBandCount());
        Component headline = Component.translatable(
                "voidcraft.science.contact",
                row.token().value(),
                permillePercent(row.confidencePermille()),
                Math.round(row.ageTicks() / 2.0) / 10.0,
                fix);
        Component tier = Component.translatable(keyOf("voidcraft.science.tier", row.tier().name()));
        Component scan = row.tier() == row.deepestReachable()
                ? tier
                : Component.translatable("voidcraft.science.scan.progress", tier,
                        Component.translatable(keyOf("voidcraft.science.tier", row.deepestReachable().name())),
                        permillePercent(row.progressPermille()));
        // Each fact in words, as the tactical plot words it: a field's name and the value exactly as
        // disclosed, never a unit or a guess.
        List<Component> parts = new ArrayList<>();
        parts.add(scan);
        row.disclosed().forEach(fact -> parts.add(ContactPlotPanel.factOf(fact)));
        List<MutableComponent> detail = new ArrayList<>();
        MutableComponent line = Component.empty().append(parts.get(0));
        for (Component part : parts.subList(1, parts.size())) {
            MutableComponent candidate = line.copy()
                    .append(Component.translatable(ContactPlotPanel.FACT_SEPARATOR_KEY))
                    .append(part);
            if (font.width(Component.translatable("voidcraft.science.contact.facts", candidate)) <= TEXT_WIDTH) {
                line = candidate;
            } else {
                detail.add(line);
                line = Component.empty().append(part);
            }
        }
        detail.add(line);
        List<Component> lines = new ArrayList<>();
        lines.add(headline);
        int kept = Math.min(detail.size(), MAX_DETAIL_ROWS);
        for (int index = 0; index < kept; index++) {
            boolean cut = index == kept - 1 && detail.size() > kept;
            lines.add(Component.translatable("voidcraft.science.contact.facts", cut
                    ? Component.translatable("voidcraft.plot.facts_more", detail.get(index))
                    : detail.get(index)));
        }
        return lines;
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
