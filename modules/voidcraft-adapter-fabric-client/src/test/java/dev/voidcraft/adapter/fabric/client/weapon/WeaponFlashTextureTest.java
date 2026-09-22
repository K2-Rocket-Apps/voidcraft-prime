package dev.voidcraft.adapter.fabric.client.weapon;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.image.BufferedImage;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * The committed weapon-flash texture has the layout {@link WeaponFlashAtlas} and the renderer
 * assume: a soft radial falloff, opaque at the centre, transparent at the rim, every texel white.
 *
 * <p>Opened with {@code ImageIO} from the client resource root rather than through Minecraft's
 * resource manager, so it runs on every build with no game, mirroring {@code
 * ShieldFieldTextureTest}. Before Issue #187 the two flash billboards were untextured {@code
 * POSITION_COLOR} squares; this is what keeps the renderer from silently binding the
 * missing-texture checkerboard if the asset moves or its layout changes.
 */
class WeaponFlashTextureTest {

    private static BufferedImage texture() throws IOException {
        String resource = "/assets/voidcraft/" + WeaponFlashAtlas.TEXTURE_PATH;
        try (InputStream in = WeaponFlashTextureTest.class.getResourceAsStream(resource)) {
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
    @DisplayName("the texture is the one square tile the renderer maps a billboard onto")
    void textureHasTheDeclaredLayout() throws IOException {
        BufferedImage image = texture();
        assertEquals(WeaponFlashAtlas.SIZE, image.getWidth());
        assertEquals(WeaponFlashAtlas.SIZE, image.getHeight());
    }

    @Test
    @DisplayName("the texture is uploaded with linear filtering and clamped addressing")
    void metadataAsksForBlurAndClamp() throws IOException {
        String resource = "/assets/voidcraft/" + WeaponFlashAtlas.TEXTURE_PATH + ".mcmeta";
        try (InputStream in = WeaponFlashTextureTest.class.getResourceAsStream(resource)) {
            assertNotNull(in, resource + " must sit beside the texture");
            String json = new String(in.readAllBytes(), StandardCharsets.UTF_8)
                    .replaceAll("\\s", "");
            assertTrue(json.contains("\"blur\":true"), "linear filtering: " + json);
            assertTrue(json.contains("\"clamp\":true"), "clamped addressing: " + json);
        }
    }

    @Test
    @DisplayName("every texel is white, so the vertex colour alone decides the hue")
    void everyTexelIsWhite() throws IOException {
        BufferedImage image = texture();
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
    @DisplayName("the texture is a soft spot: opaque at the centre, transparent at the rim, "
            + "falling monotonically between, so a flash has no hard edge")
    void textureIsASoftRadialFalloff() throws IOException {
        BufferedImage image = texture();
        int centre = WeaponFlashAtlas.SIZE / 2;
        assertTrue(alpha(image, centre, centre) > 0xF0, "opaque at the centre");
        assertEquals(0, alpha(image, 0, 0), "transparent at a corner");
        assertEquals(
                0, alpha(image, WeaponFlashAtlas.SIZE - 1, WeaponFlashAtlas.SIZE - 1),
                "transparent at the far corner");
        int previous = Integer.MAX_VALUE;
        for (int x = centre; x < WeaponFlashAtlas.SIZE; x++) {
            int a = alpha(image, x, centre);
            assertTrue(a <= previous, "alpha must not rise moving outward, at x=" + x);
            previous = a;
        }
        assertEquals(0, previous, "and reaches zero at the rim");
        // The very corner (45 degrees out) must already be fully transparent well inside the edge,
        // which is what makes a billboard read as a soft circle rather than a texture-mapped square
        // whose corners are still visibly filled.
        assertEquals(0, alpha(image, 2, 2), "the near-corner texels are outside the disc");
    }

    @Test
    @DisplayName("billboard corners map onto the whole tile")
    void atlasMappingCoversTheWholeTile() {
        assertEquals(0.0f, WeaponFlashAtlas.u(0), "bottomLeft");
        assertEquals(1.0f, WeaponFlashAtlas.v(0), "bottomLeft");
        assertEquals(0.0f, WeaponFlashAtlas.u(1), "topLeft");
        assertEquals(0.0f, WeaponFlashAtlas.v(1), "topLeft");
        assertEquals(1.0f, WeaponFlashAtlas.u(2), "topRight");
        assertEquals(0.0f, WeaponFlashAtlas.v(2), "topRight");
        assertEquals(1.0f, WeaponFlashAtlas.u(3), "bottomRight");
        assertEquals(1.0f, WeaponFlashAtlas.v(3), "bottomRight");
    }
}
