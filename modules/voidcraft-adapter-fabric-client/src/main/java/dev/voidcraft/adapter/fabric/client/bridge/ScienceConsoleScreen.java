package dev.voidcraft.adapter.fabric.client.bridge;

import dev.voidcraft.adapter.fabric.bridge.BridgeStationBlockEntity;
import dev.voidcraft.adapter.fabric.bridge.ScienceConsoleMenu;
import dev.voidcraft.adapter.fabric.bridge.ScienceFocusButtons;
import dev.voidcraft.adapter.fabric.bridge.TacticalAimButtons;
import dev.voidcraft.adapter.fabric.client.sensor.ContactPlotPanel;
import dev.voidcraft.adapter.fabric.client.sensor.ScienceClientState;
import dev.voidcraft.adapter.fabric.client.ship.ClientShipEngine;
import dev.voidcraft.adapter.fabric.client.ship.ClientShips;
import dev.voidcraft.client.bridge.AccessibilityConfig;
import dev.voidcraft.client.bridge.ConsolePalette;
import dev.voidcraft.client.bridge.ConsoleRowFlow;
import dev.voidcraft.client.bridge.ConsoleSpacing;
import dev.voidcraft.client.bridge.ConsoleSelectorLayout;
import dev.voidcraft.client.bridge.ConsoleState;
import dev.voidcraft.client.bridge.ConsoleTypography;
import dev.voidcraft.client.bridge.EngineeringConsoleLayout;
import dev.voidcraft.client.bridge.ScienceConsoleLayout;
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
import net.minecraft.client.gui.components.Tooltip;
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
 * ClientShipEngine#shipCarrying}); the contact/knowledge picture is this seat's own {@code
 * voidcraft:science} report ({@link ScienceClientState}), the same source {@code ScienceHud} reads,
 * present for any open station session regardless of role. The two are drawn from independent
 * sources deliberately, matching {@link ScienceStationProjection}'s own javadoc: the array list is
 * gated by role, the contact picture is not.
 *
 * <p><b>One selected array.</b> Issue #135 gave a ship one commandable primary sensor array; Issue
 * #272 (ADR-0071) lets the console select which, or all of them. The three mode buttons below always
 * apply to the selection the server holds for this console — never to whichever row a player happens
 * to be looking at — so there is still only one set of mode buttons here, not one per row. The keys
 * right of them ask the server to select the previous or next array, or to send the next mode to all
 * of them, and the selected row is marked from the console's synced status.
 */
public final class ScienceConsoleScreen extends AbstractContainerScreen<ScienceConsoleMenu> {

    private final ConsoleAlertStrip alertStrip = new ConsoleAlertStrip();

    private static final int PANEL_BORDER = 0xFF40FFC0;
    private static final int HEADING_COLOR = 0xFFA0FFE0;

    /** The panel's width: as wide as the smallest GUI a 1.20.1 client scales to (427) comfortably holds. */
    private static final int PANEL_WIDTH = ScienceConsoleLayout.WIDTH;

    /** What each row of text may use: the panel less its padding either side. */
    private static final int TEXT_WIDTH = PANEL_WIDTH - 2 * ConsoleSpacing.PANEL_PADDING;

    private static final int MAX_DISPLAY_ARRAYS = 2;

    /** Rows for contacts: a contact takes two, its headline and its facts, and the last may count the rest. */
    private int contactRows;
    /** The most rows one contact's scan and facts take under its headline. */
    private static final int MAX_DETAIL_ROWS = 2;

    private static final int HEADING_OFFSET = 8;
    private static final int SENSORS_LABEL_OFFSET = HEADING_OFFSET + 22;
    private static final int MODE_BUTTON_OFFSET = ScienceConsoleLayout.MODE_ROW_Y;
    private static final int BUTTON_HEIGHT = ScienceConsoleLayout.BUTTON_HEIGHT;
    private static final int ARRAYS_START_OFFSET = MODE_BUTTON_OFFSET + BUTTON_HEIGHT + ConsoleSpacing.GUTTER;
    private static final int ARRAYS_END_OFFSET =
            ARRAYS_START_OFFSET + MAX_DISPLAY_ARRAYS * ConsoleSpacing.ROW_HEIGHT;
    private static final int CONTACTS_LABEL_OFFSET = ARRAYS_END_OFFSET + ConsoleSpacing.SECTION_GAP;
    private static final int CONTACTS_START_OFFSET = CONTACTS_LABEL_OFFSET + ConsoleSpacing.ROW_HEIGHT;
    private static final String[] REGIONS = {
        "bow_lower", "bow_upper", "mid_lower", "mid_upper", "stern_lower", "stern_upper", "auto"
    };

