package dev.voidcraft.client.viewscreen;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** A second world cannot be drawn inside a frame that Fabulous graphics or a shader pack puts together. */
class ExteriorPictureTest {

    @Test
    @DisplayName("Fast and Fancy show the world, at warp too")
    void world() {
        assertEquals(ExteriorPicture.WORLD, ExteriorPicture.of(false, false, false));
        assertEquals(ExteriorPicture.WORLD, ExteriorPicture.of(false, false, true));
    }

    @Test
    @DisplayName("under a shader pack no second world is drawn into the pack's frame")
    void shaderPack() {
        assertEquals(ExteriorPicture.NONE, ExteriorPicture.of(false, true, false));
        assertEquals(ExteriorPicture.NONE, ExteriorPicture.of(true, false, false), "nor into Fabulous graphics'");
        assertEquals(ExteriorPicture.NONE, ExteriorPicture.of(true, true, false));
    }

    @Test
    @DisplayName("at warp the sky alone is drawn there, so her bridge sees the bore")
    void warp() {
        assertEquals(ExteriorPicture.SKY, ExteriorPicture.of(false, true, true));
        assertEquals(ExteriorPicture.SKY, ExteriorPicture.of(true, false, true));
    }
}
