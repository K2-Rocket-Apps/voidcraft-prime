package dev.voidcraft.client.warp;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.client.bridge.AccessibilityConfig;
import dev.voidcraft.client.warp.WarpOutsideConductor.Frame;
import dev.voidcraft.model.space.Rotation;
import dev.voidcraft.model.warp.Warp;
import dev.voidcraft.model.warp.Warp.EventKind;
import java.util.Arrays;
import org.junit.jupiter.api.Test;

/** The warp seen from outside with a shader pack on: plain coloured faces, and never too many. */
class OutsidePlainTest {

    private static final long S = 1_000_000_000L;
    private static final double FAR = 768;

    /** Checks every corner and remembers how far they reach and how bright they are. */
    private static final class Seen implements OutsidePlain.Faces {
        int corners;
        double nearest = Double.MAX_VALUE;
        double farthest;
        double light;

        @Override
        public void corner(double x, double y, double z, float red, float green, float blue, float alpha) {
            corners++;
            double far = Math.sqrt(x * x + y * y + z * z);
            assertTrue(Double.isFinite(far));
            assertTrue(far < FAR, "nothing is cut off by the far plane");
            assertTrue(red >= 0 && red <= 1 && green >= 0 && green <= 1 && blue >= 0 && blue <= 1);
            assertTrue(alpha >= 0 && alpha <= 1);
            nearest = Math.min(nearest, far);
            farthest = Math.max(farthest, far);
            light += (red + green + blue) * alpha;
        }
    }

    private static float[] clip() {
        double g = 1 / Math.tan(Math.toRadians(35));
        double near = .05;
        return new float[] {(float) (g * 9 / 16), 0, 0, 0, 0, (float) g, 0, 0, 0, 0,
            (float) ((FAR + near) / (near - FAR)), -1, 0, 0, (float) (2 * FAR * near / (near - FAR)), 0};
    }

    private static WarpOutsideConductor going(EventKind kind, float half, int moment) {
        WarpOutsideConductor outside = new WarpOutsideConductor();
        outside.add(new Warp.Event(kind, 1, new Warp.Sighting(0, 0, 0, half, half, half * 3, Rotation.IDENTITY, 0, 0,
                0), false, moment), 0);
        return outside;
    }

    @Test
    void everyMomentIsDrawnWithinItsBoundForEveryHull() {
        OutsidePlain plain = new OutsidePlain();
        OutsideView view = new OutsideView();
        for (float half : new float[] {7, 43, 133}) {
            for (EventKind kind : new EventKind[] {EventKind.FORMING, EventKind.SPINNING_UP, EventKind.DEPART,
                    EventKind.OPENING, EventKind.ARRIVE, EventKind.DROP_OUT}) {
                WarpOutsideConductor outside = going(kind, half, kind == EventKind.FORMING ? 900 : 0);
                boolean lit = false;
                for (long now = S / 100; now < 2 * S; now += S / 10) {
                    outside.count(now);
                    Frame frame = outside.frame(0, now, AccessibilityConfig.defaults());
                    assertTrue(view.look(frame, clip(), half * 3, half, half * 7, 720));
                    view.light(0, 1, 0);
                    Seen blocks = new Seen();
                    int faces = plain.blocks(frame, view, OutsidePlain.MAX_FACES, blocks);
                    assertEquals(faces * 4, blocks.corners);
                    assertTrue(faces <= OutsidePlain.MAX_FACES / 2, faces + " faces for one ship");
                    Seen light = new Seen();
                    int more = plain.light(frame, view, OutsidePlain.MAX_FACES, light);
                    assertEquals(more * 4, light.corners);
                    assertTrue(more <= 240);
                    lit |= light.light > 0;
                    if (kind == EventKind.FORMING && now > S / 3 || kind == EventKind.DEPART && now < S / 2) {
                        assertTrue(faces > 500, kind + ": the cage is there");
                        assertTrue(blocks.nearest < half * 7, "round the ship");
                    }
                }
                assertTrue(lit || kind == EventKind.FORMING, kind + " has light");
            }
        }
    }

    @Test
    void itStopsAtWhatItIsAllowed() {
        OutsidePlain plain = new OutsidePlain();
        OutsideView view = new OutsideView();
        WarpOutsideConductor outside = going(EventKind.DEPART, 43, 0);
        Frame frame = outside.frame(0, S / 10, AccessibilityConfig.defaults());
        view.look(frame, clip(), 100, 50, 300, 720);
        for (int allowed : new int[] {0, 1, 2, 3, 100}) {
            Seen seen = new Seen();
            assertTrue(plain.blocks(frame, view, allowed, seen) <= allowed);
            assertTrue(plain.light(frame, view, allowed, seen) <= allowed);
            assertTrue(seen.corners <= allowed * 8);
        }
        Seen seen = new Seen();
        assertEquals(100, plain.blocks(frame, view, 100, seen), 3);
        assertTrue(plain.light(frame, view, 100, seen) > 10);
    }

    @Test
    void aPictureThatHasFadedHasNoBlocks() {
        OutsidePlain plain = new OutsidePlain();
        OutsideView view = new OutsideView();
        WarpOutsideConductor outside = going(EventKind.DEPART, 43, 0);
        Frame frame = outside.frame(0, WarpOutsideConductor.DEPART_NANOS - 1, AccessibilityConfig.defaults());
        view.look(frame, clip(), 100, 50, 300, 720);
        assertEquals(0, plain.blocks(frame, view, 1_000, new Seen()));
        frame = outside.frame(0, S, AccessibilityConfig.defaults());
        assertTrue(plain.blocks(frame, view, 1_000, new Seen()) > 0);
    }

    @Test
    void theDoorFacesWhoeverLooks() {
        OutsidePlain plain = new OutsidePlain();
        OutsideView view = new OutsideView();
        WarpOutsideConductor outside = going(EventKind.SPINNING_UP, 43, 50);
        outside.count(S);
        Frame frame = outside.frame(0, S, AccessibilityConfig.defaults());
        for (int i = 0; i < frame.cardCount; i++) {
            if (frame.cards[i].kind != WarpOutsideConductor.Card.DOOR) {
                frame.cards[i].amounts[0] = 0;
            }
        }
        // From 600 m abeam of it: this view looks along -z, so she goes from left to right across it.
        double[] wide = new double[] {1e9, -1e9, 1e9, -1e9};
        for (Rotation course : new Rotation[] {Rotation.IDENTITY, Rotation.normalized(0, 1, 0, 1)}) {
            frame.attitude[1] = (float) course.y();
            frame.attitude[3] = (float) course.w();
            double at = frame.door[0] * frame.scale;
            double turned = course.y() == 0 ? 0 : at;
            assertTrue(view.look(frame, clip(), turned, 0, at - turned + 600, 720));
            Arrays.fill(wide, 0);
            assertTrue(plain.light(frame, view, 1_000, (x, y, z, red, green, blue, alpha) -> {
                if (alpha > 0) {
                    wide[0] = Math.min(wide[0], x);
                    wide[1] = Math.max(wide[1], x);
                    wide[2] = Math.min(wide[2], y);
                    wide[3] = Math.max(wide[3], y);
                }
            }) > 0);
            assertTrue(wide[3] - wide[2] > frame.door[1] * frame.scale, "it is as high as it is");
            assertEquals(wide[3] - wide[2], wide[1] - wide[0], 1, "and as wide, from ahead of her and from abeam");
        }
    }
}
