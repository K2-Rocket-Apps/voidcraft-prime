package dev.voidcraft.adapter.fabric.client.match;

import dev.voidcraft.adapter.fabric.client.bridge.HoloButton;
import dev.voidcraft.client.match.MatchResultsLayout;
import dev.voidcraft.client.match.MatchResultsLayout.Rect;
import dev.voidcraft.client.match.MatchResultsPresentation;
import dev.voidcraft.client.match.MatchResultsPresentation.Page;
import dev.voidcraft.client.match.MatchResultsPresentation.Row;
import dev.voidcraft.client.match.MatchResultsPresentation.TableRow;
import dev.voidcraft.contract.match.MatchResultsProjection;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import org.lwjgl.glfw.GLFW;

/** A game result: outcome and MVP cards, team-accented tables, and selectable exact statistical details. */
public final class MatchResultsScreen extends Screen {
    private static final int TEXT = 0xFFF0F5FF;
    private static final int DIM = 0xFFA6B3CC;
    private static final int ACCENT = MatchHudChrome.CYAN;
    private static final int TEAM_B = MatchHudChrome.VIOLET;
    private static final String PREFIX = "voidcraft.match.results.";
    private final MatchResultsProjection result;
    private final MatchResultsPresentation.Summary summary;
    private final String verdict;
    private final List<TextBounds> drawnText = new ArrayList<>();
    private Page page = Page.SUMMARY;
    private List<Row> rows = List.of();
    private List<TableRow> table = List.of();
    private int selected;
    private int firstRow;
    private boolean details;
    private MatchResultsLayout layout;
    private HoloButton previous;
    private HoloButton next;
    private HoloButton inspect;

    public MatchResultsScreen(MatchResultsProjection result) {
        this(result, MatchResultsPresentation.viewerSide(result, Minecraft.getInstance().getUser().getName()));
    }

    public MatchResultsScreen(MatchResultsProjection result, int viewerSide) {
        super(Component.translatable(PREFIX + "title"));
        this.result = Objects.requireNonNull(result, "result");
        this.summary = MatchResultsPresentation.summary(result);
        this.verdict = MatchResultsPresentation.verdict(result, viewerSide);
    }

    @Override
    protected void init() {
        clearWidgets();
        relayout();
        previous = null;
        next = null;
        inspect = null;
        for (Page option : Page.values()) {
            Rect tab = layout.tabs().get(option.ordinal());
            addRenderableWidget(HoloButton.holo(Component.translatable(PREFIX
                            + option.name().toLowerCase(Locale.ROOT)), button -> showPage(option))
                    .bounds(tab.x(), tab.y(), tab.width(), tab.height()).accent(TEAM_B).build()
                    .selected(option == page));
        }
        if (page != Page.SUMMARY) {
            var controls = layout.pageControls();
            previous = addRenderableWidget(HoloButton.holo(Component.literal("<"),
                    button -> scroll(-layout.visibleRows())).bounds(controls.get(0).x(), controls.get(0).y(),
                            controls.get(0).width(), controls.get(0).height()).build());
            next = addRenderableWidget(HoloButton.holo(Component.literal(">"),
                    button -> scroll(layout.visibleRows())).bounds(controls.get(1).x(), controls.get(1).y(),
                            controls.get(1).width(), controls.get(1).height()).build());
            inspect = addRenderableWidget(HoloButton.holo(Component.translatable(PREFIX
                            + (details ? "back" : "details")), button -> {
                                if (details) { showPage(page); } else { showDetails(selected); }
                            }).bounds(controls.get(2).x(), controls.get(2).y(),
                                    controls.get(2).width(), controls.get(2).height())
                    .tooltip(Tooltip.create(Component.translatable(PREFIX + "details_hint"))).build());
            updateKeys();
        }
        Rect close = layout.closeButton();
        addRenderableWidget(HoloButton.holo(Component.translatable("gui.done"), button -> onClose())
                .bounds(close.x(), close.y(), close.width(), close.height()).build());
    }

