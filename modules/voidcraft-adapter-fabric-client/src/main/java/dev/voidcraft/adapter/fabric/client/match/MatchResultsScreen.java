package dev.voidcraft.adapter.fabric.client.match;

import dev.voidcraft.adapter.fabric.client.bridge.HoloButton;
import dev.voidcraft.adapter.fabric.client.bridge.HoloChrome;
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
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import org.lwjgl.glfw.GLFW;

/** A game result: outcome and MVP cards, team-accented tables, and selectable exact statistical details. */
public final class MatchResultsScreen extends Screen {
    private static final int TEXT = 0xFFE8F1F8;
    private static final int DIM = 0xFF9FB3C2;
    private static final int ACCENT = 0xFF63D5E8;
    private static final int TEAM_B = 0xFFFFBE68;
    private static final String PREFIX = "voidcraft.match.results.";
    private final MatchResultsProjection result;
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
        super(Component.translatable(PREFIX + "title"));
        this.result = Objects.requireNonNull(result, "result");
    }

    @Override
    protected void init() {
        clearWidgets();
        relayout();
        int tabWidth = Math.min(100, (layout.width() - 24) / 3);
        for (Page option : Page.values()) {
            addRenderableWidget(HoloButton.holo(Component.translatable(PREFIX
                            + option.name().toLowerCase(Locale.ROOT)), button -> showPage(option))
                    .bounds(layout.left() + 8 + option.ordinal() * (tabWidth + 4), layout.top() + 36,
                            tabWidth, 18).build().selected(option == page));
        }
        int footer = layout.top() + layout.height() - 22;
        if (page != Page.SUMMARY) {
            previous = addRenderableWidget(HoloButton.holo(Component.literal("<"),
                    button -> scroll(-layout.visibleRows())).bounds(layout.left() + 8, footer, 24, 16).build());
            next = addRenderableWidget(HoloButton.holo(Component.literal(">"),
                    button -> scroll(layout.visibleRows())).bounds(layout.left() + 36, footer, 24, 16).build());
            inspect = addRenderableWidget(HoloButton.holo(Component.translatable(PREFIX
                            + (details ? "back" : "details")), button -> {
                                if (details) { showPage(page); } else { showDetails(selected); }
                            }).bounds(layout.left() + 68, footer, 72, 16)
                    .tooltip(Tooltip.create(Component.translatable(PREFIX + "details_hint"))).build());
            updateKeys();
        }
        addRenderableWidget(HoloButton.holo(Component.translatable("gui.done"), button -> onClose())
                .bounds(layout.left() + layout.width() - 68, footer, 60, 16).build());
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
        renderBackground(graphics);
        drawnText.clear();
        HoloChrome.panel(graphics, layout.left(), layout.top(), layout.width(), layout.height(), ACCENT);
        draw(graphics, title.getString(), layout.left() + 8, layout.top() + 8, layout.width() - 16, ACCENT);
        String caption = details ? table.get(selected).name() + " | " + result.outcome()
                : result.definition() + " | " + result.outcome();
        draw(graphics, caption, layout.left() + 8, layout.top() + 22, layout.width() - 16, DIM);
        if (page == Page.SUMMARY) { summary(graphics); }
        else if (details) { detailRows(graphics); }
        else { tableRows(graphics); }
        String progress = page == Page.SUMMARY ? Component.translatable(PREFIX + "final_hint").getString()
                : Component.translatable(PREFIX + "scroll", rowCount() == 0 ? 0 : firstRow + 1,
                        firstRow + layout.visibleRows(), rowCount()).getString();
        draw(graphics, progress, layout.left() + 8, layout.footerTop() + 2, layout.width() - 16, DIM);
        super.render(graphics, mouseX, mouseY, partialTick);
        for (TextBounds text : drawnText) {
            if (mouseX >= text.x() && mouseX < text.x() + text.maximumWidth()
                    && mouseY >= text.y() && mouseY < text.y() + text.height()
                    && (!text.text().equals(text.fullText()) || text.fullText().contains("crew share"))) {
                String tooltip = text.fullText().contains("crew share")
                        ? Component.translatable(PREFIX + "share_hint").getString() : text.fullText();
                graphics.renderTooltip(font, Component.literal(tooltip), mouseX, mouseY);
                break;
            }
        }
    }

    private void summary(GuiGraphics graphics) {
        var summary = MatchResultsPresentation.summary(result);
        Rect outcome = layout.outcomeCard();
        card(graphics, outcome, summary.winner() == 1 ? TEAM_B : ACCENT);
        drawScaled(graphics, summary.headline(), outcome.x() + 6, outcome.y() + 2,
                outcome.width() - 12, TEXT, 1.35f);
        draw(graphics, summary.reason(), outcome.x() + 6, outcome.bottom() - 10, outcome.width() - 12, DIM);
        var teamCards = layout.teamCards();
        for (int index = 0; index < 2; index++) {
            var team = summary.teams().get(index);
            Rect rect = teamCards.get(index);
            int color = team.side() == 0 ? ACCENT : TEAM_B;
            card(graphics, rect, color);
            String teamName = Component.translatable(PREFIX + (index == 0 ? "side_a" : "side_b")).getString();
            String verdict = result.outcome().equals("DRAW") ? "DRAW" : summary.winner() < 0 ? ""
                    : summary.winner() == index ? "VICTORY" : "DEFEAT";
            draw(graphics, teamName + (verdict.isEmpty() ? "" : " · " + verdict),
                    rect.x() + 5, rect.y() + 3, rect.width() - 10, color);
            String score = Component.translatable(PREFIX + "team_score", team.ships(), team.totals().kills(),
                    team.totals().assists()).getString();
            draw(graphics, score, rect.x() + 5, rect.y() + 15, rect.width() - 10, TEXT);
            draw(graphics, "S/H " + team.totals().shieldDealt() + " / " + team.totals().hullDealt(),
                    rect.x() + 5, rect.y() + 27, rect.width() - 10, DIM);
        }
        var awardCards = layout.awardCards();
        for (int index = 0; index < 4; index++) {
            var award = summary.awards().get(index);
            Rect rect = awardCards.get(index);
            card(graphics, rect, index % 2 == 0 ? ACCENT : TEAM_B);
            draw(graphics, Component.translatable(award.label()).getString(), rect.x() + 5, rect.y() + 2,
                    rect.width() - 10, DIM);
            draw(graphics, award.actorIndex() < 0 ? Component.translatable(PREFIX + "no_award").getString()
                    : award.name(), rect.x() + 5, rect.y() + 12, rect.width() - 10, TEXT);
        }
    }

    private void card(GuiGraphics graphics, Rect rect, int color) {
        HoloChrome.card(graphics, font, rect.x(), rect.y(), rect.width(), rect.height(), null, color & 0xFFFFFF);
    }

    private void tableRows(GuiGraphics graphics) {
        for (var column : layout.columns()) {
            draw(graphics, Component.translatable(PREFIX + "column_" + column.column().name().toLowerCase(Locale.ROOT))
                    .getString(), column.x(), layout.rowsTop() - 12, column.width(), DIM);
        }
        if (table.isEmpty()) {
            draw(graphics, Component.translatable(PREFIX + "empty").getString(), layout.left() + 8,
                    layout.rowsTop() + 4, layout.width() - 16, DIM);
        }
        for (int visible = 0; visible < layout.visibleRows(); visible++) {
            TableRow row = table.get(firstRow + visible);
            int y = layout.rowsTop() + visible * layout.rowHeight();
            int shade = row.index() == selected ? 0x3863D5E8 : row.index() % 2 == 0 ? 0x182F4C5C : 0x08172530;
            graphics.fill(layout.left() + 6, y, layout.left() + layout.width() - 6, y + layout.rowHeight(), shade);
            graphics.fill(layout.left() + 6, y + 1, layout.left() + 8, y + layout.rowHeight() - 1,
                    row.side() == 1 ? TEAM_B : ACCENT);
            for (var column : layout.columns()) {
                String value = switch (column.column()) {
                    case NAME -> row.name();
                    case SIDE -> row.side() < 0 ? "—" : row.side() == 0 ? "A" : "B";
                    case KILLS -> Integer.toString(row.totals().kills());
                    case ASSISTS -> Integer.toString(row.totals().assists());
                    case SHIELD -> Long.toString(row.totals().shieldDealt());
                    case HULL -> Long.toString(row.totals().hullDealt());
                    case DAMAGE -> row.totals().shieldDealt() + " / " + row.totals().hullDealt();
                };
                draw(graphics, value, column.x(), y + 1, column.width(), TEXT);
                if (column.column() == MatchResultsLayout.Column.NAME) {
                    draw(graphics, row.secondary().replace('_', ' '), column.x(), y + 11, column.width(), DIM);
                }
            }
        }
        scrollThumb(graphics);
    }

    private void detailRows(GuiGraphics graphics) {
        for (int index = 0; index < layout.visibleRows(); index++) {
            Row row = rows.get(firstRow + index);
            int y = layout.rowsTop() + index * layout.rowHeight();
            String label = row.literalLabel() ? row.label() : Component.translatable(row.label()).getString();
            if (row.heading()) {
                draw(graphics, label, layout.left() + 8, y, layout.width() - 16, ACCENT);
            } else {
                if (index % 2 == 0) {
                    graphics.fill(layout.left() + 6, y - 1, layout.left() + layout.width() - 6, y + 10, 0x182F4C5C);
                }
                draw(graphics, label, layout.left() + 8, y, layout.labelWidth(), DIM);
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
        String text = ellipsis(fullText, (int) (maximumWidth / scale));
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
