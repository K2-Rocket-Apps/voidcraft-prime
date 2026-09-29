package dev.voidcraft.bootstrap.scenario.cosco;

import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.EnumMap;
import java.util.Map;
import javax.imageio.ImageIO;

/**
 * Pictures of the generated Cosco, drawn headless with Java2D from a {@link CoscoRaster}: orthographic
 * silhouettes from the side, above, below, ahead and astern, an isometric view, a cutaway down her
 * centreline, and deck plans. They are for looking at, not asserting on — the tests assert.
 */
final class CoscoRender {

    private static final int SKY = 0x0B1018;
    private static final Map<CoscoBlocks.Block, Integer> COLOURS = new EnumMap<>(CoscoBlocks.Block.class);

    static {
        for (CoscoBlocks.Block block : CoscoBlocks.Block.values()) {
            COLOURS.put(block, 0x9A9C9E);
        }
        COLOURS.put(CoscoBlocks.Block.HULL_PLATE, 0xC4C9D0);
        COLOURS.put(CoscoBlocks.Block.ARMOUR, 0x5C636C);
        COLOURS.put(CoscoBlocks.Block.MARKING, 0x1C1F24);
        COLOURS.put(CoscoBlocks.Block.MARKING_LIGHT, 0xDDE1E6);
        COLOURS.put(CoscoBlocks.Block.SPALL_LINER, 0x7E7766);
        COLOURS.put(CoscoBlocks.Block.STRUCTURAL_RIB, 0xA2A8B0);
        COLOURS.put(CoscoBlocks.Block.BULKHEAD, 0x6A717A);
        COLOURS.put(CoscoBlocks.Block.VIEWPORT, 0x9BE7F2);
        COLOURS.put(CoscoBlocks.Block.PRESSURE_DOOR, 0xE0B040);
        COLOURS.put(CoscoBlocks.Block.BLAST_DOOR, 0xD08A2A);
        COLOURS.put(CoscoBlocks.Block.AIRLOCK_CONTROLLER, 0x38C8C8);
        COLOURS.put(CoscoBlocks.Block.CONDUIT, 0xE06030);
        COLOURS.put(CoscoBlocks.Block.BREAKER, 0xF0C020);
        COLOURS.put(CoscoBlocks.Block.REACTOR_CORE, 0x40D0F0);
        COLOURS.put(CoscoBlocks.Block.MAIN_ENGINE, 0xC03020);
        COLOURS.put(CoscoBlocks.Block.LIFT_ENGINE, 0x8A5040);
        COLOURS.put(CoscoBlocks.Block.THRUSTER, 0xA06050);
        COLOURS.put(CoscoBlocks.Block.BEAM_MOUNT, 0xF0B020);
        COLOURS.put(CoscoBlocks.Block.PHASER_ARRAY, 0xF08020);
        COLOURS.put(CoscoBlocks.Block.SPINAL_MOUNT, 0xFF5020);
        COLOURS.put(CoscoBlocks.Block.TRACTOR_EMITTER, 0x40E0C0);
        COLOURS.put(CoscoBlocks.Block.POINT_DEFENSE, 0xD09030);
        COLOURS.put(CoscoBlocks.Block.POINT_DEFENSE_CAPITAL, 0xD09030);
        COLOURS.put(CoscoBlocks.Block.LAUNCHER, 0x604020);
        COLOURS.put(CoscoBlocks.Block.MAGAZINE, 0x503018);
        COLOURS.put(CoscoBlocks.Block.SHIELD_EMITTER, 0x50A0FF);
        COLOURS.put(CoscoBlocks.Block.SEARCH_ARRAY, 0x40C080);
        COLOURS.put(CoscoBlocks.Block.SURVEY_ARRAY, 0x40C080);
        COLOURS.put(CoscoBlocks.Block.LIFE_SUPPORT, 0x30B040);
        COLOURS.put(CoscoBlocks.Block.GRAVITY_GENERATOR, 0x9040C0);
        COLOURS.put(CoscoBlocks.Block.TURBOLIFT, 0x7FC8E8);
        COLOURS.put(CoscoBlocks.Block.HULL_CAMERA, 0x303030);
        COLOURS.put(CoscoBlocks.Block.VIEWSCREEN, 0x101820);
        COLOURS.put(CoscoBlocks.Block.WALL_PANEL, 0xB0B4B8);
        COLOURS.put(CoscoBlocks.Block.CATWALK, 0x8C9094);
        COLOURS.put(CoscoBlocks.Block.GRATE, 0x5E6266);
        COLOURS.put(CoscoBlocks.Block.LIGHT_STRIP, 0xFFF4C0);
        COLOURS.put(CoscoBlocks.Block.SEA_LANTERN, 0xC8F4F0);
        COLOURS.put(CoscoBlocks.Block.SHROOMLIGHT, 0xFF9A40);
        COLOURS.put(CoscoBlocks.Block.RED_GLASS, 0xE8342C);
        COLOURS.put(CoscoBlocks.Block.BLUE_GLASS, 0x3458F0);
        COLOURS.put(CoscoBlocks.Block.LIGHT_BLUE_GLASS, 0x7EC4FF);
        COLOURS.put(CoscoBlocks.Block.GLASS, 0xC8E8F0);
        COLOURS.put(CoscoBlocks.Block.BLACK_CONCRETE, 0x101214);
        COLOURS.put(CoscoBlocks.Block.YELLOW_CONCRETE, 0xF0C020);
        COLOURS.put(CoscoBlocks.Block.LIGHT_BLUE_CONCRETE, 0x3AAFDA);
        COLOURS.put(CoscoBlocks.Block.GRASS_BLOCK, 0x5C9A3C);
        COLOURS.put(CoscoBlocks.Block.MOSS_BLOCK, 0x5A7A30);
        COLOURS.put(CoscoBlocks.Block.QUARTZ_STAIRS, 0xECE6DC);
        COLOURS.put(CoscoBlocks.Block.SMOOTH_QUARTZ, 0xE4DED4);
        COLOURS.put(CoscoBlocks.Block.RED_CARPET, 0xA02828);
        COLOURS.put(CoscoBlocks.Block.GRAY_CARPET, 0x4A4E54);
        COLOURS.put(CoscoBlocks.Block.BLUE_CARPET, 0x34448C);
        COLOURS.put(CoscoBlocks.Block.BARREL, 0x80582C);
        COLOURS.put(CoscoBlocks.Block.BOOKSHELF, 0x8A6A40);
        COLOURS.put(CoscoBlocks.Block.WHITE_WOOL, 0xF0F0F0);
        COLOURS.put(CoscoBlocks.Block.LIGHT_BLUE_WOOL, 0x70B8E0);
        COLOURS.put(CoscoBlocks.Block.BLUE_WOOL, 0x3848A8);
    }