    private void relayout() {
        layout = page == Page.SUMMARY || details ? MatchResultsLayout.of(width, height, rowCount(), firstRow)
                : MatchResultsLayout.table(width, height, rowCount(), firstRow);
        firstRow = layout.firstRow();
    }

    public void showPage(Page wanted) {
        if (wanted != page) { selected = 0; }
        page = Objects.requireNonNull(wanted, "page");
        details = false;
        rows = List.of();
        table = MatchResultsPresentation.table(result, page);
        firstRow = selected;
        if (minecraft != null) { init(); }
    }

    /** Opens a selected public ship/crew row; no game command is sent. */
    public void showDetails(int index) {
        if (page == Page.SUMMARY || index < 0 || index >= table.size()) { return; }
        selected = index;
        details = true;
        rows = MatchResultsPresentation.details(result, page, selected);
        firstRow = 0;
        if (minecraft != null) { init(); }
    }

    public Page page() { return page; }
    public boolean isDetailView() { return details; }

    public void scroll(int delta) {
        firstRow = (int) Math.max(0L, Math.min((long) firstRow + delta,
                Math.max(0, rowCount() - layout.visibleRows())));
        relayout();
        if (!details && !table.isEmpty()) {
            selected = Math.max(firstRow, Math.min(firstRow + layout.visibleRows() - 1, selected));
        }
        updateKeys();
    }

    private void updateKeys() {
        if (page != Page.SUMMARY && previous != null) {
            previous.active = firstRow > 0;
            next.active = firstRow + layout.visibleRows() < rowCount();
            inspect.active = details || !table.isEmpty();
        }
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double delta) {
        if (page == Page.SUMMARY) { return false; }
        scroll(delta > 0 ? -3 : delta < 0 ? 3 : 0);
        return true;
    }

    @Override
    public boolean mouseClicked(double x, double y, int button) {
        if (button == 0 && page != Page.SUMMARY && !details && x >= layout.left() + 8
                && x < layout.left() + layout.width() - 8 && y >= layout.rowsTop()
                && y < layout.rowsTop() + layout.visibleRows() * layout.rowHeight()) {
            selected = layout.firstRow() + (int) (y - layout.rowsTop()) / layout.rowHeight();
            return true;
        }
        return super.mouseClicked(x, y, button);
    }

