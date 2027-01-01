package dev.voidcraft.client.gamepad;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.client.gamepad.Pad.Sample;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** How the pad feels in the hand: what the view, the cursor and the buttons do between two of the game's ticks. */
class PadFeelTest {

    private static final double HALF = 0.5;

    private static double[] turned(double x, double y, int fps, double seconds) {
        Look look = new Look();
        Profile profile = new Profile();
        double[] sum = new double[2];
        for (int i = 0; i < Math.round(fps * seconds); i++) {
            double[] step = look.turn(x, y, 1.0 / fps, profile);
            sum[0] += step[0];
            sum[1] += step[1];
        }
        return sum;
    }

    @Test
    @DisplayName("the view turns in every frame, not in the 20 ticks a second: no frame stands still")
    void everyFrameTurns() {
        Look look = new Look();
        Profile profile = new Profile();
        for (int i = 0; i < 30; i++) {
            look.turn(HALF, 0, 1 / 144.0, profile);
        }
        double before = look.turn(HALF, 0, 1 / 144.0, profile)[0];
        for (int i = 0; i < 144; i++) {
            double now = look.turn(HALF, 0, 1 / 144.0, profile)[0];
            assertTrue(now > 0, "frame " + i + " stood still");
            assertEquals(before, now, before * 0.02, "frame " + i + " jumped");
            before = now;
        }
    }

    @Test
    @DisplayName("the same push turns as far at 30 frames a second as at 240")
    void theSameAtEveryFrameRate() {
        double slow = turned(HALF, 0, 30, 2)[0];
        double fast = turned(HALF, 0, 240, 2)[0];
        assertEquals(fast, slow, fast * 0.01);
        double slowFull = turned(1, 0, 30, 2)[0];
        double fastFull = turned(1, 0, 240, 2)[0];
        assertEquals(fastFull, slowFull, fastFull * 0.03);
    }

    @Test
    @DisplayName("a light push aims finely, a full one turns fast, and holding it there turns faster still")
    void lightAndFull() {
        double light = turned(0.25, 0, 120, 0.2)[0];
        double full = turned(1, 0, 120, 0.2)[0];
        assertTrue(full > light * 6, light + " then " + full);
        double firstSecond = turned(1, 0, 120, 1)[0];
        double twoSeconds = turned(1, 0, 120, 2)[0];
        assertTrue(twoSeconds - firstSecond > firstSecond * 1.1, firstSecond + " then " + twoSeconds);
        Profile steady = new Profile();
        steady.boost = false;
        Look look = new Look();
        for (int i = 0; i < 240; i++) {
            look.turn(1, 0, 1 / 120.0, steady);
        }
        assertEquals(steady.lookX / 120.0, look.turn(1, 0, 1 / 120.0, steady)[0], 1e-3);
    }

    @Test
    @DisplayName("letting go stops the view at once: under a degree of drift")
    void stops() {
        Look look = new Look();
        Profile profile = new Profile();
        for (int i = 0; i < 120; i++) {
            look.turn(HALF, 0, 1 / 120.0, profile);
        }
        double drift = 0;
        for (int i = 0; i < 120; i++) {
            drift += look.turn(0, 0, 1 / 120.0, profile)[0];
        }
        assertTrue(drift < 1, "drifted " + drift);
        assertEquals(0, look.turn(0, 0, 1 / 120.0, profile)[0], 0);
    }

    @Test
    @DisplayName("a stall of the game never flings the view round")
    void aStallDoesNotFling() {
        Look look = new Look();
        assertTrue(look.turn(1, 1, 3, new Profile())[0] < 60);
        assertEquals(0, new Look().turn(Double.NaN, 0, 0.01, new Profile())[0], 0);
    }

    @Test
    @DisplayName("up is up, and inverted only when asked")
    void inverted() {
        Profile profile = new Profile();
        Look look = new Look();
        assertTrue(look.turn(0, -1, 0.1, profile)[1] < 0);
        profile.invertLook = true;
        assertTrue(new Look().turn(0, -1, 0.1, profile)[1] > 0);
    }

    @Test
    @DisplayName("the dead zone is round: every direction leaves it at the same push and keeps its direction")
    void roundDeadZone() {
        Profile profile = new Profile();
        double inner = profile.tunes[0].inner();
        for (int degrees = 0; degrees < 360; degrees += 5) {
            double angle = Math.toRadians(degrees);
            double[] raw = {Math.cos(angle) * (inner - .01), Math.sin(angle) * (inner - .01), 0, 0, 0, 0};
            assertTrue(profile.sample(0, raw).idle(), degrees + " degrees leaves early");
            raw[0] = Math.cos(angle) * .6;
            raw[1] = Math.sin(angle) * .6;
            Sample out = profile.sample(0, raw);
            double turned = Math.toDegrees(Math.atan2(out.ly(), out.lx()));
            assertEquals(0, Math.IEEEremainder(turned - degrees, 360), 0.01, "bent at " + degrees);
        }
    }

