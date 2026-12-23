package dev.voidcraft.client.warp;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.client.bridge.AccessibilityConfig;
import dev.voidcraft.client.warp.WarpConductor.Frame;
import dev.voidcraft.client.warp.WarpConductor.Input;
import dev.voidcraft.client.warp.WarpVisuals.Stage;
import dev.voidcraft.model.warp.Warp;
import dev.voidcraft.model.warp.Warp.CrewReport;
import dev.voidcraft.model.warp.Warp.DropCause;
import dev.voidcraft.model.warp.Warp.Refusal;
import dev.voidcraft.model.warp.Warp.State;
import java.io.IOException;
import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import org.junit.jupiter.api.Test;

/** The Boreshot conductor against the prototype's own numbers, and the rules its fixed film never needed. */
class WarpConductorTest {

    private static final long S = 1_000_000_000L;
    /** One frame at sixty a second. */
    private static final long FRAME = S / 60;
    private static final AccessibilityConfig PLAIN = AccessibilityConfig.defaults();

    private static AccessibilityConfig access(boolean motion, boolean flash, boolean colour) {
        return new AccessibilityConfig(motion, flash, false, 1, colour, true);
    }

    // ---------------------------------------------------------------------------------------------------------------
    // The port

    @Test
    void everyNumberIsTheOneThePrototypeComputes() throws IOException {
        List<BoreshotGolden> golden = BoreshotGolden.read("golden-inside.txt");
        assertEquals(104, golden.size());
        Frame f = new Frame();
        for (BoreshotGolden g : golden) {
            Input in = new Input();
            in.stage = Stage.valueOf(g.in()[0].toUpperCase(Locale.ROOT));
            in.t = g.number(1);
            in.clock = g.number(2);
            in.charge = g.number(3);
            in.progress = g.number(4);
            in.duration = g.number(5);
            in.turbulence = g.number(6);
            in.emergency = g.flag(7);
            in.reducedMotion = g.flag(8);
            in.reducedFlash = g.flag(9);
            in.colorSafe = g.flag(10);
            WarpConductor.conduct(in, f);
            g.check("row", f.row);
            g.check("rowShare", f.rowShare);
            g.check("end", f.lastRow);
            g.check("Lz", f.rowLength);
            g.check("R", f.halfWidth);
            g.check("open", f.thrownOpen);
            g.check("wave", f.wave);
            g.check("place", f.placed);
            g.check("gap", f.gap);
            g.check("roll", f.roll);
            g.check("time", f.time);
            g.check("calm", f.calm);
            g.check("emg", f.distress);
            g.check("fog", f.fog);
            g.check("deep", f.deep);
            g.check("void", f.blackout);
            g.check("F", f.ahead);
            g.check("G", f.grooves);
            g.check("S", f.abeam);
            g.check("A", f.astern);
            g.check("muz", f.muzzle);
            g.check("halo", f.halo);
            g.check("core", f.core);
            g.check("muzS", f.muzzleSize);
            g.check("aim", f.aim);
            g.check("grv", f.grooveLight);
            g.check("pulse", f.pulse);
            g.check("lit", f.litRow);
            g.check("heat", f.heat);
            g.check("trace", f.tracers);
            g.check("traceT", f.tracerTravel);
            g.check("flash", f.flash);
            g.check("front", f.front);
            g.check("rim", f.rim);
            g.check("expo", f.exposure);
            g.check("alpha", f.alpha);
            g.check("debris", f.debris);
            g.check("debrisT", f.debrisFlight);
            g.check("cabF", f.roomAhead);
            g.check("cabS", f.roomAbeam);
            g.check("cab", f.room);
            g.check("shake", f.shake);
            if (in.stage == Stage.SPIN && in.reducedMotion) {
                assertEquals(0, f.viewKick, "the one number the prototype has wrong: reduced motion moves no view");
            } else {
                g.check("fov", f.viewKick);
            }
        }
    }

    // ---------------------------------------------------------------------------------------------------------------
    // A warp played from the server's records, as the client gets them

