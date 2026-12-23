package dev.voidcraft.client.warp;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.client.bridge.AccessibilityConfig;
import dev.voidcraft.client.warp.WarpOutsideConductor.Frame;
import dev.voidcraft.model.space.Rotation;
import dev.voidcraft.model.warp.Warp;
import dev.voidcraft.model.warp.Warp.EventKind;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.Test;

/** The blocks of a warp seen from outside under a shader pack, which lays its fog over what writes its depth. */
class FarFirstTest {

    private static final long S = 1_000_000_000L;

    /** Every face as its four corners, in the order it was drawn. */
    private static final class Drawn implements OutsidePlain.Faces {
        final List<float[]> faces = new ArrayList<>();
        private int corner = 4;

        @Override
        public void corner(double x, double y, double z, float red, float green, float blue, float alpha) {
            if (corner == 4) {
                faces.add(new float[28]);
                corner = 0;
            }
            System.arraycopy(new float[] {(float) x, (float) y, (float) z, red, green, blue, alpha}, 0,
                    faces.get(faces.size() - 1), 7 * corner++, 7);
        }

        double away(int face) {
            double sum = 0;
            for (int axis = 0; axis < 3; axis++) {
                float[] f = faces.get(face);
                sum += Math.pow((f[axis] + f[axis + 7] + f[axis + 14] + f[axis + 21]) / 4, 2);
            }
            return Math.sqrt(sum);
        }
    }

    @Test
    void aPacksFogIsKeptOffTheBlocks() {
        assertFalse(OutsidePlain.blockDepth(true), "what writes its depth goes into the pack's fog");
        assertTrue(OutsidePlain.blockDepth(false), "without a pack the depth buffer sorts them");
    }

    /** The picture's alpha is what the pass that lights hulls from the sun goes by; a pack turns that pass off. */
    @Test
    void theSunDoesNotLightTheBlocksASecondTime() {
        assertEquals(0, OutsidePlain.blockAlpha(false), "lit already: the sunlight pass leaves them alone");
        assertEquals(1, OutsidePlain.blockAlpha(true), "a pack may throw away what has no alpha");
    }

    @Test
    void theFarthestBlockIsDrawnFirstAndNoneIsLost() {
        WarpOutsideConductor outside = new WarpOutsideConductor();
        outside.add(new Warp.Event(EventKind.DEPART, 1, new Warp.Sighting(0, 0, 0, 43, 43, 129, Rotation.IDENTITY, 0,
                0, 0), false, 0), 0);
        OutsidePlain plain = new OutsidePlain();
        OutsideView view = new OutsideView();
        FarFirst sorted = new FarFirst(OutsidePlain.MAX_FACES);
        for (long now = S / 10; now < 2 * S; now += S / 2) {
            outside.count(now);
            Frame frame = outside.frame(0, now, AccessibilityConfig.defaults());
            assertTrue(view.look(frame, clip(), 129, 43, 300, 720));
            Drawn asTheyCome = new Drawn();
            Drawn drawn = new Drawn();
            int faces = plain.blocks(frame, view, OutsidePlain.MAX_FACES, asTheyCome);
            assertEquals(faces, plain.blocks(frame, view, OutsidePlain.MAX_FACES, sorted));
            sorted.write(drawn);
            assertTrue(faces > 300, faces + " faces");
            assertEquals(faces, drawn.faces.size(), "every one once, and none of the frame before");
            for (int i = 1; i < faces; i++) {
                assertTrue(drawn.away(i) <= drawn.away(i - 1) + 1e-2, "a face " + drawn.away(i)
                        + " m off is drawn after one " + drawn.away(i - 1) + " m off");
            }
            asTheyCome.faces.sort((a, b) -> Arrays.compare(a, b));
            drawn.faces.sort((a, b) -> Arrays.compare(a, b));
            for (int i = 0; i < faces; i++) {
                assertArrayEquals(asTheyCome.faces.get(i), drawn.faces.get(i));
            }
        }
    }

    @Test
    void whatDoesNotFitIsLeftOut() {
        FarFirst two = new FarFirst(2);
        for (int face = 1; face <= 3; face++) {
            for (int corner = 0; corner < 4; corner++) {
                two.corner(0, 0, face, 0, 0, 0, 1);
            }
        }
        Drawn drawn = new Drawn();
        two.write(drawn);
        two.write(drawn);
        assertEquals(2, drawn.faces.size());
    }

    private static float[] clip() {
        double g = 1 / Math.tan(Math.toRadians(35));
        double near = .05;
        double far = 768;
        return new float[] {(float) (g * 9 / 16), 0, 0, 0, 0, (float) g, 0, 0, 0, 0,
            (float) ((far + near) / (near - far)), -1, 0, 0, (float) (2 * far * near / (near - far)), 0};
    }
}