    @Override
    public boolean keyPressed(int key, int scanCode, int modifiers) {
        if (page != Page.SUMMARY) {
            if (!details && (key == GLFW.GLFW_KEY_ENTER || key == GLFW.GLFW_KEY_KP_ENTER)) {
                showDetails(selected);
                return true;
            }
            if (details && key == GLFW.GLFW_KEY_BACKSPACE) { showPage(page); return true; }
            if (!details && (key == GLFW.GLFW_KEY_UP || key == GLFW.GLFW_KEY_DOWN) && !table.isEmpty()) {
                selected = Math.max(0, Math.min(table.size() - 1, selected + (key == GLFW.GLFW_KEY_UP ? -1 : 1)));
                if (selected < firstRow) { scroll(selected - firstRow); }
                if (selected >= firstRow + layout.visibleRows()) {
                    scroll(selected - firstRow - layout.visibleRows() + 1);
                }
                return true;
            }
            switch (key) {
                case GLFW.GLFW_KEY_PAGE_UP -> scroll(-layout.visibleRows());
                case GLFW.GLFW_KEY_PAGE_DOWN -> scroll(layout.visibleRows());
                case GLFW.GLFW_KEY_UP -> scroll(-1);
                case GLFW.GLFW_KEY_DOWN -> scroll(1);
                case GLFW.GLFW_KEY_HOME -> {
                    if (!details) { selected = 0; }
                    scroll(-rowCount());
                }
                case GLFW.GLFW_KEY_END -> {
                    if (!details) { selected = Math.max(0, table.size() - 1); }
                    scroll(rowCount());
                }
                default -> { return super.keyPressed(key, scanCode, modifiers); }
            }
            return true;
        }
        return super.keyPressed(key, scanCode, modifiers);
    }

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        drawnText.clear();
        MatchHudChrome.frame(graphics, layout, width, height);
        draw(graphics, tr("hud_brand", Component.translatable(PREFIX + "hud_title").getString()),
                layout.left() + 10, layout.top() + 8, layout.width() - 98, ACCENT);
        drawCentered(graphics, verdict, layout.left() + layout.width() - 78, layout.top() + 8, 68,
                verdict.equals("DEFEAT") ? 0xFFFF93C1 : TEXT, 1.0f);
        String caption = details ? table.get(selected).name()
                : tr("hud_caption", MatchResultsPresentation.mode(result), result.ships().size(),
                        result.actors().size());
        draw(graphics, caption, layout.left() + 10, layout.top() + 22, layout.width() - 20, DIM);
        if (page == Page.SUMMARY) { summary(graphics); }
        else if (details) { detailRows(graphics); }
        else { tableRows(graphics); }
        String progress = page == Page.SUMMARY ? Component.translatable(PREFIX + "hud_final").getString()
                : Component.translatable(PREFIX + "hud_scroll", rowCount() == 0 ? 0 : firstRow + 1,
                        firstRow + layout.visibleRows(), rowCount()).getString();
        int progressLeft = layout.left() + (page == Page.SUMMARY ? 10 : 152);
        draw(graphics, progress, progressLeft, layout.footerTop() + 6,
                layout.left() + layout.width() - 10 - progressLeft, DIM);
        super.render(graphics, mouseX, mouseY, partialTick);
        for (TextBounds text : drawnText) {
            if (mouseX >= text.x() && mouseX < text.x() + text.maximumWidth()
                    && mouseY >= text.y() && mouseY < text.y() + text.height()
                    && (!text.text().equals(text.fullText()) || text.fullText().contains("crew share"))) {
                String tooltip = text.fullText().contains("crew share")
                        ? Component.translatable(PREFIX + "share_hint").getString() : text.fullText();
                graphics.renderTooltip(font, font.split(Component.literal(tooltip), Math.min(300, width - 24)),
                        mouseX, mouseY);
                break;
            }
        }
    }

    private void summary(GuiGraphics graphics) {
        Rect outcome = layout.outcomeCard();
        boolean wide = layout.summaryWide();
        MatchHudChrome.hero(graphics, outcome, wide, TEAM_B);
        int heroY = wide ? outcome.y() + outcome.height() / 2 - 24 : outcome.y() + 6;
        drawCentered(graphics, verdict, outcome.x() + 10, heroY, outcome.width() - 20, TEXT,
                wide ? 2.0f : 1.65f);
        String statement = summary.winner() < 0 ? Component.translatable(PREFIX + "no_winner").getString()
                : summary.headline();
        drawCentered(graphics, statement, outcome.x() + 10, heroY + (wide ? 24 : 17),
                outcome.width() - 20, ACCENT, 1.0f);
        if (wide) {
            drawCentered(graphics, Component.translatable(PREFIX + "debrief").getString(), outcome.x() + 10,
                    outcome.y() + 10, outcome.width() - 20, DIM, 1.0f);
        }
        drawCentered(graphics, summary.reason(), outcome.x() + 6, outcome.bottom() - 13,
                outcome.width() - 12, DIM, 1.0f);
        var teamCards = layout.teamCards();
        for (int index = 0; index < 2; index++) {
            var team = summary.teams().get(index);
            Rect rect = teamCards.get(index);
            int color = team.side() == 0 ? ACCENT : TEAM_B;
            MatchHudChrome.panel(graphics, rect, color);
            team(graphics, team, rect, color, wide);
        }
        var awardCards = layout.awardCards();
        for (int index = 0; index < 4; index++) {
            var award = summary.awards().get(index);
            Rect rect = awardCards.get(index);
            MatchHudChrome.panel(graphics, rect, index % 2 == 0 ? ACCENT : TEAM_B);
            draw(graphics, Component.translatable(award.label()).getString(), rect.x() + 7, rect.y() + (wide ? 6 : 3),
                    rect.width() - 14, index % 2 == 0 ? ACCENT : TEAM_B);
            draw(graphics, award.actorIndex() < 0 ? Component.translatable(PREFIX + "no_award").getString()
                    : award.name(), rect.x() + 7, rect.y() + (wide ? 22 : 14), rect.width() - 14, TEXT);
            if (wide && award.actorIndex() >= 0) {
                var totals = result.actors().get(award.actorIndex()).totals();
                String detail = index < 2 ? tr("kills_assists", totals.kills(), totals.assists())
                        : Component.translatable(PREFIX + "repairs").getString() + " " + totals.repairs();
                draw(graphics, detail, rect.x() + 7, rect.y() + 39, rect.width() - 14, DIM);
            }
        }
    }

    private void team(GuiGraphics graphics, MatchResultsPresentation.Team team, Rect rect, int color, boolean wide) {
        String name = Component.translatable(PREFIX + (team.side() == 0 ? "side_a" : "side_b")).getString();
        String state = result.outcome().equals("DRAW") ? "DRAW" : summary.winner() < 0 ? ""
                : summary.winner() == team.side() ? "VICTORY" : "DEFEAT";
        draw(graphics, name + (state.isEmpty() ? "" : " · " + state), rect.x() + 6, rect.y() + 4,
                rect.width() - 12, color);
        var totals = team.totals();
        if (!wide) {
            value(graphics, tr("kills_assists", MatchResultsPresentation.compact(totals.kills()),
                            MatchResultsPresentation.compact(totals.assists())),
                    tr("team_kills_tip", team.ships(), totals.kills(), totals.assists()),
                    rect.x() + 6, rect.y() + 15, rect.width() - 12, TEXT, 1.0f);
            value(graphics, tr("team_damage", MatchResultsPresentation.compact(totals.shieldDealt()),
                            MatchResultsPresentation.compact(totals.hullDealt())),
                    tr("team_damage_tip", totals.shieldDealt(), totals.hullDealt()),
                    rect.x() + 6, rect.y() + 26, rect.width() - 12, DIM, 1.0f);
            return;
        }
        long operational = result.ships().stream().filter(ship -> ship.side() == team.side()
                && ship.status().equals("OPERATIONAL")).count();
        draw(graphics, tr("team_hulls", team.ships(), operational), rect.x() + 6,
                rect.y() + 18, rect.width() - 12, DIM);
        int slot = (rect.width() - 12) / 3;
        long[] scores = {totals.kills(), totals.assists(), totals.repairs()};
        String[] labels = {"label_kills", "label_assists", "label_repairs"};
        for (int index = 0; index < scores.length; index++) {
            int x = rect.x() + 6 + index * slot;
            String label = tr(labels[index]);
            // Narrow wide-layout panels fall back to the short form instead of clipping the label.
            draw(graphics, font.width(label) <= slot - 2 ? label : tr(labels[index] + "_short"), x,
                    rect.y() + 39, slot - 2, DIM);
            value(graphics, MatchResultsPresentation.compact(scores[index]), Long.toString(scores[index]),
                    x, rect.y() + 53, slot - 2, TEXT, 1.2f);
        }
        numberBlock(graphics, tr("label_shield_damage"), totals.shieldDealt(), rect, 78, color);
        numberBlock(graphics, tr("label_hull_damage"), totals.hullDealt(), rect, 111, TEXT);
        long shots = MatchResultsPresentation.shots(totals);
        long hits = MatchResultsPresentation.hits(totals);
        draw(graphics, tr("label_shots_hits"), rect.x() + 6, rect.bottom() - 29, rect.width() - 12, DIM);
        value(graphics, MatchResultsPresentation.compact(shots) + " / " + MatchResultsPresentation.compact(hits),
                shots + " / " + hits, rect.x() + 6, rect.bottom() - 15, rect.width() - 12, TEXT, 1.0f);
    }

    private void numberBlock(GuiGraphics graphics, String label, long number, Rect rect, int y, int color) {
        draw(graphics, label, rect.x() + 6, rect.y() + y, rect.width() - 12, DIM);
        value(graphics, MatchResultsPresentation.compact(number), Long.toString(number), rect.x() + 6,
                rect.y() + y + 13, rect.width() - 12, color, 1.35f);
        graphics.fill(rect.x() + 6, rect.y() + y + 28, rect.right() - 6, rect.y() + y + 29, 0x30396483);
    }

    private void tableRows(GuiGraphics graphics) {
        MatchHudChrome.panel(graphics, new Rect(layout.left() + 6, layout.rowsTop() - 24, layout.width() - 12,
                layout.footerTop() - layout.rowsTop() + 24), ACCENT);
        draw(graphics, Component.translatable(PREFIX + (page == Page.SHIPS ? "fleet_registry" : "crew_performance"))
                .getString(), layout.left() + 18, layout.rowsTop() - 22, layout.width() - 28, ACCENT);
        for (var column : layout.columns()) {
            draw(graphics, Component.translatable(PREFIX + "column_" + column.column().name().toLowerCase(Locale.ROOT))
                    .getString(), column.x() + (column.column() == MatchResultsLayout.Column.NAME ? 3 : 0),
                    layout.rowsTop() - 12, column.width() - 3, DIM);
        }
        if (table.isEmpty()) {
            draw(graphics, Component.translatable(PREFIX + "empty").getString(), layout.left() + 8,
                    layout.rowsTop() + 4, layout.width() - 16, DIM);
        }
        for (int visible = 0; visible < layout.visibleRows(); visible++) {
            TableRow row = table.get(firstRow + visible);
            int y = layout.rowsTop() + visible * layout.rowHeight();
            int shade = row.index() == selected ? 0x58304868 : row.index() % 2 == 0 ? 0x2822374E : 0x18102032;
            graphics.fill(layout.left() + 6, y, layout.left() + layout.width() - 6, y + layout.rowHeight() - 1, shade);
            graphics.fill(layout.left() + 6, y + 1, layout.left() + 8, y + layout.rowHeight() - 1,
                    row.side() == 1 ? TEAM_B : ACCENT);
            for (var column : layout.columns()) {
                String value = switch (column.column()) {
                    case NAME -> row.name();
                    case SIDE -> row.side() < 0 ? "—" : row.side() == 0 ? "A" : "B";
                    case KILLS -> MatchResultsPresentation.compact(row.totals().kills());
                    case ASSISTS -> MatchResultsPresentation.compact(row.totals().assists());
                    case SHIELD -> MatchResultsPresentation.compact(row.totals().shieldDealt());
                    case HULL -> MatchResultsPresentation.compact(row.totals().hullDealt());
                    case DAMAGE -> MatchResultsPresentation.compact(row.totals().shieldDealt()) + " / "
                            + MatchResultsPresentation.compact(row.totals().hullDealt());
                };
                String exact = switch (column.column()) {
                    case KILLS -> Integer.toString(row.totals().kills());
                    case ASSISTS -> Integer.toString(row.totals().assists());
                    case SHIELD -> Long.toString(row.totals().shieldDealt());
                    case HULL -> Long.toString(row.totals().hullDealt());
                    case DAMAGE -> row.totals().shieldDealt() + " / " + row.totals().hullDealt();
                    default -> value;
                };
                int inset = column.column() == MatchResultsLayout.Column.NAME ? 3 : 0;
                value(graphics, value, exact, column.x() + inset, y + 3, column.width() - inset, TEXT, 1.0f);
                if (column.column() == MatchResultsLayout.Column.NAME) {
                    draw(graphics, row.secondary().replace('_', ' '), column.x() + 3, y + 14, column.width() - 3, DIM);
                }
            }
        }
        scrollThumb(graphics);
    }

    private void detailRows(GuiGraphics graphics) {
        MatchHudChrome.panel(graphics, new Rect(layout.left() + 6, layout.rowsTop() - 2, layout.width() - 12,
                layout.footerTop() - layout.rowsTop() + 2), page == Page.CREW ? TEAM_B : ACCENT);
        for (int index = 0; index < layout.visibleRows(); index++) {
            Row row = rows.get(firstRow + index);
            int y = layout.rowsTop() + index * layout.rowHeight();
            String label = row.literalLabel() ? row.label() : Component.translatable(row.label()).getString();
            if (row.heading()) {
                draw(graphics, label, layout.left() + 14, y, layout.width() - 28, ACCENT);
            } else {
                if (index % 2 == 0) {
                    graphics.fill(layout.left() + 6, y - 1, layout.left() + layout.width() - 6, y + 10, 0x2822374E);
                }
                draw(graphics, label, layout.left() + 14, y, layout.labelWidth() - 6, DIM);
                draw(graphics, row.value(), layout.valueLeft(), y, layout.valueWidth(), TEXT);
            }
        }
        scrollThumb(graphics);
    }

    private void scrollThumb(GuiGraphics graphics) {
        if (rowCount() <= layout.visibleRows()) { return; }
        int track = layout.footerTop() - layout.rowsTop() - 4;
        int thumb = Math.max(8, track * layout.visibleRows() / rowCount());
        int y = layout.rowsTop() + (track - thumb) * firstRow / (rowCount() - layout.visibleRows());
        graphics.fill(layout.left() + layout.width() - 4, layout.rowsTop(),
                layout.left() + layout.width() - 2, layout.rowsTop() + track, 0x303E6B83);
        graphics.fill(layout.left() + layout.width() - 4, y, layout.left() + layout.width() - 2, y + thumb, ACCENT);
    }

    private void draw(GuiGraphics graphics, String text, int x, int y, int maximumWidth, int color) {
        drawScaled(graphics, text, x, y, maximumWidth, color, 1.0f);
    }

    private void drawScaled(GuiGraphics graphics, String fullText, int x, int y, int maximumWidth,
            int color, float scale) {
        value(graphics, fullText, fullText, x, y, maximumWidth, color, scale);
    }

    private static String tr(String key, Object... arguments) {
        return Component.translatable(PREFIX + key, arguments).getString();
    }

    private void drawCentered(GuiGraphics graphics, String text, int x, int y, int maximumWidth,
            int color, float scale) {
        String clipped = ellipsis(text, (int) (maximumWidth / scale));
        int displayedWidth = (int) Math.ceil(font.width(clipped) * scale);
        value(graphics, clipped, text, x + (maximumWidth - displayedWidth) / 2, y, displayedWidth, color, scale);
    }

    private void value(GuiGraphics graphics, String displayText, String fullText, int x, int y,
            int maximumWidth, int color, float scale) {
        String text = ellipsis(displayText, (int) (maximumWidth / scale));
        graphics.pose().pushPose();
        graphics.pose().translate(x, y, 0);
        graphics.pose().scale(scale, scale, 1.0f);
        graphics.drawString(font, text, 0, 0, color, false);
        graphics.pose().popPose();
        drawnText.add(new TextBounds(text, fullText, x, y, (int) Math.ceil(font.width(text) * scale),
                (int) Math.ceil(font.lineHeight * scale), maximumWidth));
    }

    private String ellipsis(String text, int maximumWidth) {
        if (font.width(text) <= maximumWidth) { return text; }
        String suffix = "...";
        if (font.width(suffix) > maximumWidth) { return ""; }
        int end = 0;
        while (end < text.length()) {
            int next = end + Character.charCount(text.codePointAt(end));
            if (font.width(text.substring(0, next) + suffix) > maximumWidth) { break; }
            end = next;
        }
        return text.substring(0, end) + suffix;
    }

    public List<TextBounds> drawnText() { return List.copyOf(drawnText); }
    public MatchResultsLayout layout() { return layout; }
    public int rowCount() { return page == Page.SUMMARY ? 0 : details ? rows.size() : table.size(); }
    public record TextBounds(String text, String fullText, int x, int y, int width, int height, int maximumWidth) { }
    @Override public boolean isPauseScreen() { return false; }
}