    private static Warp.Progress record(long request, State state, DropCause cause, double charge, double progress,
            boolean emergency) {
        return new Warp.Progress(request, state, Refusal.NONE, cause, "Sol", "Vael", (int) (charge * 1000), 300,
                (int) (progress * 1000), 200, true, 0.6f, -0.8f, List.of(), emergency, 1, 1, Refusal.NONE, List.of());
    }

    /** A ship, her crew's client, and the screen they look at. */
    private static final class Film {
        final WarpVisuals visuals = new WarpVisuals();
        final WarpConductor conductor = new WarpConductor();
        final AccessibilityConfig access;
        boolean emergency;
        long now = 100 * S;

        Film(AccessibilityConfig access) {
            this.access = access;
        }

        Film told(State state, DropCause cause, double charge, double progress) {
            visuals.accept(CrewReport.aboard(7, record(3, state, cause, charge, progress, emergency)), now);
            return this;
        }

        Film told(State state) {
            return told(state, DropCause.NONE, 1, 0);
        }

        Frame frame() {
            return conductor.frame(visuals, now, access);
        }

        /** Frames for this long, with a record every 250 ms saying the same state goes on. */
        void run(State state, double seconds, double fromProgress, double toProgress, Watch watch) {
            long start = now;
            long end = now + (long) (seconds * 1e9);
            long next = now;
            while (now < end) {
                double share = (now - start) / (double) (end - start);
                double done = fromProgress + (toProgress - fromProgress) * share;
                if (now >= next) {
                    told(state, DropCause.NONE, state == State.CHARGING ? done : 1,
                            state == State.TRANSIT ? done : 0);
                    next += S / 4;
                }
                watch.see(frame(), now);
                now += FRAME;
            }
        }

        /** Frames for this long with nothing said by the server. */
        void silence(double seconds, Watch watch) {
            for (long end = now + (long) (seconds * 1e9); now < end; now += FRAME) {
                watch.see(frame(), now);
            }
        }

        /** The whole warp up to the last frame of the transit. */
        Film toTransit(double seconds, Watch watch) {
            run(State.CHARGING, 4, 0, 1, watch);
            run(State.READY, .5, 0, 0, watch);
            run(State.ENGAGING, 3.1, 0, 0, watch);
            run(State.TRANSIT, seconds, 0, 1, watch);
            return this;
        }
    }

    private interface Watch {
        void see(Frame frame, long now);

        Watch NOTHING = (frame, now) -> { };
    }

    /** Every number of a frame, by its field. */
    private static double[] numbers(Frame frame, String... but) {
        List<Double> out = new ArrayList<>();
        for (Field field : Frame.class.getFields()) {
            if (Modifier.isStatic(field.getModifiers()) || List.of(but).contains(field.getName())) {
                continue;
            }
            try {
                Object value = field.get(frame);
                if (value instanceof float[] many) {
                    for (float one : many) {
                        out.add((double) one);
                    }
                } else if (value instanceof Number one) {
                    out.add(one.doubleValue());
                }
            } catch (IllegalAccessException impossible) {
                throw new AssertionError(impossible);
            }
        }
        return out.stream().mapToDouble(Double::doubleValue).toArray();
    }

    private static void nothing(Frame frame, String when) {
        assertFalse(frame.shown, when + ": nothing is shown");
        assertEquals(Stage.NONE, frame.stage, when);
        double[] numbers = numbers(frame);
        assertArrayEquals(new double[numbers.length], numbers, when + ": and every number is zero");
    }

