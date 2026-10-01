package dev.voidcraft.bootstrap.scenario.cosco;

import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;

/**
 * Hull lettering: a 5×7 bitmap font for {@code A–Z}, {@code 0–9}, {@code -} and space, scaled by a
 * whole number, and the faces it is painted on so it reads left to right from outside.
 *
 * <p>A glyph is five columns by seven rows; characters advance six columns (one of spacing), so a
 * string of {@code n} characters is {@code (6n − 1) × scale} cells wide and {@code 7 × scale} tall.
 *
 * <p><b>Reading from outside.</b> Each {@link Face} names the outward normal of the surface and the
 * two directions a viewer standing outside, looking back at the hull, sees as right and up. The
 * viewer's right is their facing crossed with their up ({@code f × u}): looking down on the saucer
 * with the bow at the top of the view, right is starboard ({@code −X}); looking up at her belly, right
 * is port ({@code +X}); from off her port side right is aft, from off her starboard side right is
 * forward, and from astern right is starboard. A {@link Decal} lays text out in those coordinates, so
 * a decal on either flank or either face of the saucer reads correctly rather than mirrored.
 */
public final class HullLettering {

    /** Glyph width in font pixels. */
    public static final int GLYPH_WIDTH = 5;

    /** Glyph height in font pixels. */
    public static final int GLYPH_HEIGHT = 7;

    /** Horizontal advance per character in font pixels: the glyph and one column of space. */
    public static final int ADVANCE = GLYPH_WIDTH + 1;

    private static final Map<Character, String[]> GLYPHS = new HashMap<>();

    static {
        glyph('A', ".###.", "#...#", "#...#", "#####", "#...#", "#...#", "#...#");
        glyph('B', "####.", "#...#", "#...#", "####.", "#...#", "#...#", "####.");
        glyph('C', ".###.", "#...#", "#....", "#....", "#....", "#...#", ".###.");
        glyph('D', "####.", "#...#", "#...#", "#...#", "#...#", "#...#", "####.");
        glyph('E', "#####", "#....", "#....", "####.", "#....", "#....", "#####");
        glyph('F', "#####", "#....", "#....", "####.", "#....", "#....", "#....");
        glyph('G', ".###.", "#...#", "#....", "#.###", "#...#", "#...#", ".####");
        glyph('H', "#...#", "#...#", "#...#", "#####", "#...#", "#...#", "#...#");
        glyph('I', ".###.", "..#..", "..#..", "..#..", "..#..", "..#..", ".###.");
        glyph('J', "..###", "...#.", "...#.", "...#.", "...#.", "#..#.", ".##..");
        glyph('K', "#...#", "#..#.", "#.#..", "##...", "#.#..", "#..#.", "#...#");
        glyph('L', "#....", "#....", "#....", "#....", "#....", "#....", "#####");
        glyph('M', "#...#", "##.##", "#.#.#", "#.#.#", "#...#", "#...#", "#...#");
        glyph('N', "#...#", "#...#", "##..#", "#.#.#", "#..##", "#...#", "#...#");
        glyph('O', ".###.", "#...#", "#...#", "#...#", "#...#", "#...#", ".###.");
        glyph('P', "####.", "#...#", "#...#", "####.", "#....", "#....", "#....");
        glyph('Q', ".###.", "#...#", "#...#", "#...#", "#.#.#", "#..#.", ".##.#");
        glyph('R', "####.", "#...#", "#...#", "####.", "#.#..", "#..#.", "#...#");
        glyph('S', ".####", "#....", "#....", ".###.", "....#", "....#", "####.");
        glyph('T', "#####", "..#..", "..#..", "..#..", "..#..", "..#..", "..#..");
        glyph('U', "#...#", "#...#", "#...#", "#...#", "#...#", "#...#", ".###.");
        glyph('V', "#...#", "#...#", "#...#", "#...#", "#...#", ".#.#.", "..#..");
        glyph('W', "#...#", "#...#", "#...#", "#.#.#", "#.#.#", "#.#.#", ".#.#.");
        glyph('X', "#...#", "#...#", ".#.#.", "..#..", ".#.#.", "#...#", "#...#");
        glyph('Y', "#...#", "#...#", ".#.#.", "..#..", "..#..", "..#..", "..#..");
        glyph('Z', "#####", "....#", "...#.", "..#..", ".#...", "#....", "#####");
        glyph('0', ".###.", "#...#", "#..##", "#.#.#", "##..#", "#...#", ".###.");
        glyph('1', "..#..", ".##..", "..#..", "..#..", "..#..", "..#..", ".###.");
        glyph('2', ".###.", "#...#", "....#", "...#.", "..#..", ".#...", "#####");
        glyph('3', "#####", "...#.", "..#..", "...#.", "....#", "#...#", ".###.");
        glyph('4', "...#.", "..##.", ".#.#.", "#..#.", "#####", "...#.", "...#.");
        glyph('5', "#####", "#....", "####.", "....#", "....#", "#...#", ".###.");
        glyph('6', "..##.", ".#...", "#....", "####.", "#...#", "#...#", ".###.");
        glyph('7', "#####", "....#", "...#.", "..#..", ".#...", ".#...", ".#...");
        glyph('8', ".###.", "#...#", "#...#", ".###.", "#...#", "#...#", ".###.");
        glyph('9', ".###.", "#...#", "#...#", ".####", "....#", "...#.", ".##..");
        glyph('-', ".....", ".....", ".....", "#####", ".....", ".....", ".....");
        glyph(' ', ".....", ".....", ".....", ".....", ".....", ".....", ".....");
    }

