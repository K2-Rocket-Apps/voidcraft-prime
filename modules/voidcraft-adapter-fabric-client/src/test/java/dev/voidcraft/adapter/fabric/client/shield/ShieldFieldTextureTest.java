package dev.voidcraft.adapter.fabric.client.shield;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.image.BufferedImage;
import java.io.IOException;
import java.io.InputStream;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * The committed shield-field atlas has the layout {@link ShieldFieldAtlas} and the renderer
 * assume: a structured lattice in the top tile, a soft disc in the bottom one, every texel white.
 *
 * <p>Opened with {@code ImageIO} from the client resource root rather than through Minecraft's
 * resource manager, so it runs on every build with no game. The repository shipped no effect
 * textures before Issue #150; this is the first, and this test is what keeps the renderer from
 * silently binding the missing-texture checkerboard if the asset moves or its layout changes.
 */
class ShieldFieldTextureTest {

    private static BufferedImage atlas() throws IOException {
        String resource = "/assets/voidcraft/" + ShieldFieldAtlas.TEXTURE_PATH;
        try (InputStream in = ShieldFieldTextureTest.class.getResourceAsStream(resource)) {
            assertNotNull(in, resource + " must be on the client resource root");
            BufferedImage image = ImageIO.read(in);
            assertNotNull(image, resource + " must decode as an image");
            return image;
        }
    }

    private static int alpha(BufferedImage image, int x, int y) {
        return (image.getRGB(x, y) >>> 24) & 0xFF;
    }

    @Test
    @DisplayName("the atlas is two stacked square tiles of the size the renderer maps into")
    void atlasHasTheDeclaredLayout() throws IOException {
        BufferedImage image = atlas();
        assertEquals(ShieldFieldAtlas.WIDTH, image.getWidth());
        assertEquals(ShieldFieldAtlas.HEIGHT, image.getHeight());
        assertEquals(2 * ShieldFieldAtlas.WIDTH, ShieldFieldAtlas.HEIGHT, "two square tiles");
        assertTrue(ShieldFieldAtlas.LATTICE_V1 < ShieldFieldAtlas.DISC_V0,
                "the lattice mapping stops short of the disc tile, above the gutter");
        assertEquals(ShieldFieldAtlas.GUTTER_ROWS,
                Math.round((ShieldFieldAtlas.DISC_V0 - ShieldFieldAtlas.LATTICE_V1)
                        * ShieldFieldAtlas.HEIGHT),
                "the gap between them is exactly the gutter");
    }

    @Test
    @DisplayName("the gutter between the tiles is fully transparent, so linear sampling at the "
            + "disc's top edge cannot pick up a lattice wall")
    void gutterIsTransparent() throws IOException {
        BufferedImage image = atlas();
        int tile = ShieldFieldAtlas.WIDTH;
        for (int y = tile - ShieldFieldAtlas.GUTTER_ROWS; y < tile; y++) {
            for (int x = 0; x < tile; x++) {
                assertEquals(0, alpha(image, x, y), "gutter texel " + x + "," + y);
            }
        }
    }

    @Test
    @DisplayName("the atlas is uploaded with linear filtering and clamped addressing")
    void metadataAsksForBlurAndClamp() throws IOException {
        String resource = "/assets/voidcraft/" + ShieldFieldAtlas.TEXTURE_PATH + ".mcmeta";
        try (InputStream in = ShieldFieldTextureTest.class.getResourceAsStream(resource)) {
            assertNotNull(in, resource + " must sit beside the atlas");
            String json = new String(in.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8)
                    .replaceAll("\\s", "");
            assertTrue(json.contains("\"blur\":true"), "linear filtering: " + json);
            assertTrue(json.contains("\"clamp\":true"), "clamped addressing: " + json);
        }
    }