    @Test
    void theStagesFollowTheShipsRecords() {
        Film film = new Film(PLAIN);
        nothing(film.frame(), "before any record");
        List<Stage> seen = new ArrayList<>();
        Watch watch = (f, now) -> {
            if (seen.isEmpty() || seen.get(seen.size() - 1) != f.stage) {
                seen.add(f.stage);
            }
        };
        film.toTransit(5, watch).told(State.ARRIVING, DropCause.NONE, 1, 1).silence(.4, watch);
        film.told(State.COOLDOWN, DropCause.NONE, 0, 1).silence(3, watch);
        assertEquals(List.of(Stage.CHARGE, Stage.SPIN, Stage.TRANSIT, Stage.EXIT, Stage.NONE), seen);
        film.told(State.CHARGING, DropCause.NONE, .5, 0);
        film.silence(1, Watch.NOTHING);
        Frame f = film.frame();
        assertEquals(.5, f.placed, 1e-6, "the walls placed are the field the server says there is");
        assertEquals(.6, f.headingX, 1e-6);
        assertEquals(-.8, f.headingZ, 1e-6);
    }

    @Test
    void whatTheServerCountsGlidesBetweenItsRecords() {
        Film film = new Film(PLAIN);
        double[] last = {0};
        film.run(State.CHARGING, 4, 0, 1, (f, now) -> {
            assertTrue(f.placed >= last[0], "the walls only go up");
            assertTrue(f.placed - last[0] < .0075, "a quarter of a second's walls do not go up in one frame: "
                    + (f.placed - last[0]));
            last[0] = f.placed;
        });
        assertTrue(last[0] > .9);
    }

    /** Whatever the server says next, or nothing at all: she comes out of the bore, and all the way out. */
    @Test
    void theExitAlwaysRunsToItsEnd() {
        List<List<State>> after = List.of(List.of(), List.of(State.COOLDOWN), List.of(State.COOLDOWN, State.IDLE),
                List.of(State.COOLDOWN, State.IDLE, State.VALIDATING, State.CHARGING, State.READY, State.ENGAGING),
                List.of(State.RECOVERING), List.of(State.QUARANTINED));
        for (List<State> next : after) {
            Film film = new Film(PLAIN).toTransit(12, Watch.NOTHING);
            film.told(State.ARRIVING, DropCause.NONE, 1, 1);
            long began = film.now;
            double z = 0;
            float alpha = 1;
            for (int i = 0; film.now < began + WarpVisuals.EXIT_NANOS; i++, film.now += FRAME) {
                if (i > 0 && i % 10 == 0 && i / 10 <= next.size()) {
                    film.told(next.get(i / 10 - 1), DropCause.NONE, 1, 0);
                }
                Frame f = film.frame();
                assertEquals(Stage.EXIT, f.stage, next + " after " + (film.now - began) / 1e9 + " s");
                assertTrue(f.row + f.rowShare >= z, "she never goes back up the bore");
                assertTrue(f.alpha <= alpha, "and it only goes");
                z = f.row + f.rowShare;
                alpha = f.alpha;
            }
            film.now = began + WarpVisuals.EXIT_NANOS - 1;
            Frame last = film.frame();
            assertEquals(Stage.EXIT, last.stage);
            assertEquals(0, last.alpha, 1e-6, "the bore has gone before the exit ends");
            assertEquals(0, last.debris, 1e-6, "so has the last block");
            assertEquals(0, last.room, 1e-6, "and so has its light in her rooms");
            film.now++;
            assertFalse(film.frame().stage == Stage.EXIT, "then it is over");
        }
    }

    @Test
    void aPlayerWhoLeavesIsShownNothingFromThatTick() {
        for (AccessibilityConfig access : List.of(PLAIN, access(true, true, true))) {
            for (double at = .1; at < 12.4; at += .3) {
                Film film = new Film(access);
                String when = String.format(Locale.ROOT, "%.1f s", at);
                long stop = film.now + (long) (at * 1e9);
                film.run(State.CHARGING, Math.min(at, 3), 0, 1, Watch.NOTHING);
                if (at > 3) {
                    film.run(State.ENGAGING, Math.min(at - 3, 3), 0, 0, Watch.NOTHING);
                }
                if (at > 6) {
                    film.run(State.TRANSIT, Math.min(at - 6, 4), 0, 1, Watch.NOTHING);
                }
                if (at > 10) {
                    film.told(State.ARRIVING, DropCause.NONE, 1, 1);
                    film.now = stop;
                }
                film.visuals.shudder(film.now);
                assertTrue(film.frame().shown, when + ": she is at warp");
                film.visuals.accept(CrewReport.left(7), film.now);
                nothing(film.frame(), when + ", the tick they left");
                film.silence(4, (f, now) -> nothing(f, when + ", and after"));
            }
        }
    }