    private int solutionOffset;
    private int focusRowOffset;
    private int markRowOffset;

    /**
     * @param menu the synced menu
     * @param inventory the viewing player's inventory
     * @param title the screen title
     */
    public ScienceConsoleScreen(ScienceConsoleMenu menu, Inventory inventory, Component title) {
        super(menu, inventory, Component.translatable("screen.voidcraft.science_console.title"));
        this.imageWidth = PANEL_WIDTH;
        this.inventoryLabelY = Integer.MIN_VALUE;
        this.titleLabelY = Integer.MIN_VALUE;
    }

    @Override
    protected void init() {
        contactRows = ScienceConsoleLayout.contactRows(height);
        solutionOffset = CONTACTS_START_OFFSET + contactRows * ConsoleSpacing.ROW_HEIGHT;
        focusRowOffset = solutionOffset + ConsoleSpacing.ROW_HEIGHT + ConsoleSpacing.GUTTER;
        markRowOffset = focusRowOffset + BUTTON_HEIGHT + ConsoleSpacing.GUTTER;
        imageHeight = markRowOffset + BUTTON_HEIGHT + ConsoleSpacing.GUTTER;
        super.init();
        int left = leftPos;
        int top = topPos;
        String[] modeKeys = {"voidcraft.science.sensor_mode.passive", "voidcraft.science.sensor_mode.active",
            "voidcraft.science.sensor_mode.focused"};
        int[] modeIds = {BridgeStationBlockEntity.BUTTON_SCIENCE_SENSOR_MODE_PASSIVE,
            BridgeStationBlockEntity.BUTTON_SCIENCE_SENSOR_MODE_ACTIVE,
            BridgeStationBlockEntity.BUTTON_SCIENCE_SENSOR_MODE_FOCUSED};
        for (int index = 0; index < modeKeys.length; index++) {
            EngineeringConsoleLayout.Rect rect = ScienceConsoleLayout.modeButton(index);
            addRenderableWidget(commandButton(left + rect.x(), top + rect.y(), rect.width(), modeKeys[index],
                    modeIds[index]));
        }
        selectPrevious = addRenderableWidget(selectorButton(SELECTOR.previous(), "voidcraft.console.select.previous",
                BridgeStationBlockEntity.BUTTON_SELECT_PREVIOUS));
        selectNext = addRenderableWidget(selectorButton(SELECTOR.next(), "voidcraft.console.select.next",
                BridgeStationBlockEntity.BUTTON_SELECT_NEXT));
        applyAll = addRenderableWidget(selectorButton(SELECTOR.applyAll(), "voidcraft.console.apply_all.off",
                BridgeStationBlockEntity.BUTTON_APPLY_ALL));
        applyAll.setTooltip(Tooltip.create(Component.translatable("voidcraft.science.apply_all.tooltip")));
        for (int index = 0; index < REGIONS.length; index++) {
            var rect = ScienceConsoleLayout.focusButton(index, focusRowOffset);
            String key = "voidcraft.science.focus." + REGIONS[index];
            Button focus = addRenderableWidget(commandButton(left + rect.x(), top + rect.y(), rect.width(), key,
                    ScienceFocusButtons.FIRST + index));
            focus.setTooltip(Tooltip.create(Component.translatable(key + ".tooltip")));
        }
        String[] markKeys = {"voidcraft.science.mark.next", "voidcraft.science.mark.clear"};
        String[] markTips = {"voidcraft.science.mark.next.tooltip", "voidcraft.science.mark.clear.tooltip"};
        int[] markIds = {TacticalAimButtons.SCIENCE_MARK_NEXT, TacticalAimButtons.SCIENCE_MARK_CLEAR};
        for (int index = 0; index < markKeys.length; index++) {
            EngineeringConsoleLayout.Rect rect = ScienceConsoleLayout.markButton(index, markRowOffset);
            Button mark = addRenderableWidget(commandButton(left + rect.x(), top + rect.y(), rect.width(),
                    markKeys[index], markIds[index]));
            mark.setTooltip(Tooltip.create(Component.translatable(markTips[index])));
        }
    }

    /** The array selection keys (Issue #272), right of the mode buttons on their row. */
    private static final ConsoleSelectorLayout SELECTOR = ScienceConsoleLayout.SELECTOR;