    private HullLettering() {
    }

    private static void glyph(char c, String... rows) {
        if (rows.length != GLYPH_HEIGHT) {
            throw new IllegalStateException("glyph " + c + " has " + rows.length + " rows");
        }
        for (String row : rows) {
            if (row.length() != GLYPH_WIDTH) {
                throw new IllegalStateException("glyph " + c + " row '" + row + "' is not " + GLYPH_WIDTH + " wide");
            }
        }
        GLYPHS.put(c, rows.clone());
    }

    /**
     * Whether the font draws a character.
     *
     * @param c the character
     * @return true for {@code A–Z}, {@code 0–9}, {@code -} and space
     */
    public static boolean supports(char c) {
        return GLYPHS.containsKey(c);
    }

    /**
     * Whether a glyph's pixel is inked.
     *
     * @param c the character
     * @param column 0 at the glyph's left
     * @param row 0 at the glyph's top
     * @return true when inked
     */
    public static boolean pixel(char c, int column, int row) {
        String[] rows = GLYPHS.get(c);
        if (rows == null) {
            throw new IllegalArgumentException("the hull font has no glyph for '" + c + "'");
        }
        if (column < 0 || column >= GLYPH_WIDTH || row < 0 || row >= GLYPH_HEIGHT) {
            return false;
        }
        return rows[row].charAt(column) == '#';
    }

    /**
     * How wide a string is.
     *
     * @param text the string
     * @param scale cells per font pixel
     * @return its width in cells
     */
    public static int width(String text, int scale) {
        return text.isEmpty() ? 0 : (text.length() * ADVANCE - 1) * scale;
    }

    /**
     * How tall a line is.
     *
     * @param scale cells per font pixel
     * @return its height in cells
     */
    public static int height(int scale) {
        return GLYPH_HEIGHT * scale;
    }

    /**
     * Whether a string's raster is inked at a cell.
     *
     * @param text the string, upper case
     * @param scale cells per font pixel
     * @param u cells from the string's left edge
     * @param v cells from the string's top edge
     * @return true when inked
     */
    public static boolean ink(String text, int scale, int u, int v) {
        if (u < 0 || v < 0 || v >= height(scale) || u >= width(text, scale)) {
            return false;
        }
        int fu = u / scale;
        int fv = v / scale;
        int character = fu / ADVANCE;
        int column = fu % ADVANCE;
        return column < GLYPH_WIDTH && pixel(text.charAt(character), column, fv);
    }