    @Test
    void aServerThatStallsDoesNotBlinkThePicture() {
        Film film = new Film(PLAIN).toTransit(1, Watch.NOTHING);
        film.run(State.TRANSIT, 8, .02, .2, Watch.NOTHING);
        double[] was = {film.frame().row + (double) film.frame().rowShare, film.frame().alpha, film.frame().room};
        Watch steady = (f, now) -> {
            double z = f.row + (double) f.rowShare;
            assertEquals(Stage.TRANSIT, f.stage);
            assertEquals(1, f.alpha, 0, "the bore stays");
            assertTrue(z >= was[0] && z - was[0] < .1, "and runs on at her speed: " + (z - was[0]));
            assertEquals(was[2], f.room, .01, "the light in her rooms does not blink");
            was[0] = z;
            was[2] = f.room;
        };
        // The last record came up to a quarter of a second before this: just inside the ten seconds.
        film.silence(9.7, steady);
        film.run(State.TRANSIT, 2, .42, .47, steady);

        Film spin = new Film(PLAIN);
        spin.run(State.CHARGING, 2, 0, 1, Watch.NOTHING);
        spin.told(State.ENGAGING);
        spin.silence(3, Watch.NOTHING);
        spin.silence(4.7, (f, now) -> {
            assertEquals(Stage.SPIN, f.stage, "a spin-up the server has not finished holds its last frame");
            assertEquals(1, f.alpha, 0);
            assertEquals(.012, f.muzzleSize, 1e-6);
        });
    }

    /** The two clocks that come round do it where the shader cannot show it. */
    @Test
    void theClocksComeRoundWithoutAJump() {
        for (boolean emergency : new boolean[] {false, true}) {
            Input in = new Input();
            in.stage = Stage.TRANSIT;
            in.emergency = emergency;
            in.reducedFlash = true;
            in.seed = 4095;
            in.pulseAtShot = 9000;
            Frame f = new Frame();
            in.t = 10;
            WarpConductor.conduct(in, f);
            double z = f.row + (double) f.rowShare;
            float pulse = f.pulse;
            float travel = f.tracerTravel;
            int pulses = 0;
            int tracers = 0;
            for (int i = 1; i < 60 * 60 * 40; i++) {
                in.t = 10 + i / 60.0;
                WarpConductor.conduct(in, f);
                // What the shader makes of the pulse: two saw-teeth, on 0.022 of it and on 0.41 of that.
                double step = around(f.pulse * .022 - pulse * .022);
                double slow = around(f.pulse * .022 * .41 - pulse * .022 * .41);
                assertTrue(step > 0 && step < .012, "at " + in.t + " s the pulses step " + step);
                assertTrue(slow > 0 && slow < .006, "at " + in.t + " s the slow ones step " + slow);
                if (f.pulse < pulse) {
                    pulses++;
                }
                if (f.tracerTravel < travel) {
                    tracers++;
                    assertTrue(f.tracers < 1e-3, "the tracers are out as their clock comes round: " + f.tracers);
                }
                double here = f.row + (double) f.rowShare;
                assertTrue(here - z > 0 && here - z < .07, "at " + in.t + " s she moves " + (here - z));
                assertTrue(f.rowShare >= 0 && f.rowShare <= 1);
                z = here;
                pulse = f.pulse;
                travel = f.tracerTravel;
            }
            assertTrue(pulses > 10 && tracers >= 2, "both came round: " + pulses + " and " + tracers);
        }
    }

    private static double around(double step) {
        return step - Math.rint(step);
    }