    @Test
    @DisplayName("a button pressed and let go between two ticks is still one press")
    void tapsBetweenTicks() {
        Pad pad = new Pad();
        pad.update(0, Sample.IDLE, "foot", false);
        pad.frame(new Sample(1, 0, 0, 0, 0, 0, 0));
        pad.frame(Sample.IDLE);
        assertTrue(pad.update(0, Sample.IDLE, "foot", false));
        assertTrue(pad.pressed(0));
        pad.update(0, Sample.IDLE, "foot", false);
        assertFalse(pad.pressed(0));
    }

    @Test
    @DisplayName("a button held into another screen does nothing there until it is pressed again")
    void heldButtonsStayBehind() {
        Pad pad = new Pad();
        pad.update(0, Sample.IDLE, "foot", false);
        Sample held = new Sample(1 | 1 << 3, 0, 0, 0, 0, 0, 0);
        assertTrue(pad.update(0, held, "foot", false));
        pad.update(0, held, "menu", false);
        assertFalse(pad.pressed(0));
        assertFalse(pad.current().down(0));
        pad.update(0, new Sample(1 << 3, 0, 0, 0, 0, 0, 0), "menu", false);
        pad.update(0, held, "menu", false);
        assertTrue(pad.pressed(0), "pressed again it counts, though another is still held");
        assertFalse(pad.current().down(3), "which still does not");
    }

    @Test
    @DisplayName("a stick held through a closing menu keeps walking, but never flies a ship on sitting down")
    void sticksCarryOnFootOnly() {
        Pad pad = new Pad();
        Sample walking = new Sample(0, 0, -1, .5, 0, 0, 0);
        pad.update(0, Sample.IDLE, "foot", true);
        pad.update(0, walking, "foot", true);
        pad.update(0, walking, "menu", false);
        assertEquals(0, pad.current().ly());
        pad.update(0, walking, "foot", true);
        assertEquals(-1, pad.current().ly());
        pad.update(0, walking, "seat", false);
        assertTrue(pad.current().idle());
        pad.update(0, new Sample(0, 0, 0, .5, 0, 0, 0), "seat", false);
        pad.update(0, walking, "seat", false);
        assertEquals(-1, pad.current().ly(), "the left stick was let go");
        assertEquals(0, pad.current().rx(), "the right one was not");
    }

    private static final List<Focus> KEYS = List.of(new Focus(100, 100, 40, 20), new Focus(200, 100, 40, 20),
            new Focus(100, 160, 40, 20));

    @Test
    @DisplayName("the cursor crosses the screen smoothly and as far at every frame rate")
    void cursorAtEveryFrameRate() {
        double[] ends = new double[2];
        int at = 0;
        for (int fps : new int[] {30, 240}) {
            Cursor cursor = new Cursor();
            cursor.place(10, 200);
            for (int i = 0; i < fps / 2; i++) {
                cursor.move(.7, 0, 1.0 / fps, 1, List.of(), 640, 360);
            }
            ends[at++] = cursor.x();
        }
        assertTrue(ends[0] > 60);
        assertEquals(ends[1], ends[0], 6);
    }

    @Test
    @DisplayName("it slows over a control, settles on it when let go, and never leaves the screen")
    void cursorHelps() {
        Cursor cursor = new Cursor();
        cursor.place(104, 104);
        for (int i = 0; i < 60; i++) {
            cursor.move(0, 0, 1 / 60.0, 1, KEYS, 640, 360);
        }
        assertEquals(120, cursor.x(), .5);
        assertEquals(110, cursor.y(), .5);
        Cursor open = new Cursor();
        open.place(400, 300);
        open.move(.6, 0, 1 / 60.0, 1, KEYS, 640, 360);
        cursor.move(.6, 0, 1 / 60.0, 1, KEYS, 640, 360);
        assertTrue(cursor.x() - 120 < (open.x() - 400) * .8);
        for (int i = 0; i < 600; i++) {
            cursor.move(1, 1, 1 / 60.0, 3, KEYS, 640, 360);
        }
        assertEquals(639, cursor.x());
        assertEquals(359, cursor.y());
    }

