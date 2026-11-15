package dev.voidcraft.client.match;

import java.util.ArrayList;
import java.util.List;

/** Pixel layout for the match results HUD, bounded by the current GUI viewport. */
public record MatchResultsLayout(int left, int top, int width, int height, int rowsTop, int footerTop,
        int labelWidth, int valueLeft, int valueWidth, int firstRow, int visibleRows, int rowHeight) {
    public static final int ROW_HEIGHT = 12;
    public static final int HEADER_HEIGHT = 36;
    public static final int FOOTER_HEIGHT = 44;

    public static MatchResultsLayout of(int screenWidth, int screenHeight, int rowCount, int firstRow) {
        return create(screenWidth, screenHeight, rowCount, firstRow, ROW_HEIGHT, 0);
    }

    public static MatchResultsLayout table(int width, int height, int count, int first) {
        return create(width, height, count, first, 24, 24);
    }

    private static MatchResultsLayout create(int screenWidth, int screenHeight, int rowCount, int firstRow,
            int rowHeight, int extraHeader) {
        if (screenWidth < 160 || screenHeight < 132 || rowCount < 0) {
            throw new IllegalArgumentException("results need a usable GUI and nonnegative rows");
        }
        int width = Math.min(960, screenWidth - 8);
        int height = Math.min(560, screenHeight - 8);
        int left = (screenWidth - width) / 2;
        int top = (screenHeight - height) / 2;
        int rowsTop = top + HEADER_HEIGHT + extraHeader;
        int footerTop = top + height - FOOTER_HEIGHT;
        int visible = Math.max(0, Math.min(rowCount, (footerTop - rowsTop) / rowHeight));
        int first = Math.max(0, Math.min(firstRow, Math.max(0, rowCount - visible)));
        int content = Math.max(0, width - 16);
        int labelWidth = Math.max(0, (content - 8) / 2);
        int valueWidth = Math.max(0, content - labelWidth - 8);
        int valueLeft = left + 8 + labelWidth + 8;
        return new MatchResultsLayout(left, top, width, height, rowsTop, footerTop, labelWidth,
                valueLeft, valueWidth, first, visible, rowHeight);
    }

    public boolean summaryWide() {
        // Fixed wide statistics need a 176-pixel team panel above the awards and footer.
        return width >= 520 && height >= 324;
    }

    public enum Column { NAME, SIDE, KILLS, ASSISTS, DAMAGE, SHIELD, HULL }

    public record Cell(Column column, int x, int width) {
        public int right() { return x + width; }
    }

    /** Table columns stay inside the card and retain a useful name field at compact sizes. */
    public List<Cell> columns() {
        boolean wide = width >= 480;
        int gaps = wide ? 20 : 16;
        int available = Math.max(0, width - 16 - gaps);
        int name = Math.min(wide ? 144 : 108, Math.max(1, available * (wide ? 30 : 36) / 100));
        int side = Math.min(wide ? 28 : 26, Math.max(1, available / 12));
        int small = Math.min(wide ? 28 : 20, Math.max(1, available / 10));
        int remainder = Math.max(0, available - name - side - 2 * small);
        List<Cell> cells = new ArrayList<>();
        int x = left + 8;
        cells.add(new Cell(Column.NAME, x, name));
        x += name + 4;
        cells.add(new Cell(Column.SIDE, x, side));
        x += side + 4;
        cells.add(new Cell(Column.KILLS, x, small));
        x += small + 4;
        cells.add(new Cell(Column.ASSISTS, x, small));
        x += small + 4;
        if (wide) {
            int shield = remainder / 2;
            cells.add(new Cell(Column.SHIELD, x, shield));
            x += shield + 4;
            cells.add(new Cell(Column.HULL, x, remainder - shield));
        } else {
            cells.add(new Cell(Column.DAMAGE, x, remainder));
        }
        return List.copyOf(cells);
    }

    public record Rect(int x, int y, int width, int height) {
        public int right() { return x + width; }
        public int bottom() { return y + height; }
        public boolean overlaps(Rect other) {
            return x < other.right() && right() > other.x && y < other.bottom() && bottom() > other.y;
        }
    }

    /** Result emblem; on wide displays this is the central panel between the two team panels. */
    public Rect outcomeCard() {
        if (summaryWide()) {
            int innerWidth = width - 16;
            int gap = 8;
            int sideWidth = innerWidth * 26 / 100;
            int heroWidth = innerWidth - 2 * sideWidth - 2 * gap;
            int primaryHeight = primaryHeight();
            int start = bodyStart() + Math.max(0, bodyHeight() - primaryHeight - 64) / 2;
            return new Rect(left + 8 + sideWidth + gap, start, heroWidth, primaryHeight);
        }
        int[] heights = compactHeights();
        int total = heights[0] + 4 + heights[1] + 4 + 2 * heights[2] + 4;
        int start = rowsTop + Math.max(0, bodyHeight() - total) / 2;
        return new Rect(left + 8, start, width - 16, heights[0]);
    }

    public List<Rect> teamCards() {
        if (summaryWide()) {
            int innerWidth = width - 16;
            int sideWidth = innerWidth * 26 / 100;
            int y = outcomeCard().y();
            int height = primaryHeight();
            return List.of(new Rect(left + 8, y, sideWidth, height),
                    new Rect(left + width - 8 - sideWidth, y, sideWidth, height));
        }
        Rect hero = outcomeCard();
        int[] heights = compactHeights();
        int gap = 4;
        int cardWidth = (width - 16 - gap) / 2;
        int x = left + 8;
        int y = hero.bottom() + gap;
        return List.of(new Rect(x, y, cardWidth, heights[1]),
                new Rect(x + cardWidth + gap, y, cardWidth, heights[1]));
    }

    public List<Rect> awardCards() {
        int[] heights = compactHeights();
        if (summaryWide()) {
            int innerWidth = width - 16;
            int gap = 8;
            int cardWidth = (innerWidth - 3 * gap) / 4;
            int y = outcomeCard().bottom() + gap;
            List<Rect> awards = new ArrayList<>();
            for (int i = 0; i < 4; i++) {
                awards.add(new Rect(left + 8 + i * (cardWidth + gap), y, cardWidth, 56));
            }
            return List.copyOf(awards);
        }
        List<Rect> teams = teamCards();
        int gap = 4;
        int cardHeight = heights[2];
        List<Rect> awards = new ArrayList<>();
        for (int row = 0; row < 2; row++) {
            for (Rect team : teams) {
                awards.add(new Rect(team.x(), team.bottom() + gap + row * (cardHeight + gap),
                        team.width(), cardHeight));
            }
        }
        return List.copyOf(awards);
    }

    /** Summary, Ships and Crew tabs share a bottom navigation row. */
    public List<Rect> tabs() {
        int gap = 4;
        int tabWidth = Math.min(100, Math.max(0, (width - 96) / 3));
        int y = top + height - 24;
        List<Rect> tabs = new ArrayList<>();
        for (int i = 0; i < 3; i++) {
            tabs.add(new Rect(left + 8 + i * (tabWidth + gap), y, tabWidth, 18));
        }
        return List.copyOf(tabs);
    }

    public Rect closeButton() {
        return new Rect(left + width - 68, top + height - 24, 60, 18);
    }

    public List<Rect> pageControls() {
        int y = footerTop + 2;
        return List.of(new Rect(left + 8, y, 24, 16), new Rect(left + 36, y, 24, 16),
                new Rect(left + 68, y, 72, 16));
    }

    private int[] compactHeights() {
        int available = Math.max(0, bodyHeight());
        int extra = Math.max(0, available - 146);
        int hero = 50 + Math.min(20, extra / 3);
        int team = 36 + Math.min(16, extra / 4);
        int award = 24 + Math.min(12, extra / 8);
        while (hero + 4 + team + 4 + 2 * award + 4 > available && extra > 0) {
            if (award > 24) award--;
            else if (team > 36) team--;
            else if (hero > 50) hero--;
            else break;
            extra--;
        }
        return new int[] {hero, team, award};
    }

    private int primaryHeight() {
        return Math.max(0, Math.min(244, bodyHeight() - 56 - 12));
    }

    private int bodyStart() { return rowsTop; }
    private int bodyHeight() { return Math.max(0, footerTop - rowsTop); }
}
