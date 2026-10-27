package dev.voidcraft.client.menu;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.TreeSet;

/**
 * Where the <b>Voidcraft</b> key goes on Minecraft's title screen and pause menu: the first free slot, never over a
 * vanilla key or another mod's, at any GUI scale.
 *
 * <p>The slots are tried in order. First, a key as wide as the screen's main column, under its last key, where Mod
 * Menu puts its own and where a player looks for one more. Then a narrower key beside one of the column's rows, right
 * then left. Last, the top corners. A slot is free when it lies on the screen, clear of the rows a screen draws its own
 * text in at the bottom (the title screen's version and copyright line), and at least {@link #GAP} pixels from every
 * widget already there. When none is free there is no key, rather than a key over another.
 */
public final class MenuButtonPlacement {

    /** The key's height: vanilla's. */
    public static final int HEIGHT = 20;

    /** The width of a key beside a row or in a corner: vanilla's half-width key. */
    public static final int NARROW = 98;

    /** The narrowest key worth placing; "Voidcraft" and its glyph need about this much. */
    public static final int MIN_WIDTH = 72;

    /** The widest key, even under a wider column. */
    public static final int MAX_WIDTH = 220;

    /** The pixels kept between the key and anything else. */
    public static final int GAP = 4;

    /** The pixels kept from the screen's edges. */
    public static final int EDGE = 4;

    /** Half the width of the vanilla main column, which every title and pause screen key is centred on. */
    private static final int COLUMN_HALF = 100;

    private MenuButtonPlacement() {
    }

    /**
     * @param screenWidth the screen's GUI width
     * @param screenHeight the screen's GUI height
     * @param taken the bounds of every widget already on the screen
     * @param reservedBottom how many rows at the bottom the screen draws its own text in, 0 for none
     * @return the key's bounds, or empty when no slot is free
     */
    public static Optional<Box> place(int screenWidth, int screenHeight, List<Box> taken, int reservedBottom) {
        Objects.requireNonNull(taken, "taken");
        List<Box> candidates = new ArrayList<>();
        int centre = screenWidth / 2;
        List<Box> column = new ArrayList<>();
        int reservedTop = screenHeight - Math.max(0, reservedBottom);
        for (Box box : taken) {
            // What lies in the reserved rows, such as the title screen's copyright line, is not part of the column.
            if (box.right() > centre - COLUMN_HALF && box.x() < centre + COLUMN_HALF && box.bottom() <= reservedTop) {
                column.add(box);
            }
        }
        if (!column.isEmpty()) {
            int left = column.stream().mapToInt(Box::x).min().orElseThrow();
            int right = column.stream().mapToInt(Box::right).max().orElseThrow();
            int bottom = column.stream().mapToInt(Box::bottom).max().orElseThrow();
            int width = Math.max(NARROW, Math.min(MAX_WIDTH, right - left));
            candidates.add(new Box(centre - width / 2, bottom + GAP, width, HEIGHT));
            candidates.add(new Box(centre - NARROW / 2, bottom + GAP, NARROW, HEIGHT));
            TreeSet<Integer> rows = new TreeSet<>();
            column.forEach(box -> rows.add(box.y()));
            for (int row : rows) {
                List<Box> band = new ArrayList<>();
                for (Box box : taken) {
                    if (box.y() < row + HEIGHT && box.bottom() > row) {
                        band.add(box);
                    }
                }
                int bandRight = band.stream().mapToInt(Box::right).max().orElse(centre);
                int bandLeft = band.stream().mapToInt(Box::x).min().orElse(centre);
                int rightWidth = Math.min(NARROW, screenWidth - EDGE - (bandRight + GAP));
                if (rightWidth >= MIN_WIDTH) {
                    candidates.add(new Box(bandRight + GAP, row, rightWidth, HEIGHT));
                }
                int leftWidth = Math.min(NARROW, bandLeft - GAP - EDGE);
                if (leftWidth >= MIN_WIDTH) {
                    candidates.add(new Box(bandLeft - GAP - leftWidth, row, leftWidth, HEIGHT));
                }
            }
        }
        candidates.add(new Box(EDGE, EDGE, NARROW, HEIGHT));
        candidates.add(new Box(screenWidth - EDGE - NARROW, EDGE, NARROW, HEIGHT));
        Box screen = new Box(EDGE, EDGE, Math.max(0, screenWidth - 2 * EDGE),
                Math.max(0, screenHeight - 2 * EDGE - Math.max(0, reservedBottom)));
        for (Box candidate : candidates) {
            if (free(candidate, screen, taken)) {
                return Optional.of(candidate);
            }
        }
        return Optional.empty();
    }

    private static boolean free(Box candidate, Box screen, List<Box> taken) {
        if (candidate.width() < MIN_WIDTH || !screen.contains(candidate)) {
            return false;
        }
        for (Box box : taken) {
            if (candidate.crowds(box, GAP - 1)) {
                return false;
            }
        }
        return true;
    }
}