    @Test
    @DisplayName("the D-pad glides to the next control, from wherever the cursor is")
    void cursorJumps() {
        Cursor cursor = new Cursor();
        cursor.place(120, 110);
        cursor.jump(KEYS, 1, 0);
        for (int i = 0; i < 30; i++) {
            cursor.move(0, 0, 1 / 60.0, 1, KEYS, 640, 360);
        }
        assertEquals(220, cursor.x(), .5);
        cursor.place(60, 112);
        cursor.jump(KEYS, 1, 0);
        for (int i = 0; i < 30; i++) {
            cursor.move(0, 0, 1 / 60.0, 1, KEYS, 640, 360);
        }
        assertEquals(120, cursor.x(), .5);
        assertEquals(KEYS.get(0), cursor.over(KEYS));
        cursor.place(300, 300);
        assertEquals(null, cursor.over(KEYS));
    }

    @Test
    @DisplayName("of two controls in one place the smaller is meant")
    void smallerFirst() {
        Cursor cursor = new Cursor();
        cursor.place(110, 110);
        Focus small = new Focus(105, 105, 10, 10);
        assertEquals(small, cursor.over(List.of(new Focus(0, 0, 300, 300), small, KEYS.get(0))));
    }

    @Test
    @DisplayName("steps come at a rate that follows the push, none lost between frames")
    void steps() {
        Steps steps = new Steps();
        int sum = 0;
        for (int i = 0; i < 300; i++) {
            sum += steps.take(1, 1 / 100.0, 12);
        }
        assertEquals(36, sum, 1);
        assertEquals(0, steps.take(0, .5, 12));
        assertEquals(1, steps.take(.1, .001, 12), "the first one comes at once");
        assertEquals(-1, steps.take(-.4, .001, 12), "turning round too");
    }

    @Test
    @DisplayName("a nudged desk or the jump of a menu leaves the pad in charge; a hand on the mouse takes over at once")
    void mouseTakesOverOnlyWhenMoved() {
        long ms = 1_000_000L;
        MouseTakeover mouse = new MouseTakeover();
        mouse.ignore(0);
        assertFalse(mouse.moved(900, 500, 20 * ms), "where a menu puts the pointer");
        assertFalse(mouse.moved(100, 100, 100 * ms));
        for (int i = 0; i < 100; i++) {
            assertFalse(mouse.moved(100 + i % 2, 100, (400 + i * 300L) * ms), "a shaking desk");
        }
        long later = 60_000 * ms;
        boolean taken = false;
        for (int i = 0; i < 10; i++) {
            taken |= mouse.moved(110 + i * 4, 100, later + i * 8 * ms);
        }
        assertTrue(taken);
    }

    @Test
    @DisplayName("the D-pad and then A at once press the control it was sent to, not where the cursor still is")
    void pressArrives() {
        Cursor cursor = new Cursor();
        cursor.place(120, 110);
        cursor.jump(KEYS, 1, 0);
        cursor.move(0, 0, 1 / 60.0, 1, KEYS, 640, 360);
        assertEquals(null, cursor.over(KEYS), "still on its way");
        cursor.arrive();
        assertEquals(KEYS.get(1), cursor.over(KEYS));
    }

    @Test
    @DisplayName("the player's own speeds and wheel are kept; numbers out of range are brought back into it")
    void profileKeeps(@org.junit.jupiter.api.io.TempDir java.nio.file.Path dir) throws Exception {
        Profile profile = new Profile();
        profile.lookX = 333;
        profile.invertLook = true;
        profile.boost = false;
        profile.smoothing = 0;
        profile.cursor = 150;
        profile.slots[3] = "";
        profile.slots[5] = "key.some_mod.thing";
        java.nio.file.Path file = dir.resolve("pad.properties");
        profile.save(file);
        Profile loaded = Profile.load(file);
        assertEquals(333, loaded.lookX);
        assertTrue(loaded.invertLook);
        assertFalse(loaded.boost);
        assertEquals(0, loaded.smoothing);
        assertEquals(150, loaded.cursor);
        org.junit.jupiter.api.Assertions.assertArrayEquals(profile.slots, loaded.slots);
        java.nio.file.Files.writeString(file, "look.x=99999\ncursor=-4\n");
        assertEquals(600, Profile.load(file).lookX);
        assertEquals(25, Profile.load(file).cursor);
    }

    @Test
    @DisplayName("settings that can't be read are put aside, not written over; a first start leaves nothing behind")
    void unreadableProfileIsKept(@org.junit.jupiter.api.io.TempDir java.nio.file.Path dir) throws Exception {
        java.nio.file.Path file = dir.resolve("pad.properties");
        String newer = "look.x=333\nlayout=A_PAD_OF_THE_FUTURE\n";
        java.nio.file.Files.writeString(file, newer);
        assertEquals(new Profile().lookX, Profile.load(file).lookX);
        new Profile().save(file);
        assertEquals(newer, java.nio.file.Files.readString(dir.resolve("pad.properties.unreadable")));
        Profile.load(dir.resolve("none.properties"));
        try (var all = java.nio.file.Files.list(dir)) {
            assertEquals(2, all.count());
        }
    }
}
