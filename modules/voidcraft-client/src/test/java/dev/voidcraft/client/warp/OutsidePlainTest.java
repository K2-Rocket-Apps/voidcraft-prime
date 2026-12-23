package dev.voidcraft.client.warp;

import static org.junit.jupiter.api.Assertions.assertEquals;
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
        return clip(FAR);
    }

    private static float[] clip(double far) {
        double g = 1 / Math.tan(Math.toRadians(35));
        double near = .05;
        return new float[] {(float) (g * 9 / 16), 0, 0, 0, 0, (float) g, 0, 0, 0, 0,
            (float) ((far + near) / (near - far)), -1, 0, 0, (float) (2 * far * near / (near - far)), 0};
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

    /** Keeps every face's corners: where they are from the ship's middle, and their colours. */
    private static final class Kept implements OutsidePlain.Faces {
        final double[] eye;
        final List<double[]> corners = new ArrayList<>();

        Kept(double... eye) {
            this.eye = eye;
        }

        @Override
        public void corner(double x, double y, double z, float red, float green, float blue, float alpha) {
            corners.add(new double[] {x + eye[0], y + eye[1], z + eye[2], red, green, blue, alpha});
        }

        int faces() {
            return corners.size() / 4;
        }

        double[] corner(int face, int number) {
            return corners.get(face * 4 + number);
        }

        /** One side of a face, from one corner to the next. */
        double[] side(int face, int from) {
            double[] a = corner(face, from);
            double[] b = corner(face, from + 1);
            return new double[] {b[0] - a[0], b[1] - a[1], b[2] - a[2]};
        }
    }

    /** What is drawn of a ship 43 m to each side and 43 m up, and 129 m long, some time after she goes or comes. */
    private static Kept drawn(EventKind kind, double seconds, boolean blocks) {
        WarpOutsideConductor outside = going(kind, 43, 0);
        long now = (long) (seconds * S);
        outside.count(now);
        Frame frame = outside.frame(0, now, AccessibilityConfig.defaults());
        OutsideView view = new OutsideView();
        // It reaches so far that nothing is drawn nearer than it is.
        assertTrue(view.look(frame, clip(1e5), 300, 60, 420, 720));
        view.light(0, 1, 0);
        Kept kept = new Kept(300, 60, 420);
        OutsidePlain plain = new OutsidePlain();
        if (blocks) {
            plain.blocks(frame, view, OutsidePlain.MAX_FACES, kept);
        } else {
            plain.light(frame, view, OutsidePlain.MAX_FACES, kept);
        }
        assertTrue(kept.faces() > 0);
        return kept;
    }

    @Test
    void struckBlocksAreGoldAndNotPaleYellow() {
        for (double seconds : new double[] {.1, .4}) {
            Kept kept = drawn(EventKind.DEPART, seconds, true);
            double[] mean = new double[3];
            int hot = 0;
            for (double[] corner : kept.corners) {
                if (corner[3] > .7) {
                    hot++;
                    for (int c = 0; c < 3; c++) {
                        mean[c] += corner[3 + c];
                    }
                }
            }
            assertTrue(hot > 200, hot + " bright corners at " + seconds + " s");
            // warp_cubes shows them as #E09650 or so.
            assertTrue(mean[1] < .75 * mean[0], seconds + " s: green " + mean[1] / mean[0] + " of the red");
            assertTrue(mean[2] < .5 * mean[0], seconds + " s: blue " + mean[2] / mean[0] + " of the red");
        }
    }

    @Test
    void aStruckBlockGlowsFromTheSideThatWasHit() {
        Kept kept = drawn(EventKind.DEPART, .1, true);
        int struck = 0;
        int shaded = 0;
        for (int face = 0; face < kept.faces(); face++) {
            double least = 1;
            double most = 0;
            for (int i = 0; i < 4; i++) {
                least = Math.min(least, kept.corner(face, i)[3]);
                most = Math.max(most, kept.corner(face, i)[3]);
            }
            if (most > .7) {
                struck++;
                shaded += most - least > .2 ? 1 : 0;
            }
        }
        assertTrue(struck > 100, struck + " bright faces");
        assertTrue(shaded > struck / 2, shaded + " of " + struck + " bright faces are not one flat colour");
    }

    @Test
    void aStruckBlockIsDrawnOutAndThenTumbles() {
        double before = 0;
        double after = 0;
        Kept waiting = drawn(EventKind.SPINNING_UP, 1.5, true);
        for (int face = 0; face < waiting.faces(); face++) {
            before = Math.max(before, Math.abs(waiting.side(face, 0)[2]));
        }
        Kept struck = drawn(EventKind.DEPART, .05, true);
        for (int face = 0; face < struck.faces(); face++) {
            after = Math.max(after, Math.max(Math.abs(struck.side(face, 0)[2]), Math.abs(struck.side(face, 1)[2])));
        }
        assertTrue(after > 2 * before, "the longest is " + after + " m along the shot, and was " + before);
        Kept loose = drawn(EventKind.DEPART, 1.2, true);
        int turned = 0;
        for (int face = 0; face < loose.faces(); face++) {
            double[] side = loose.side(face, 0);
            double along = Math.abs(side[2]) / Math.sqrt(side[0] * side[0] + side[1] * side[1] + side[2] * side[2]);
            turned += along > .1 && along < .99 ? 1 : 0;
        }
        assertTrue(turned > loose.faces() / 2, turned + " of " + loose.faces() + " faces are turned out of line");
    }

    @Test
    void atAnArrivalNothingHangsAheadOfTheShot() {
        // It leaves the door four lengths astern of her at 32 lengths a second. The last collar is most of a length
        // astern of her, so all there is past her middle is grit, and that is seen only once it is struck.
        Kept kept = drawn(EventKind.ARRIVE, .06, true);
        int early = 0;
        for (int face = 0; face < kept.faces(); face++) {
            early += kept.corner(face, 0)[2] > 0 ? 1 : 0;
        }
        assertEquals(0, early, "faces of blocks in the empty space ahead of it");
        assertTrue(drawn(EventKind.ARRIVE, .3, true).corners.stream().anyMatch(corner -> corner[2] > 0));
    }

    @Test
    void aFrontIsMadeOfSquaresOfLight() {
        Kept kept = drawn(EventKind.DEPART, .1, false);
        int squares = 0;
        for (int face = 0; face < kept.faces(); face++) {
            double[] a = kept.corner(face, 0);
            boolean even = a[6] > .05;
            for (int i = 1; i < 4; i++) {
                even &= kept.corner(face, i)[6] == a[6] && Math.abs(kept.corner(face, i)[2] - a[2]) < .01;
            }
            squares += even ? 1 : 0;
        }
        assertTrue(squares >= 40, squares + " squares of one light, flat across her course");
    }

    @Test
    void theDoorIsSeenIntoAndNotBrown() {
        WarpOutsideConductor outside = going(EventKind.DEPART, 43, 0);
        Frame frame = outside.frame(0, S / 10, AccessibilityConfig.defaults());
        int last = 0;
        for (int i = 0; i < frame.cardCount; i++) {
            if (frame.cards[i].kind == WarpOutsideConductor.Card.DOOR) {
                frame.cards[last++] = frame.cards[i];
            }
        }
        assertEquals(1, last);
        frame.cardCount = 1;
        OutsideView view = new OutsideView();
        assertTrue(view.look(frame, clip(), 0, 0, frame.door[0] * frame.scale + 600, 720));
        Kept kept = new Kept(0, 0, 0);
        new OutsidePlain().light(frame, view, 1_000, kept);
        // What is added up over black in the middle, and where the light ends at the rim. Four faces make one light.
        double[] middle = new double[3];
        double[] edge = new double[3];
        for (int face = 0; face < kept.faces(); face++) {
            double[] heart = kept.corner(face, 0);
            if (Math.hypot(heart[0], heart[1]) < 1) {
                double[] rim = kept.corner(face, 2);
                boolean whole = Math.abs(rim[0]) > .5 * frame.cards[0].to[0] * frame.scale;
                for (int c = 0; c < 3; c++) {
                    middle[c] += heart[3 + c] * heart[6] / 4;
                    edge[c] += whole ? rim[3 + c] * rim[6] / 4 : 0;
                }
            }
        }
        assertTrue(middle[0] > .9 && middle[1] > .6, "bright in the middle: " + Arrays.toString(middle));
        assertTrue(edge[0] > .4 && edge[1] < .7 * edge[0] && edge[2] < .4 * edge[0],
                "orange at the rim: " + Arrays.toString(edge));
    }
}