    /** Reduced flash: no white, and the light in her rooms changes no faster than its limit, through every stage. */
    @Test
    void reducedFlashLimitsHowFastTheLightChanges() {
        for (int kind = 0; kind < 16; kind++) {
            boolean limited = kind < 8;
            Film film = new Film(access((kind & 1) != 0, limited, (kind & 2) != 0));
            film.emergency = (kind & 4) != 0;
            double[] last = new double[7];
            double[] worst = {0, 0};
            long[] at = {film.now};
            Watch watch = (f, now) -> {
                double[] light = {f.roomAhead[0], f.roomAhead[1], f.roomAhead[2], f.roomAbeam[0], f.roomAbeam[1],
                    f.roomAbeam[2], f.room};
                for (int i = 0; i < 7; i++) {
                    if (now > at[0]) {
                        worst[0] = Math.max(worst[0], Math.abs(light[i] - last[i]) / ((now - at[0]) / 1e9));
                    }
                    last[i] = light[i];
                }
                worst[1] = Math.max(worst[1], f.flash);
                at[0] = now;
            };
            film.toTransit(6, watch);
            film.visuals.shudder(film.now);
            film.run(State.TRANSIT, 1, .2, .3, watch);
            film.told(State.DROPPING_OUT, DropCause.POWER_LOST, 1, .3);
            film.silence(3, watch);
            assertEquals(0, last[6], 1e-6, "and it all goes");
            if (limited) {
                assertTrue(worst[0] <= WarpConductor.ROOM_LIGHT_RATE * 1.001, "kind " + kind + ": " + worst[0]);
                assertEquals(0, worst[1], 0, "no white");
            } else if ((kind & 1) == 0) {
                assertTrue(worst[0] > 100 && worst[1] > 2, "the shot is a flash for everyone else: " + worst[0]);
            }
        }
    }

    @Test
    void reducedMotionHasNoRushNoRollAndNoShake() {
        for (int kind = 0; kind < 4; kind++) {
            Film film = new Film(access(true, (kind & 1) != 0, false));
            film.emergency = (kind & 2) != 0;
            double[] z = {-1};
            Watch watch = (f, now) -> {
                double here = f.row + (double) f.rowShare;
                if (f.stage == Stage.TRANSIT || f.stage == Stage.EXIT) {
                    assertTrue(z[0] < 0 || here - z[0] < .25 / 60, "she drifts, she does not rush: " + (here - z[0]));
                    z[0] = here;
                    assertEquals(1.25, f.rowLength, 1e-6, "nothing stretches");
                }
                assertEquals(0, f.roll, 0, "no roll");
                assertArrayEquals(new float[3], f.shake, "no shake");
                assertEquals(0, f.viewKick, 0, "the view does not widen or narrow");
                assertEquals(0, f.thrownOpen, 0, "the walls do not leap");
                assertEquals(0, f.tracers, 0, "nothing streaks past");
                assertEquals(0, f.debris, 0, "nothing flies");
            };
            film.toTransit(6, watch);
            film.visuals.shudder(film.now);
            film.run(State.TRANSIT, 2, .2, .3, watch);
            film.told(State.DROPPING_OUT, DropCause.POWER_LOST, 1, .3);
            film.silence(3, watch);
            assertTrue(z[0] > 4000, "and there was a trip to see");
        }
    }

    /** The prototype's trip is 34 seconds. One cut short a moment after the shot must not jump into its exit. */
    @Test
    void anExitTakesUpFromWhereTheTripWas() {
        for (double trip : new double[] {.2, .5, .9, 1.7, 3, 8}) {
            for (int kind = 0; kind < 8; kind++) {
                Film film = new Film(access((kind & 1) != 0, (kind & 2) != 0, false));
                film.emergency = (kind & 4) != 0;
                film.toTransit(trip, Watch.NOTHING);
                // An emergency's gap closes and its first jolt starts far ahead; a front already past is not redrawn;
                // and the blackout is of the sky beyond the muzzle, which there is none of before the exit.
                String[] but = {"lastRow", "wave", "gap", "front", "debris", "debrisFlight", "blackout"};
                assertTrue(film.frame().shown);
                double[] before = numbers(film.frame(), but);
                film.told(State.DROPPING_OUT, DropCause.POWER_LOST, 1, 0);
                double[] after = numbers(film.frame(), but);
                assertArrayEquals(before, after, 2e-3, trip + " s, kind " + kind);
            }
        }
    }