    @Test
    @DisplayName("every texel is white, so the vertex colour alone decides the hue")
    void everyTexelIsWhite() throws IOException {
        BufferedImage image = atlas();
        for (int y = 0; y < image.getHeight(); y++) {
            for (int x = 0; x < image.getWidth(); x++) {
                if (alpha(image, x, y) == 0) {
                    continue;
                }
                assertEquals(0xFFFFFF, image.getRGB(x, y) & 0xFFFFFF, "texel " + x + "," + y);
            }
        }
    }

    @Test
    @DisplayName("the lattice tile is a structured surface: opaque walls around faint cells")
    void latticeTileIsStructured() throws IOException {
        BufferedImage image = atlas();
        int tile = ShieldFieldAtlas.WIDTH;
        int walls = 0;
        int cells = 0;
        for (int y = 0; y < tile - ShieldFieldAtlas.GUTTER_ROWS; y++) {
            for (int x = 0; x < tile; x++) {
                int alpha = alpha(image, x, y);
                assertTrue(alpha > 0, "no texel of the lattice is fully transparent: " + x + "," + y);
                if (alpha == 0xFF) {
                    walls++;
                } else if (alpha < 0x80) {
                    cells++;
                }
            }
        }
        int texels = tile * (tile - ShieldFieldAtlas.GUTTER_ROWS);
        assertTrue(walls > texels / 20, "walls cover a visible fraction: " + walls);
        assertTrue(cells > texels / 2, "cells are the majority, so the walls read as a lattice");
    }

    @Test
    @DisplayName("the disc tile is a soft spot: opaque at the centre, transparent at the rim, "
            + "falling monotonically between")
    void discTileIsASoftRadialFalloff() throws IOException {
        BufferedImage image = atlas();
        int tile = ShieldFieldAtlas.WIDTH;
        int top = tile;
        int centre = tile / 2;
        assertTrue(alpha(image, centre, top + centre) > 0xF0, "opaque at the centre");
        assertEquals(0, alpha(image, 0, top), "transparent at a corner");
        assertEquals(0, alpha(image, tile - 1, top + tile - 1), "transparent at the far corner");
        int previous = Integer.MAX_VALUE;
        for (int x = centre; x < tile; x++) {
            int alpha = alpha(image, x, top + centre);
            assertTrue(alpha <= previous, "alpha must not rise moving outward, at x=" + x);
            previous = alpha;
        }
        assertEquals(0, previous, "and reaches zero at the rim");
    }

    @Test
    @DisplayName("field coordinates map into the lattice tile and square corners onto the whole disc")
    void atlasMappingCoversEachTile() {
        assertEquals(ShieldFieldAtlas.LATTICE_V0, ShieldFieldAtlas.latticeV(0.0), 1e-7f);
        assertEquals(ShieldFieldAtlas.LATTICE_V1, ShieldFieldAtlas.latticeV(1.0), 1e-7f);
        assertEquals((ShieldFieldAtlas.LATTICE_V0 + ShieldFieldAtlas.LATTICE_V1) / 2.0f,
                ShieldFieldAtlas.latticeV(0.5), 1e-7f, "the anchor is mid-mapping");
        assertEquals(0.5f, ShieldFieldAtlas.u(0.5), 1e-7f);
        assertEquals(0.0f, ShieldFieldAtlas.discU(0));
        assertEquals(1.0f, ShieldFieldAtlas.discU(1));
        assertEquals(1.0f, ShieldFieldAtlas.discU(2));
        assertEquals(0.0f, ShieldFieldAtlas.discU(3));
        assertEquals(ShieldFieldAtlas.DISC_V0, ShieldFieldAtlas.discV(0));
        assertEquals(ShieldFieldAtlas.DISC_V0, ShieldFieldAtlas.discV(1));
        assertEquals(ShieldFieldAtlas.DISC_V1, ShieldFieldAtlas.discV(2));
        assertEquals(ShieldFieldAtlas.DISC_V1, ShieldFieldAtlas.discV(3));
    }
}