    /**
     * The surfaces lettering is painted on, each with the outward normal and the viewer's right and
     * up as seen from outside.
     */
    public enum Face {
        /** The saucer's top, seen from above with the bow at the top of the view. */
        TOP(0, 1, 0, -1, 0, 0, 0, 0, 1),
        /** Her belly, seen from below with the bow at the top of the view. */
        BOTTOM(0, -1, 0, 1, 0, 0, 0, 0, 1),
        /** Her port (+X) side, seen from off her port beam. */
        PORT(1, 0, 0, 0, 0, -1, 0, 1, 0),
        /** Her starboard (−X) side, seen from off her starboard beam. */
        STARBOARD(-1, 0, 0, 0, 0, 1, 0, 1, 0),
        /** Her stern (−Z), seen from astern. */
        STERN(0, 0, -1, -1, 0, 0, 0, 1, 0);

        private final int nx;
        private final int ny;
        private final int nz;
        private final int rx;
        private final int ry;
        private final int rz;
        private final int ux;
        private final int uy;
        private final int uz;

        Face(int nx, int ny, int nz, int rx, int ry, int rz, int ux, int uy, int uz) {
            this.nx = nx;
            this.ny = ny;
            this.nz = nz;
            this.rx = rx;
            this.ry = ry;
            this.rz = rz;
            this.ux = ux;
            this.uy = uy;
            this.uz = uz;
        }

        /** @return the outward normal's x step */
        public int nx() {
            return nx;
        }

        /** @return the outward normal's y step */
        public int ny() {
            return ny;
        }

        /** @return the outward normal's z step */
        public int nz() {
            return nz;
        }

        /**
         * A cell's coordinate along the viewer's right.
         *
         * @param x cell x
         * @param y cell y
         * @param z cell z
         * @return its right coordinate
         */
        public int right(int x, int y, int z) {
            return rx * x + ry * y + rz * z;
        }

        /**
         * A cell's coordinate along the viewer's up.
         *
         * @param x cell x
         * @param y cell y
         * @param z cell z
         * @return its up coordinate
         */
        public int up(int x, int y, int z) {
            return ux * x + uy * y + uz * z;
        }

        /** @return the viewer's right as a cell step {x, y, z} */
        public int[] rightStep() {
            return new int[] {rx, ry, rz};
        }

        /** @return the viewer's up as a cell step {x, y, z} */
        public int[] upStep() {
            return new int[] {ux, uy, uz};
        }
    }

    /**
     * One line of lettering on one face of one hull part.
     *
     * @param text the line, upper case
     * @param scale cells per font pixel
     * @param face the surface and the viewer's frame
     * @param part which hull part's skin carries it
     * @param left the line's left edge, in the face's right coordinate
     * @param top the line's top edge, in the face's up coordinate
     */
    public record Decal(String text, int scale, Face face, CoscoShape.Region part, int left, int top) {

        public Decal {
            Objects.requireNonNull(text, "text");
            Objects.requireNonNull(face, "face");
            Objects.requireNonNull(part, "part");
            text = text.toUpperCase(Locale.ROOT);
            for (int i = 0; i < text.length(); i++) {
                if (!supports(text.charAt(i))) {
                    throw new IllegalArgumentException("the hull font has no glyph for '" + text.charAt(i) + "'");
                }
            }
            if (scale < 1) {
                throw new IllegalArgumentException("scale " + scale);
            }
        }

        /** @return its width in cells */
        public int width() {
            return HullLettering.width(text, scale);
        }

        /** @return its height in cells */
        public int height() {
            return HullLettering.height(scale);
        }

        /**
         * Whether the decal inks a cell of the face's plane.
         *
         * @param x cell x
         * @param y cell y
         * @param z cell z
         * @return true when this cell, seen from outside, is part of a letter
         */
        public boolean inks(int x, int y, int z) {
            return ink(text, scale, face.right(x, y, z) - left, top - face.up(x, y, z));
        }

        /**
         * Whether a cell lies in the decal's rectangle at all, inked or not.
         *
         * @param x cell x
         * @param y cell y
         * @param z cell z
         * @return true inside the rectangle
         */
        public boolean covers(int x, int y, int z) {
            int u = face.right(x, y, z) - left;
            int v = top - face.up(x, y, z);
            return u >= 0 && v >= 0 && u < width() && v < height();
        }
    }
}
