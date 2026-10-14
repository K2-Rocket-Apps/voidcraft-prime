package dev.voidcraft.client.match;

import java.util.ArrayList;
import java.util.List;

/** Pixel layout for two-column results, bounded by the current GUI rather than its physical framebuffer. */
public record MatchResultsLayout(int left, int top, int width, int height, int rowsTop, int footerTop,
        int labelWidth, int valueLeft, int valueWidth, int firstRow, int visibleRows, int rowHeight) {
    public static final int ROW_HEIGHT = 12;
    public static final int HEADER_HEIGHT = 64;
    public static final int FOOTER_HEIGHT = 40;

    public static MatchResultsLayout of(int screenWidth, int screenHeight, int rowCount, int firstRow) {
        return create(screenWidth, screenHeight, rowCount, firstRow, ROW_HEIGHT, 0);
    }

    public static MatchResultsLayout table(int width, int height, int count, int first) {
        return create(width, height, count, first, 20, 14);
    }

    private static MatchResultsLayout create(int screenWidth, int screenHeight, int rowCount, int firstRow,
            int rowHeight, int extraHeader) {
        if (screenWidth < 160 || screenHeight < 132 || rowCount < 0) {
            throw new IllegalArgumentException("results need a usable GUI and nonnegative rows");
        }
        int width = Math.min(640, screenWidth - 8);
        int height = Math.min(680, screenHeight - 8);
        int left = (screenWidth - width) / 2;
        int top = (screenHeight - height) / 2;
        int visible = Math.min(rowCount, (height - HEADER_HEIGHT - FOOTER_HEIGHT - extraHeader) / rowHeight);
        int first = Math.max(0, Math.min(firstRow, Math.max(0, rowCount - visible)));
        int content = width - 16;
        int labelWidth = (content - 8) / 2;
        int valueLeft = left + 8 + labelWidth + 8;
        return new MatchResultsLayout(left, top, width, height, top + HEADER_HEIGHT + extraHeader,
                top + height - FOOTER_HEIGHT, labelWidth, valueLeft, content - labelWidth - 8,
                first, visible, rowHeight);
    }

    public enum Column { NAME, SIDE, KILLS, ASSISTS, DAMAGE, SHIELD, HULL }

    public record Cell(Column column, int x, int width) {
        public int right() { return x + width; }
    }

    public List<Cell> columns() {
        boolean wide = width >= 480;
        int content = width - 16;
        int name = wide ? 144 : 108;
        int small = wide ? 28 : 20;
        int sideWidth = wide ? 28 : 26;
        int damage = content - name - sideWidth - 2 * small - (wide ? 20 : 16);
        List<Cell> cells = new ArrayList<>();
        int x = left + 8;
        cells.add(new Cell(Column.NAME, x, name));
        x += name + 4;
        for (Column column : List.of(Column.SIDE, Column.KILLS, Column.ASSISTS)) {
            int cellWidth = column == Column.SIDE ? sideWidth : small;
            cells.add(new Cell(column, x, cellWidth));
            x += cellWidth + 4;
        }
        if (wide) {
            cells.add(new Cell(Column.SHIELD, x, damage / 2));
            cells.add(new Cell(Column.HULL, x + damage / 2 + 4, damage - damage / 2));
        } else {
            cells.add(new Cell(Column.DAMAGE, x, damage));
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

    private int[] cardHeights() {
        int extra = Math.max(0, footerTop - rowsTop - 128);
        return new int[] {28 + Math.min(20, extra / 4), 40 + Math.min(26, extra / 3),
                24 + Math.min(16, extra / 8)};
    }

    public Rect outcomeCard() {
        int[] heights = cardHeights();
        int total = heights[0] + heights[1] + 2 * heights[2] + 12;
        int start = rowsTop + Math.max(0, footerTop - rowsTop - total) / 3;
        return new Rect(left + 8, start, width - 16, heights[0]);
    }

    public List<Rect> teamCards() {
        Rect banner = outcomeCard();
        int cardWidth = (width - 20) / 2;
        return List.of(new Rect(left + 8, banner.bottom() + 4, cardWidth, cardHeights()[1]),
                new Rect(left + 12 + cardWidth, banner.bottom() + 4, cardWidth, cardHeights()[1]));
    }

    public List<Rect> awardCards() {
        List<Rect> teams = teamCards();
        int cardHeight = cardHeights()[2];
        List<Rect> awards = new ArrayList<>();
        for (int row = 0; row < 2; row++) {
            for (Rect team : teams) {
                awards.add(new Rect(team.x(), team.bottom() + 4 + row * (cardHeight + 4),
                        team.width(), cardHeight));
            }
        }
        return List.copyOf(awards);
    }
}
