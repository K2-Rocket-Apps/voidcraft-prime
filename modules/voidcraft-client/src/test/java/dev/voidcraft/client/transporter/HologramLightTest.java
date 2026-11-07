package dev.voidcraft.client.transporter;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** Plan section 6.4's light: key above the bow-port quarter, cool fill from below, ambient 0.35. */
class HologramLightTest {

    @Test
    @DisplayName("the top is brightest, the bow and port sides lit, the stern and starboard in ambient, the keel cool")
    void light() {
        float up = HologramLight.of(AppearanceGrid.Face.UP, false)[0];
        float bow = HologramLight.of(AppearanceGrid.Face.SOUTH, false)[0];
        float port = HologramLight.of(AppearanceGrid.Face.EAST, false)[0];
        float stern = HologramLight.of(AppearanceGrid.Face.NORTH, false)[0];
        float starboard = HologramLight.of(AppearanceGrid.Face.WEST, false)[0];
        float[] keel = HologramLight.of(AppearanceGrid.Face.DOWN, false);
        assertTrue(up > bow && bow > stern, up + " " + bow + " " + stern);
        assertTrue(port > starboard);
        assertTrue(Math.abs(stern - HologramLight.AMBIENT) < 1e-6, "the stern keeps only the ambient");
        assertTrue(keel[2] > keel[0], "the fill from below is cool");
        assertArrayEquals(new float[] {1f, 1f, 1f}, HologramLight.of(AppearanceGrid.Face.WEST, true), "a light glows");
    }
}
