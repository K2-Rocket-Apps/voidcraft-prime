package dev.voidcraft.adapter.fabric.client.shield;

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
 * The bubble's energy tile (ADR-0063 D10) is where the renderer looks for it, white, and seamless:
 * the bubble repeats it across every face, so an edge that did not continue into the opposite edge
 * would draw a visible grid of seams over the whole shell.
 */
class ShieldBubbleTextureTest {

    private static BufferedImage tile() throws IOException {
        String resource = "/assets/voidcraft/" + ShieldFieldRenderer.BUBBLE_TEXTURE_PATH;
        try (InputStream in = ShieldBubbleTextureTest.class.getResourceAsStream(resource)) {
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
    @DisplayName("one white square tile: a glow with no holes, and veins brighter than the cloud")
    void whiteSquareGlow() throws IOException {
        BufferedImage image = tile();
        assertEquals(128, image.getWidth());
        assertEquals(128, image.getHeight());
        int lowest = 255;
        int highest = 0;
        for (int y = 0; y < 128; y++) {
            for (int x = 0; x < 128; x++) {
                assertEquals(0xFFFFFF, image.getRGB(x, y) & 0xFFFFFF, "white at " + x + "," + y);
                lowest = Math.min(lowest, alpha(image, x, y));
                highest = Math.max(highest, alpha(image, x, y));
            }
        }
        assertTrue(lowest >= 40, "the whole field glows, with no holes in it: lowest alpha " + lowest);
        assertTrue(highest - lowest >= 120, "and it has structure: alpha " + lowest + " to " + highest);
    }

    @Test
    @DisplayName("each edge continues into the opposite one, no more abruptly than anywhere inside")
    void seamless() throws IOException {
        BufferedImage image = tile();
        int inside = 0;
        int seam = 0;
        for (int i = 0; i < 128; i++) {
            for (int step = 1; step < 127; step++) {
                inside = Math.max(inside, Math.abs(alpha(image, step, i) - alpha(image, step - 1, i)));
                inside = Math.max(inside, Math.abs(alpha(image, i, step) - alpha(image, i, step - 1)));
            }
            seam = Math.max(seam, Math.abs(alpha(image, 0, i) - alpha(image, 127, i)));
            seam = Math.max(seam, Math.abs(alpha(image, i, 0) - alpha(image, i, 127)));
        }
        assertTrue(seam <= inside, "seam step " + seam + " against " + inside + " inside the tile");
    }

    @Test
    @DisplayName("the tile is uploaded with linear filtering and repeating addressing")
    void metadataAsksForBlurAndRepeat() throws IOException {
        String resource = "/assets/voidcraft/" + ShieldFieldRenderer.BUBBLE_TEXTURE_PATH + ".mcmeta";
        try (InputStream in = ShieldBubbleTextureTest.class.getResourceAsStream(resource)) {
            assertNotNull(in, resource + " must sit beside the tile");
            String json = new String(in.readAllBytes(), StandardCharsets.UTF_8).replaceAll("\\s", "");
            assertTrue(json.contains("\"blur\":true"), "linear filtering: " + json);
            assertTrue(json.contains("\"clamp\":false"), "repeating addressing: " + json);
        }
    }
}
