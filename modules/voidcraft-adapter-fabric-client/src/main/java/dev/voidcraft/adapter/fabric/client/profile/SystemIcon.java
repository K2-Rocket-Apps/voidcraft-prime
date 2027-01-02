package dev.voidcraft.adapter.fabric.client.profile;

import dev.voidcraft.client.profile.SystemFamily;
import net.minecraft.client.gui.GuiGraphics;

/** A nine by nine picture of each group of systems, {@code #} lit and {@code o} half lit. */
final class SystemIcon {

    static final int SIZE = 9;

    private SystemIcon() {
    }

    private static String pixels(SystemFamily family) {
        return switch (family) {
            case FLIGHT -> "....#....|....#....|...###...|...#o#...|..##o##..|.##.o.##.|##..o..##|....o....|...o.o...";
            case POWER -> ".....##..|....##...|...##....|..#####..|....##...|...##....|..##.....|.##......|.........";
            case SENSORS -> "..####...|.#....#..|#..##..#.|#.#oo#.#.|#.#oo#.#.|#..##..#.|.#....##.|..####.##|.......##";
            case COLLISIONS -> "#...#...#|.#..#..#.|..#...#..|....o....|##.ooo.##|....o....|..#...#..|.#..#..#.|"
                    + "#...#...#";
            case SHIELDS -> "#########|#ooooooo#|#ooooooo#|#ooooooo#|.#ooooo#.|.#ooooo#.|..#ooo#..|...#o#...|....#....";
            case WEAPONS -> "....#....|..#####..|.#..#..#.|.#.....#.|###.o.###|.#.....#.|.#..#..#.|..#####..|....#....";
            case DAMAGE -> "......##.|.....##..|.....#..#|....#####|...###.#.|..###....|.###.....|###......|.#.......";
            case AIR -> "..###....|.....#...|######...|.........|########.|........#|#####..#.|.....#...|...##....";
            case CREW -> "...###...|..#ooo#..|..#ooo#..|...###...|.........|..#####..|.#ooooo#.|#ooooooo#|#########";
            case SPACE -> ".........|...###..#|..#ooo##.|.#oooo##.|.#oo##o#.|.###ooo#.|##ooo#...|#..###...|.........";
            case ENGINE -> "..#...#..|..#...#..|.#######.|.#ooooo#.|.#ooooo#.|.#######.|...#.#...|..#o.o#..|..o...o..";
            case NETWORK -> "....#....|...#.#...|....#....|....#....|.#######.|.#..#..#.|###.#.###|#.###.#.#|###.#.###";
            case SAVING -> "########.|#o###oo##|#o###ooo#|#ooooooo#|#o#####o#|#o#...#o#|#o#...#o#|#o#...#o#|#########";
            case SESSION -> "...###...|.#.#o#.#.|###ooo###|.#o.#.o#.|#oo###oo#|.#o.#.o#.|###ooo###|.#.#o#.#.|...###...";
        };
    }

    /** Draws it with each of its pixels {@code scale} wide. */
    static void draw(GuiGraphics g, SystemFamily family, double x, double y, double scale, int argb) {
        String art = pixels(family);
        int half = TickInk.argb((argb >>> 24) * 9 / 20, argb);
        int row = 0;
        int column = 0;
        for (int i = 0; i < art.length(); i++) {
            char c = art.charAt(i);
            if (c == '|') {
                row++;
                column = 0;
                continue;
            }
            int run = 1;
            while (i + 1 < art.length() && art.charAt(i + 1) == c) {
                i++;
                run++;
            }
            if (c != '.') {
                TickShapes.box(g, x + column * scale, y + row * scale, x + (column + run) * scale,
                        y + (row + 1) * scale, c == '#' ? argb : half);
            }
            column += run;
        }
    }
}