    @Test
    void someoneWhoComesToAShipInTransitIsNotShownTheShot() {
        Film film = new Film(PLAIN);
        film.told(State.TRANSIT, DropCause.NONE, 1, .4);
        assertEquals(0, film.frame().alpha, 1e-6, "the bore comes up, it does not pop up");
        film.silence(2, (f, now) -> {
            assertEquals(Stage.TRANSIT, f.stage);
            assertEquals(0, f.flash, 1e-6);
            assertEquals(0, f.debris, 1e-6);
            assertTrue(f.room < 1);
        });
        assertEquals(1, film.frame().alpha, 1e-6);
    }

    /** Read off her for a tick on a slow connection: the three seconds do not start again. */
    @Test
    void comingStraightBackGoesOnWithThePicture() {
        Film film = new Film(PLAIN);
        film.run(State.CHARGING, 2, 0, 1, Watch.NOTHING);
        film.told(State.ENGAGING);
        film.silence(2.6, Watch.NOTHING);
        film.visuals.accept(CrewReport.left(7), film.now);
        nothing(film.frame(), "read off her");
        film.now += S / 5;
        film.told(State.ENGAGING);
        film.now += S / 5;
        assertEquals(.012, film.frame().muzzleSize, 1e-3, "three seconds in, not a fifth of one");
    }

    @Test
    void anOrdinaryWarpThatFailsTakesTheAlarmsColoursAsTheBoreCavesIn() {
        Film film = new Film(PLAIN).toTransit(12, Watch.NOTHING);
        float red = film.frame().grooves[0];
        float blue = film.frame().grooves[2];
        assertTrue(blue > red, "her light is blue");
        film.told(State.DROPPING_OUT, DropCause.POWER_LOST, 1, .5);
        assertEquals(blue, film.frame().grooves[2], 1e-3, "and still is as she begins to fall");
        film.silence(.44, Watch.NOTHING);
        assertTrue(film.frame().grooves[0] > 5 * film.frame().grooves[2], "red by the time she is through");
        assertEquals(2, film.frame().distress, 1e-3);

        Film told = new Film(PLAIN).toTransit(12, Watch.NOTHING);
        told.told(State.DROPPING_OUT, DropCause.ABORTED, 1, .5);
        told.silence(.44, Watch.NOTHING);
        assertTrue(told.frame().grooves[2] > told.frame().grooves[0], "stopping when told to is no failure");
        assertEquals(0, told.frame().distress, 0);
    }

    /**
     * The prototype's film stops before the drop-out's last moments, and there its view was still wide: the game went
     * on for .7 s with the bore gone and the view eight degrees too wide, and then snapped back in one frame.
     */
    @Test
    void theViewIsItsOwnAgainWhenTheBoreHasGone() {
        for (DropCause cause : List.of(DropCause.NONE, DropCause.ABORTED, DropCause.POWER_LOST)) {
            for (boolean emergency : new boolean[] {false, true}) {
                Film film = new Film(PLAIN);
                film.emergency = emergency;
                film.toTransit(8, Watch.NOTHING);
                film.told(cause == DropCause.NONE ? State.ARRIVING : State.DROPPING_OUT, cause, 1, 1);
                String what = cause + (emergency ? ", an emergency" : "");
                viewGoesWithThePicture(film, what, WarpVisuals.EXIT_NANOS / 1e9);
            }
        }
    }

    /** The hush narrows the view: stood down in it, she must not open again in one frame. */
    @Test
    void aSpinUpStoodDownLetsTheViewGoWithThePicture() {
        Film film = new Film(PLAIN);
        film.run(State.CHARGING, 2, 0, 1, Watch.NOTHING);
        film.told(State.ENGAGING);
        film.silence(2.6, Watch.NOTHING);
        assertEquals(-.05, film.frame().viewKick, 1e-3, "the hush holds the view in");
        film.told(State.COOLDOWN, DropCause.NONE, 0, 0);
        viewGoesWithThePicture(film, "stood down in the hush", WarpVisuals.LET_GO_NANOS / 1e9);
    }