    private Button selectPrevious;
    private Button selectNext;
    private Button applyAll;

    private Button selectorButton(EngineeringConsoleLayout.Rect rect, String translationKey, int buttonId) {
        Button button = commandButton(leftPos + rect.x(), topPos + rect.y(), rect.width(), translationKey, buttonId);
        if (buttonId != BridgeStationBlockEntity.BUTTON_APPLY_ALL) {
            button.setTooltip(Tooltip.create(Component.translatable("voidcraft.science.select.tooltip")));
        }
        return button;
    }

    /**
     * The selected array, of how many, and whether the next mode goes to all of them — as the server's
     * synced status says. Right-aligned on the Sensors row, above the keys that move it.
     */
    private void drawSelection(GuiGraphics graphics) {
        int selected = menu.status(BridgeStationBlockEntity.SCI_IDX_SELECTED);
        int count = menu.status(BridgeStationBlockEntity.SCI_IDX_COUNT);
        boolean all = menu.status(BridgeStationBlockEntity.SCI_IDX_APPLY_ALL) != 0;
        selectPrevious.active = count > 1;
        selectNext.active = count > 1;
        applyAll.active = count > 1 || all;
        applyAll.setMessage(Component.translatable(all ? "voidcraft.console.apply_all.on"
                : "voidcraft.console.apply_all.off"));
        Component label = count == 0
                ? Component.translatable("voidcraft.science.selected.none")
                : Component.translatable("voidcraft.science.selected", selected, count);
        int right = leftPos + PANEL_WIDTH - ConsoleSpacing.PANEL_PADDING;
        ConsoleChrome.text(graphics, font, ConsoleTypography.LABEL, label, right - font.width(label),
                topPos + SENSORS_LABEL_OFFSET);
    }

    private Button commandButton(int x, int y, int width, String translationKey, int buttonId) {
        return ConsoleButton.command(Component.translatable(translationKey), b -> {
            if (minecraft != null && minecraft.gameMode != null) {
                minecraft.gameMode.handleInventoryButtonClick(menu.containerId, buttonId);
            }
        }).bounds(x, y, width, BUTTON_HEIGHT).accent(0x40FFC0).build();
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
        HoloChrome.radar(graphics, leftPos + imageWidth - 18, topPos + 12, 7, PANEL_BORDER);
        // The two sections as cards of glass: the arrays and their modes, then the contacts and the solution.
        int cardWidth = imageWidth - 2 * ConsoleSpacing.PANEL_PADDING + 8;
        HoloChrome.card(graphics, font, left - 4, topPos + SENSORS_LABEL_OFFSET - 4, cardWidth,
                ARRAYS_END_OFFSET - SENSORS_LABEL_OFFSET + 6, null, PANEL_BORDER);
        HoloChrome.card(graphics, font, left - 4, topPos + CONTACTS_LABEL_OFFSET - 4, cardWidth,
                solutionOffset + ConsoleSpacing.ROW_HEIGHT - CONTACTS_LABEL_OFFSET + 6, null, PANEL_BORDER);

        ConsoleChrome.text(graphics, font, ConsoleTypography.LABEL,
                Component.translatable("voidcraft.science.sensors"), left, topPos + SENSORS_LABEL_OFFSET);
        drawSelection(graphics);

        Optional<ScienceStationProjection> science = readout
                .map(BridgeReadoutProjection::science)
                .filter(ScienceStationProjection::present);
        int selectedArray = menu.status(BridgeStationBlockEntity.SCI_IDX_SELECTED);
        boolean allArrays = menu.status(BridgeStationBlockEntity.SCI_IDX_APPLY_ALL) != 0;
        int arrayCount = menu.status(BridgeStationBlockEntity.SCI_IDX_COUNT);
        List<Component> arrayLines = science
                .map(detail -> arrayLinesOf(detail, allArrays,
                        detail.arrays().size() == arrayCount ? selectedArray : 0))
                .orElseGet(List::of);
        drawCappedRows(graphics, arrayLines, Component.translatable("voidcraft.science.no_arrays"),
                MAX_DISPLAY_ARRAYS, left, topPos + ARRAYS_START_OFFSET);

        Optional<ScienceProjection> ownReport = ScienceClientState.current();
        List<ScienceHudPresentation.ContactRow> contacts =
                ownReport.map(ScienceHudPresentation::rowsOf).orElseGet(List::of);
        ConsoleChrome.text(graphics, font, ConsoleTypography.LABEL,
                Component.translatable("voidcraft.console.label_value_plain",
                        Component.translatable("voidcraft.science.contacts"), contacts.size()),
                left, topPos + CONTACTS_LABEL_OFFSET);
        // The rows on the left, each led by its contact's mark in its relation's colour, as every holographic
        // Tactical surface marks it; the target card on the right (Issue #505).
        // The card only while there is a target to show (this seat's, or the ship's Tactical target): otherwise the
        // rows keep the section's whole width.
        decodeMarks(ownReport.orElse(null));
        Optional<ClientHoloFrame.Source> card = minecraft == null ? Optional.empty()
                : ScienceTargetCard.source(minecraft);
        int rowsWidth = TEXT_WIDTH - GLYPH_WIDTH - (card.isPresent() ? ScienceTargetCard.WIDTH + CARD_GAP : 0);
        List<List<Component>> contactEntries = contacts.stream().map(row -> contactLines(row, rowsWidth)).toList();
        drawContactRows(graphics, contacts, contactEntries, accessibility, left, topPos + CONTACTS_START_OFFSET,
                rowsWidth);
        if (card.isPresent() && minecraft != null) {
            ScienceTargetCard.draw(graphics, minecraft, left + TEXT_WIDTH - ScienceTargetCard.WIDTH + 4,
                    topPos + CONTACTS_LABEL_OFFSET - 3, solutionOffset - CONTACTS_LABEL_OFFSET + 1, accessibility,
                    card.get());
        }

        Optional<ScienceHudPresentation.SolutionRow> solution =
                ownReport.flatMap(ScienceHudPresentation::solutionRowOf);
        var focus = menu.scanFocus();
        if (focus.isPresent()) {
            String region = REGIONS[focus.get().area().ordinal()];
            String phase = focus.get().phase().name().toLowerCase(java.util.Locale.ROOT);
            Component line = Component.translatable("voidcraft.science.focus." + phase,
                    Component.translatable("voidcraft.science.focus." + region));
            ConsoleChrome.text(graphics, font, ConsoleTypography.LABEL, fitted(line), left, topPos + solutionOffset);
        } else if (solution.isPresent()) {
            ConsoleChrome.text(graphics, font, ConsoleTypography.LABEL,
                    fitted(solutionLine(solution.get())), left, topPos + solutionOffset);
        }
    }

