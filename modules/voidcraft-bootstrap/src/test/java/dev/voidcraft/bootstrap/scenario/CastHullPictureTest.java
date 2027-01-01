package dev.voidcraft.bootstrap.scenario;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

import java.awt.image.BufferedImage;
import java.io.IOException;
import java.io.InputStream;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.Test;

/** Every hull the cast picker offers has a picture for it (ADR-0138), of the size the picker draws. */
class CastHullPictureTest {

    @Test
    void everyHullThatCanBeCastHasHerPicture() throws IOException {
        for (CastHull hull : CastHull.values()) {
            String path = "/assets/voidcraft/textures/gui/ship/" + hull.option().id() + ".png";
            try (InputStream in = CastHullPictureTest.class.getResourceAsStream(path)) {
                assertNotNull(in, path + ": draw it with scripts/render-ship-pictures.py");
                BufferedImage picture = ImageIO.read(in);
                assertEquals(160, picture.getWidth(), path);
                assertEquals(90, picture.getHeight(), path);
            }
        }
    }
}