    private final CoscoRaster raster;

    CoscoRender(CoscoRaster raster) {
        this.raster = raster;
    }

    static int colour(CoscoBlocks.Block block) {
        return COLOURS.getOrDefault(block, 0x9A9C9E);
    }

    private static int shade(int rgb, double f) {
        int r = (int) Math.min(255, ((rgb >> 16) & 255) * f);
        int g = (int) Math.min(255, ((rgb >> 8) & 255) * f);
        int b = (int) Math.min(255, (rgb & 255) * f);
        return (r << 16) | (g << 8) | b;
    }

    private static boolean glows(CoscoBlocks.Block block) {
        return block.role() == CoscoBlocks.Role.GLOW || block == CoscoBlocks.Block.VIEWPORT;
    }

    /** An orthographic view along one axis from one side: first block met, shaded by depth. */
    BufferedImage view(char axis, boolean fromHigh, int scale) {
        CoscoRaster r = raster;
        int w;
        int h;
        switch (axis) {
            case 'x' -> {
                w = r.sizeZ;
                h = r.sizeY;
            }
            case 'y' -> {
                w = r.sizeX;
                h = r.sizeZ;
            }
            default -> {
                w = r.sizeX;
                h = r.sizeY;
            }
        }
        BufferedImage image = new BufferedImage(w * scale, h * scale, BufferedImage.TYPE_INT_RGB);
        for (int u = 0; u < w; u++) {
            for (int v = 0; v < h; v++) {
                fill(image, u, v, scale, SKY);
            }
        }
        for (int u = 0; u < w; u++) {
            for (int v = 0; v < h; v++) {
                int rgb;
                int depthSpan = axis == 'x' ? r.sizeX : axis == 'y' ? r.sizeY : r.sizeZ;
                for (int t = 0; t < depthSpan; t++) {
                    int d = fromHigh ? depthSpan - 1 - t : t;
                    int x;
                    int y;
                    int z;
                    int px;
                    int py;
                    switch (axis) {
                        case 'x' -> {
                            x = r.minX + d;
                            z = r.minZ + u;
                            y = r.minY + v;
                            // Bow to the right from starboard; from port the bow is on the left.
                            px = fromHigh ? w - 1 - u : u;
                            py = h - 1 - v;
                        }
                        case 'y' -> {
                            y = r.minY + d;
                            x = r.minX + u;
                            z = r.minZ + v;
                            // From above, bow up and starboard right; from below, bow up and port right.
                            px = fromHigh ? w - 1 - u : u;
                            py = h - 1 - v;
                        }
                        default -> {
                            z = r.minZ + d;
                            x = r.minX + u;
                            y = r.minY + v;
                            // From ahead, port is on the right; from astern, starboard is.
                            px = fromHigh ? u : w - 1 - u;
                            py = h - 1 - v;
                        }
                    }
                    CoscoBlocks.Block block = r.at(x, y, z);
                    if (block != null) {
                        double depth = t / (double) depthSpan;
                        double f = glows(block) ? 1.0 : 1.05 - 0.55 * depth;
                        boolean lit = r.at(x, y + 1, z) == null;
                        rgb = shade(colour(block), lit && axis != 'y' ? f * 1.08 : f);
                        fill(image, px, py, scale, rgb);
                        break;
                    }
                }
            }
        }
        return image;
    }