    /**
     * The array rows, the ones the mode keys command marked: the selected one, or every one when the
     * console applies to all. A row is marked only when the readout lists the same arrays the console
     * counts, so a mark never lands on the wrong row.
     */
    private static List<Component> arrayLinesOf(ScienceStationProjection detail, boolean all, int selected) {
        List<ScienceStationProjection.SensorArrayRow> rows = detail.arrays();
        return IntStream.range(0, rows.size())
                .<Component>mapToObj(index -> {
                    Component name = Component.translatable("voidcraft.science.array", index + 1);
                    boolean marked = selected > 0 && (all || index + 1 == selected);
                    return Component.translatable("voidcraft.console.label_value",
                            marked ? Component.translatable("voidcraft.science.array.selected", name) : name,
                            Component.translatable(keyOf("voidcraft.science.sensor_mode",
                                    rows.get(index).mode().name())));
                })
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

    /** The room between the contact rows and the target card. */
    private static final int CARD_GAP = 6;
    /** The room each contact row keeps on its left for its contact's mark. */
    private static final int GLYPH_WIDTH = 9;

    private ScienceProjection marksDecoded;
    private dev.voidcraft.client.hud.OverlayContacts marks = dev.voidcraft.client.hud.OverlayContacts.EMPTY;

    /**
     * The contact rows, flowed as before into the section's rows, each contact's headline led by its mark: the
     * console's triangle, square, diamond or circle for its disclosed relation, in that relation's colour, the
     * designated one ringed. The relation is the report's own, decoded as every Tactical surface decodes it.
     */
    private void drawContactRows(GuiGraphics graphics, List<ScienceHudPresentation.ContactRow> contacts,
            List<List<Component>> entries, AccessibilityConfig config, int x, int y, int width) {
        if (entries.isEmpty()) {
            ConsoleChrome.text(graphics, font, ConsoleTypography.LABEL,
                    Component.translatable("voidcraft.science.no_contacts"), x, y);
            return;
        }
        List<List<String>> text = entries.stream()
                .map(entry -> entry.stream().map(Component::getString).toList())
                .toList();
        List<String> rows = ConsoleRowFlow.flow(text, contactRows, width, measure(),
                left -> Component.translatable("voidcraft.console.more_rows", left).getString());
        double unit = minecraft == null ? 1.0 : minecraft.getWindow().getGuiScale();
        HoloPen pen = new HoloPen(graphics, font, unit, unit);
        try {
            for (int i = 0; i < rows.size(); i++) {
                String row = rows.get(i);
                int rowY = y + i * ConsoleSpacing.ROW_HEIGHT;
                int owner = headlineOf(row, text);
                int colour = ConsolePalette.TEXT_PRIMARY;
                if (owner >= 0) {
                    dev.voidcraft.client.hud.OverlayContact mark = markOf(contacts.get(owner));
                    dev.voidcraft.model.sensor.IffRelation relation = mark == null ? null
                            : mark.relation().orElse(null);
                    int rgb = ConsolePalette.stateArgb(relation == null ? ConsoleState.UNKNOWN_AFFILIATION
                            : dev.voidcraft.client.hud.TacticalOverlay.colourStateOf(relation), config) & 0xFFFFFF;
                    colour = 0xFF000000 | rgb;
                    pen.additive();
                    HoloSolids.glyph(pen, x + 3, rowY + 3.5, 3.2, TacticalHoloFrame.relationShape(relation), rgb, 1.0);
                    if (mark != null && mark.selected()) {
                        pen.ring(x + 3, rowY + 3.5, 5.2, HoloPen.VIOLET, 0.9, 0.8);
                    }
                }
                pen.flush();
                ConsoleChrome.text(graphics, font, ConsoleTypography.LABEL, Component.literal(row), x + GLYPH_WIDTH,
                        rowY, owner >= 0 ? colour : ConsolePalette.TEXT_INFO);
            }
        } finally {
            pen.reset();
        }
    }

    /** Decodes the report's contacts once a report, as every Tactical surface decodes them. */
    private void decodeMarks(ScienceProjection report) {
        if (report != marksDecoded) {
            marksDecoded = report;
            marks = report == null ? dev.voidcraft.client.hud.OverlayContacts.EMPTY
                    : dev.voidcraft.client.hud.OverlayContacts.of(report);
        }
    }

    /** @return which contact a flowed row is the headline of, or -1 for a fact row or the count of the rest */
    private static int headlineOf(String row, List<List<String>> entries) {
        String stem = row.endsWith(ConsoleRowFlow.ELLIPSIS)
                ? row.substring(0, row.length() - ConsoleRowFlow.ELLIPSIS.length()) : row;
        for (int index = 0; index < entries.size(); index++) {
            String headline = entries.get(index).get(0);
            if (!stem.isEmpty() && (row.equals(headline) || headline.startsWith(stem))) {
                return index;
            }
        }
        return -1;
    }

    private dev.voidcraft.client.hud.OverlayContact markOf(ScienceHudPresentation.ContactRow row) {
        for (dev.voidcraft.client.hud.OverlayContact contact : marks.contacts()) {
            if (contact.token().equals(row.token())) {
                return contact;
            }
        }
        return null;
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
    private List<Component> contactLines(ScienceHudPresentation.ContactRow row, int textWidth) {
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
            if (font.width(Component.translatable("voidcraft.science.contact.facts", candidate)) <= textWidth) {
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
        return ClientShips.engine().shipCarrying(minecraft.player)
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
        drawEnvironment(graphics);
    }

    /** ENV-F9: the sample her sensors can read, under the panel; nothing without a working array. */
    private void drawEnvironment(GuiGraphics graphics) {
        int[] words = new int[dev.voidcraft.model.environment.EnvironmentReadout.WORDS];
        for (int i = 0; i < words.length; i++) {
            words[i] = menu.status(BridgeStationBlockEntity.SCI_IDX_ENVIRONMENT + i);
        }
        int y = topPos + imageHeight + 16;
        for (var line : dev.voidcraft.client.environment.EnvironmentConsoleLines.of(words)) {
            String text = Component.translatable(line.key(), line.args().toArray()).getString();
            int colour = line.severity() >= 3 ? 0xFFFF4040 : line.severity() >= 1 ? 0xFFFFB000 : 0xFF7FE6FF;
            graphics.fill(leftPos, y - 2, leftPos + font.width(text) + 6, y + font.lineHeight + 1, 0xC0001020);
            graphics.drawString(font, text, leftPos + 3, y, colour);
            y += font.lineHeight + 3;
        }
    }
}