    /** From here to the end of the picture: a wide view closes as the bore goes, and nothing is left to snap. */
    private static void viewGoesWithThePicture(Film film, String what, double seconds) {
        long began = film.now;
        double[] last = {film.frame().viewKick};
        film.silence(seconds - .001, (f, now) -> {
            double at = (now - began) / 1e9;
            String when = String.format(Locale.ROOT, "%s, %.2f s: %.4f", what, at, f.viewKick);
            assertTrue(f.shown, when);
            if (f.alpha == 0) {
                assertEquals(0, f.viewKick, 0, when + " with the bore gone");
                assertArrayEquals(new float[3], f.shake, 1e-9f, when + " with the bore gone");
            }
            last[0] = f.viewKick;
        });
        assertEquals(0, last[0], 2e-3, what + ": the last frame before the ordinary view");
        film.now = began + (long) (seconds * 1e9);
        nothing(film.frame(), what + ", over");
    }

    /**
     * Past a half the shader breaks the blocks up and lets them flicker. A bore that caves in without warning may not
     * do that to someone who asked for fewer flashes.
     */
    @Test
    void reducedFlashKeepsAFailingBoreInOnePiece() {
        for (boolean motion : new boolean[] {false, true}) {
            double[] worst = {0, 0};
            for (int kind = 0; kind < 2; kind++) {
                int which = kind;
                Film film = new Film(access(motion, kind == 0, false)).toTransit(8, Watch.NOTHING);
                film.told(State.DROPPING_OUT, DropCause.POWER_LOST, 1, .5);
                film.silence(2, (f, now) -> worst[which] = Math.max(worst[which], f.distress));
            }
            assertTrue(worst[0] <= .5, "it does not break up: " + worst[0]);
            assertTrue(motion || worst[1] == 2, "for everyone else it does: " + worst[1]);
        }
    }

    @Test
    void aWarpThatIsStoodDownFadesAndIsGone() {
        for (State state : List.of(State.CHARGING, State.ENGAGING)) {
            Film film = new Film(PLAIN);
            film.run(State.CHARGING, 2, 0, .8, Watch.NOTHING);
            film.run(state, 1, .8, .8, Watch.NOTHING);
            film.told(state == State.CHARGING ? State.IDLE : State.COOLDOWN, DropCause.NONE, 0, 0);
            long gone = film.now + WarpVisuals.LET_GO_NANOS;
            float[] last = {1};
            film.silence(WarpVisuals.LET_GO_NANOS / 1e9 - .001, (f, now) -> {
                assertTrue(f.shown);
                assertTrue(f.alpha <= last[0] && last[0] - f.alpha < .05, state + ": " + f.alpha);
                last[0] = f.alpha;
            });
            film.now = gone;
            film.silence(1, (f, now) -> nothing(f, state + " let go"));
        }
    }

    @Test
    void reducedShakeStillsTheViewAndOnlyThat() {
        Film plain = new Film(PLAIN).toTransit(.1, Watch.NOTHING);
        Film still = new Film(new AccessibilityConfig(false, false, true, 1, false, true)).toTransit(.1,
                Watch.NOTHING);
        assertTrue(Math.abs(plain.frame().shake[1]) > .001);
        assertArrayEquals(new float[3], still.frame().shake);
        assertArrayEquals(numbers(plain.frame(), "shake"), numbers(still.frame(), "shake"), 0);
    }

    @Test
    void everyFrameIsTheSameObjectAndAskingTwiceChangesNothing() {
        Film film = new Film(access(false, true, false)).toTransit(1, Watch.NOTHING);
        Frame first = film.frame();
        assertTrue(first.shown);
        double[] numbers = numbers(first);
        assertSame(first, film.frame());
        assertArrayEquals(numbers, numbers(film.frame()), 0, "the sky and the room light may both ask");
    }
}