    /** An isometric view from above her starboard bow, painter's algorithm, each block a small cube. */
    BufferedImage isometric(int scale) {
        CoscoRaster r = raster;
        int w = (r.sizeX + r.sizeZ) * scale + 4;
        int h = ((r.sizeX + r.sizeZ) / 2 + r.sizeY) * scale + 4;
        BufferedImage image = new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB);
        for (int i = 0; i < w; i++) {
            for (int j = 0; j < h; j++) {
                image.setRGB(i, j, SKY);
            }
        }
        // Draw far to near: the viewer is at −X (starboard), +Z (ahead), above.
        for (int x = r.maxX(); x >= r.minX; x--) {
            for (int z = r.minZ; z <= r.maxZ(); z++) {
                for (int y = r.minY; y <= r.maxY(); y++) {
                    CoscoBlocks.Block block = r.at(x, y, z);
                    if (block == null) {
                        continue;
                    }
                    boolean top = r.at(x, y + 1, z) == null;
                    boolean side = r.at(x - 1, y, z) == null;
                    boolean front = r.at(x, y, z + 1) == null;
                    if (!top && !side && !front) {
                        continue;
                    }
                    int sx = ((r.maxX() - x) + (z - r.minZ)) * scale;
                    int sy = (int) Math.round((((r.maxX() - x) - (z - r.minZ)) / 2.0 + r.sizeZ / 2.0
                            + (r.maxY() - y)) * scale);
                    int base = colour(block);
                    int rgb = glows(block) ? base : shade(base, top ? 1.05 : side ? 0.82 : 0.66);
                    for (int i = 0; i < scale * 2 && sx + i < w; i++) {
                        for (int j = 0; j < scale && sy + j < h; j++) {
                            if (sx + i >= 0 && sy + j >= 0) {
                                image.setRGB(sx + i, sy + j, rgb);
                            }
                        }
                    }
                }
            }
        }
        return image;
    }

    /** A slice through the hull at one x: everything cut, seen from starboard, bow to the right. */
    BufferedImage cutaway(int x, int scale) {
        CoscoRaster r = raster;
        BufferedImage image = new BufferedImage(r.sizeZ * scale, r.sizeY * scale, BufferedImage.TYPE_INT_RGB);
        for (int z = r.minZ; z <= r.maxZ(); z++) {
            for (int y = r.minY; y <= r.maxY(); y++) {
                CoscoBlocks.Block block = r.at(x, y, z);
                int rgb = block == null ? (inside(x, y, z) ? 0x26303A : SKY) : colour(block);
                fill(image, z - r.minZ, r.maxY() - y, scale, rgb);
            }
        }
        return image;
    }

    /** A deck plan: the slice one cell above a floor, seen from above, bow up. */
    BufferedImage plan(int feetY, int scale) {
        CoscoRaster r = raster;
        BufferedImage image = new BufferedImage(r.sizeX * scale, r.sizeZ * scale, BufferedImage.TYPE_INT_RGB);
        for (int x = r.minX; x <= r.maxX(); x++) {
            for (int z = r.minZ; z <= r.maxZ(); z++) {
                CoscoBlocks.Block block = r.at(x, feetY, z);
                int rgb;
                if (block == null) {
                    CoscoBlocks.Block floor = r.at(x, feetY - 1, z);
                    rgb = floor == null ? SKY : shade(colour(floor), 0.45);
                } else {
                    rgb = colour(block);
                }
                fill(image, r.maxX() - x, r.maxZ() - z, scale, rgb);
            }
        }
        return image;
    }

    private boolean inside(int x, int y, int z) {
        return raster.hull.shape().inside(x, y, z);
    }

    private static void fill(BufferedImage image, int px, int py, int scale, int rgb) {
        for (int i = 0; i < scale; i++) {
            for (int j = 0; j < scale; j++) {
                image.setRGB(px * scale + i, py * scale + j, rgb);
            }
        }
    }

    static void write(BufferedImage image, Path file) throws IOException {
        Files.createDirectories(file.getParent());
        ImageIO.write(image, "png", file.toFile());
    }
}
