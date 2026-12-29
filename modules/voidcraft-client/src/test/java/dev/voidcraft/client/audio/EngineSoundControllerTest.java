package dev.voidcraft.client.audio;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.client.audio.EngineSoundController.Engine;
import dev.voidcraft.client.audio.EngineSoundController.Frame;
import dev.voidcraft.client.audio.EngineSoundController.Kind;
import dev.voidcraft.client.audio.EngineSoundController.Loop;
import dev.voidcraft.client.audio.EngineSoundController.Shot;
import dev.voidcraft.client.audio.EngineSoundController.View;
import dev.voidcraft.client.bridge.AccessibilityConfig;
import dev.voidcraft.model.audio.CombatCue;
import dev.voidcraft.model.space.ModelPoint;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class EngineSoundControllerTest {

    private static final double TICK = 0.05;
    private static final double EPSILON = 1.0e-6;
    private static final AccessibilityConfig FULL = AccessibilityConfig.defaults();
    private static final Map<Long, View> NOTHING = Map.of();

    private EngineSoundController sound;
    private long ticks;
    private double listenerX;
    private AccessibilityConfig config = FULL;
    private final List<Frame> frames = new ArrayList<>();
    private final List<Double> frameTimes = new ArrayList<>();

    @BeforeEach
    void start() {
        sound = new EngineSoundController(new Random(7));
        ticks = 1000;
        // The first update begins the warm-up after joining; two seconds of nothing passes it.
        play(2.0, NOTHING);
        frames.clear();
        frameTimes.clear();
    }

    private double now() {
        return ticks * TICK;
    }

    private Frame tick(Map<Long, View> ships) {
        ticks++;
        Frame frame = sound.update(now(), ships, listenerX, 0.0, 0.0, config);
        frames.add(frame);
        frameTimes.add(now());
        return frame;
    }

    private void play(double seconds, Map<Long, View> ships) {
        long count = Math.round(seconds / TICK);
        for (long step = 0; step < count; step++) {
            tick(ships);
        }
    }

    private static Engine engine(EngineSort sort, double x, double thrust) {
        return new Engine(new ModelPoint(x, 0, 0), sort, thrust, false, x, 0, 0);
    }

    private static Engine damaged(EngineSort sort, double x, double thrust) {
        return new Engine(new ModelPoint(x, 0, 0), sort, thrust, true, x, 0, 0);
    }

    private static Map<Long, View> ship(long id, Engine... engines) {
        return Map.of(id, View.heard(List.of(engines)));
    }

    @SafeVarargs
    private static Map<Long, View> together(Map<Long, View>... parts) {
        Map<Long, View> all = new LinkedHashMap<>();
        for (Map<Long, View> part : parts) {
            all.putAll(part);
        }
        return all;
    }

    private List<Shot> shots(CombatCue... cues) {
        Set<CombatCue> wanted = new HashSet<>(Arrays.asList(cues));
        List<Shot> found = new ArrayList<>();
        for (Frame frame : frames) {
            frame.shots().stream().filter(shot -> wanted.contains(shot.play().cue())).forEach(found::add);
        }
        return found;
    }

    private List<Double> shotTimes(CombatCue... cues) {
        Set<CombatCue> wanted = new HashSet<>(Arrays.asList(cues));
        List<Double> times = new ArrayList<>();
        for (int index = 0; index < frames.size(); index++) {
            for (Shot shot : frames.get(index).shots()) {
                if (wanted.contains(shot.play().cue())) {
                    times.add(frameTimes.get(index));
                }
            }
        }
        return times;
    }

    private List<Loop> loops(Kind kind, EngineSort sort) {
        List<Loop> found = new ArrayList<>();
        for (Frame frame : frames) {
            frame.loops().stream().filter(loop -> loop.kind() == kind && loop.sort() == sort).forEach(found::add);
        }
        return found;
    }

    private List<Loop> loopsOf(long shipId, EngineSort sort) {
        List<Loop> found = new ArrayList<>();
        for (Frame frame : frames) {
            frame.loops().stream().filter(loop -> loop.shipId() == shipId && loop.sort() == sort)
                    .forEach(found::add);
        }
        return found;
    }

    private int shotCount() {
        return frames.stream().mapToInt(frame -> frame.shots().size()).sum();
    }

    @Test
    @DisplayName("a bank of twelve main engines lighting together is one ignite and one loop, not twelve")
    void aBankIsOneSound() {
        Engine[] bank = new Engine[12];
        for (int index = 0; index < bank.length; index++) {
            bank[index] = engine(EngineSort.MAIN, index, 0.8);
        }
        play(1.0, ship(1, bank));
        assertEquals(1, shots(CombatCue.ENGINE_MAIN_IGNITE).size());
        assertEquals(1, loops(Kind.START, EngineSort.MAIN).size());
        assertEquals(1, sound.activeLoops());
        assertEquals(1, shotCount(), "nothing else plays for a steady bank");
    }

    @Test
    @DisplayName("one ship burning all four sorts has four loops, each at the thrust-weighted middle of its engines")
    void fourLoopsOnePerSort() {
        play(1.0, ship(1,
                engine(EngineSort.MAIN, 0, 1.0), engine(EngineSort.MAIN, 10, 0.25),
                engine(EngineSort.MANEUVERING, 20, 0.5),
                engine(EngineSort.LIFT, -4, 0.6), engine(EngineSort.LIFT, -8, 0.6),
                engine(EngineSort.THRUSTER, 3, 0.4)));
        assertEquals(4, sound.activeLoops());
        for (EngineSort sort : EngineSort.values()) {
            assertEquals(1, loops(Kind.START, sort).size(), sort + " starts once");
        }
        Loop main = loops(Kind.SUSTAIN, EngineSort.MAIN).get(loops(Kind.SUSTAIN, EngineSort.MAIN).size() - 1);
        assertEquals(2.0, main.x(), EPSILON, "10 m * 0.25 / 1.25");
        assertEquals(2.0, main.at().x(), EPSILON);
        Loop lift = loops(Kind.SUSTAIN, EngineSort.LIFT).get(0);
        assertEquals(-6.0, lift.x(), EPSILON);
        assertEquals(20.0, loops(Kind.SUSTAIN, EngineSort.MANEUVERING).get(0).x(), EPSILON);
    }

    @Test
    @DisplayName("loudness and pitch follow the smoothed burn: about .85 at idle, 1.12 at full, and never a jump")
    void pitchAndLoudnessFollowTheBurn() {
        play(2.0, ship(1, engine(EngineSort.MAIN, 0, 1.0)));
        List<Loop> full = loopsOf(1, EngineSort.MAIN);
        Loop top = full.get(full.size() - 1);
        assertEquals(EngineSoundController.FULL_PITCH, top.pitch(), 1.0e-3f);
        float previous = 0.0f;
        for (Loop loop : full) {
            assertTrue(loop.volume() - previous <= EngineSoundController.SLEW_PER_SECOND * TICK + 1.0e-5,
                    "a step of " + (loop.volume() - previous) + " is a click");
            previous = loop.volume();
        }
        frames.clear();
        play(2.0, ship(1, engine(EngineSort.MAIN, 0, 0.05)));
        List<Loop> idle = loopsOf(1, EngineSort.MAIN);
        Loop low = idle.get(idle.size() - 1);
        assertEquals(EngineSoundController.IDLE_PITCH, low.pitch(), 0.02f);
        assertTrue(low.volume() < top.volume() / 5.0f, "an idle burn is quieter than a full one");
        assertTrue(low.pitch() < top.pitch());
    }

    @Test
    @DisplayName("when a sort goes out it cuts once, and its loop winds down before it stops")
    void aSortGoingOutCuts() {
        play(1.0, ship(1, engine(EngineSort.MAIN, 0, 1.0), engine(EngineSort.LIFT, 5, 0.7)));
        frames.clear();
        play(2.0, ship(1, engine(EngineSort.LIFT, 5, 0.7)));
        List<Shot> cuts = shots(CombatCue.ENGINE_MAIN_CUT);
        assertEquals(1, cuts.size());
        assertEquals(0.0, cuts.get(0).x(), EPSILON, "at the engines that were burning");
        assertTrue(shots(CombatCue.ENGINE_LIFT_CUT).isEmpty(), "the lift engines still burn");
        List<Loop> main = loopsOf(1, EngineSort.MAIN);
        Loop stop = main.get(main.size() - 1);
        assertEquals(Kind.STOP, stop.kind());
        assertTrue(main.get(main.size() - 2).volume() <= 0.05f, "stopped while still audible");
        assertEquals(1, main.stream().filter(loop -> loop.kind() == Kind.STOP).count());
        assertEquals(1, sound.activeLoops());
    }

    @Test
    @DisplayName("a ship the server stops telling about at all is a ship whose engines went out")
    void aShipLeftOutOfTheSetIsDark() {
        play(1.0, ship(1, engine(EngineSort.MANEUVERING, 0, 0.9)));
        frames.clear();
        play(2.0, NOTHING);
        assertEquals(1, shots(CombatCue.ENGINE_MANEUVER_CUT).size());
        assertEquals(1, loops(Kind.STOP, EngineSort.MANEUVERING).size());
        assertEquals(0, sound.activeLoops());
    }

    @Test
    @DisplayName("an engine off for under 0.15 s neither cuts nor ignites, nor puffs")
    void aFlickerIsNothing() {
        Map<Long, View> lit = ship(1, engine(EngineSort.MAIN, 0, 0.9), engine(EngineSort.THRUSTER, 4, 0.5));
        play(1.0, lit);
        frames.clear();
        tick(NOTHING);
        tick(NOTHING);
        play(1.0, lit);
        assertEquals(0, shotCount(), "0.10 s off is a flicker: " + frames);
        assertTrue(loops(Kind.STOP, EngineSort.MAIN).isEmpty());
        assertTrue(loops(Kind.START, EngineSort.MAIN).isEmpty());
    }

    @Test
    @DisplayName("an engine off for longer than the grace cuts, and lights again with an ignite")
    void aRealGapCutsAndRelights() {
        Map<Long, View> lit = ship(1, engine(EngineSort.MAIN, 0, 0.9));
        play(1.0, lit);
        frames.clear();
        play(0.25, NOTHING);
        play(1.0, lit);
        assertEquals(1, shots(CombatCue.ENGINE_MAIN_CUT).size());
        assertEquals(1, shots(CombatCue.ENGINE_MAIN_IGNITE).size());
        assertTrue(shotTimes(CombatCue.ENGINE_MAIN_CUT).get(0) < shotTimes(CombatCue.ENGINE_MAIN_IGNITE).get(0));
    }

    @Test
    @DisplayName("the same ship and sort never ignites or cuts again within 0.4 s")
    void noRepeatWithinFourTenths() {
        Map<Long, View> lit = ship(1, engine(EngineSort.LIFT, 0, 0.9));
        for (int cycle = 0; cycle < 12; cycle++) {
            play(0.1, lit);
            play(0.2, NOTHING);
        }
        for (CombatCue cue : List.of(CombatCue.ENGINE_LIFT_IGNITE, CombatCue.ENGINE_LIFT_CUT)) {
            List<Double> times = shotTimes(cue);
            assertTrue(times.size() >= 3, cue + " played " + times.size());
            for (int index = 1; index < times.size(); index++) {
                assertTrue(times.get(index) - times.get(index - 1) >= EngineSoundController.REPEAT_SECONDS - EPSILON,
                        cue + " again after " + (times.get(index) - times.get(index - 1)) + " s");
            }
        }
    }

    @Test
    @DisplayName("a main bank's burn jumping by a quarter or more in a few ticks surges once")
    void aJumpSurges() {
        play(1.0, ship(1, engine(EngineSort.MAIN, 0, 0.3), engine(EngineSort.MAIN, 2, 0.3)));
        frames.clear();
        play(1.0, ship(1, engine(EngineSort.MAIN, 0, 0.6), engine(EngineSort.MAIN, 2, 0.6)));
        assertEquals(1, shots(CombatCue.ENGINE_MAIN_SURGE).size(), "a bank of two is one surge");
        assertEquals(1.0, shots(CombatCue.ENGINE_MAIN_SURGE).get(0).x(), EPSILON);
        frames.clear();
        play(1.0, ship(1, engine(EngineSort.MAIN, 0, 0.75), engine(EngineSort.MAIN, 2, 0.75)));
        assertTrue(shots(CombatCue.ENGINE_MAIN_SURGE).isEmpty(), "0.84 to 0.94 is no surge");
    }

    @Test
    @DisplayName("a slow climb, a lighting engine and a maneuvering engine never surge")
    void whatDoesNotSurge() {
        for (int step = 0; step <= 40; step++) {
            tick(ship(1, engine(EngineSort.MAIN, 0, 0.2 + step * 0.015)));
        }
        tick(ship(2, engine(EngineSort.MAIN, 30, 0.2)));
        tick(together(ship(2, engine(EngineSort.MAIN, 30, 0.9)), ship(1, engine(EngineSort.MAIN, 0, 0.8))));
        play(0.5, together(ship(2, engine(EngineSort.MAIN, 30, 0.9)), ship(1, engine(EngineSort.MAIN, 0, 0.8))));
        play(0.5, ship(3, engine(EngineSort.MANEUVERING, 10, 0.1)));
        play(0.5, ship(3, engine(EngineSort.MANEUVERING, 10, 1.0)));
        assertTrue(shots(CombatCue.ENGINE_MAIN_SURGE).isEmpty(), shots(CombatCue.ENGINE_MAIN_SURGE).toString());
        assertEquals(2, shots(CombatCue.ENGINE_MAIN_IGNITE).size());
    }

    @Test
    @DisplayName("an attitude thruster puffs for each new firing, at most once every 3 ticks a ship")
    void puffsAreRateLimited() {
        tick(ship(1, engine(EngineSort.THRUSTER, 1, 0.5)));
        tick(ship(1, engine(EngineSort.THRUSTER, 1, 0.5), engine(EngineSort.THRUSTER, 2, 0.5)));
        tick(ship(1, engine(EngineSort.THRUSTER, 1, 0.5), engine(EngineSort.THRUSTER, 2, 0.5)));
        tick(ship(1, engine(EngineSort.THRUSTER, 1, 0.5), engine(EngineSort.THRUSTER, 2, 0.5),
                engine(EngineSort.THRUSTER, 3, 0.5)));
        List<Double> times = shotTimes(EngineSoundController.PUFFS.toArray(CombatCue[]::new));
        assertEquals(2, times.size(), "the second firing came one tick after the first");
        assertEquals(EngineSoundController.PUFF_GAP_SECONDS, times.get(1) - times.get(0), EPSILON);
        List<Shot> puffs = shots(EngineSoundController.PUFFS.toArray(CombatCue[]::new));
        assertEquals(1.0, puffs.get(0).x(), EPSILON);
        assertEquals(3.0, puffs.get(1).x(), EPSILON, "at the thruster that fired");
        assertTrue(shots(CombatCue.ENGINE_MAIN_IGNITE, CombatCue.ENGINE_MANEUVER_IGNITE,
                CombatCue.ENGINE_LIFT_IGNITE).isEmpty(), "a thruster has no ignite");
    }

    @Test
    @DisplayName("no two puffs in a row are the same sample, and every sample is used")
    void puffsVary() {
        for (int firing = 0; firing < 60; firing++) {
            tick(ship(1, engine(EngineSort.THRUSTER, 1, 0.5)));
            play(0.25, NOTHING);
        }
        List<Shot> puffs = shots(EngineSoundController.PUFFS.toArray(CombatCue[]::new));
        assertEquals(60, puffs.size());
        for (int index = 1; index < puffs.size(); index++) {
            assertNotEquals(puffs.get(index - 1).play().cue(), puffs.get(index).play().cue(), "puff " + index);
        }
        assertEquals(EngineSoundController.PUFFS.size(),
                puffs.stream().map(shot -> shot.play().cue()).distinct().count());
        assertTrue(shots(CombatCue.ENGINE_THRUSTER_LOOP).isEmpty());
        assertTrue(loops(Kind.START, EngineSort.THRUSTER).isEmpty(), "short firings never hiss");
    }

    @Test
    @DisplayName("the thrusters' hiss loop starts only once they have burned for longer than half a second")
    void hissOnlyForALongBurn() {
        Map<Long, View> lit = ship(1, engine(EngineSort.THRUSTER, 1, 0.6));
        play(EngineSoundController.HISS_AFTER_SECONDS, lit);
        assertTrue(loops(Kind.START, EngineSort.THRUSTER).isEmpty());
        play(0.2, lit);
        assertEquals(1, loops(Kind.START, EngineSort.THRUSTER).size());
    }

    @Test
    @DisplayName("a damaged engine that burns coughs every 0.6 to 1.8 s, one cough at a time, at the damaged engine")
    void aDamagedEngineCoughs() {
        play(30.0, ship(1, engine(EngineSort.MAIN, 0, 0.9), damaged(EngineSort.MAIN, 6, 0.7)));
        List<Double> times = shotTimes(EngineSoundController.COUGHS.toArray(CombatCue[]::new));
        assertTrue(times.size() >= 15 && times.size() <= 50, times.size() + " coughs in 30 s");
        assertTrue(times.get(0) - frameTimes.get(0) <= EngineSoundController.COUGH_MAX_SECONDS + TICK + EPSILON);
        Set<Double> gaps = new HashSet<>();
        for (int index = 1; index < times.size(); index++) {
            double gap = times.get(index) - times.get(index - 1);
            assertTrue(gap >= EngineSoundController.COUGH_MIN_SECONDS - EPSILON, "gap " + gap);
            assertTrue(gap >= EngineSoundController.COUGH_SECONDS - EPSILON, "two coughs going at once");
            assertTrue(gap <= EngineSoundController.COUGH_MAX_SECONDS + TICK + EPSILON, "gap " + gap);
            gaps.add(Math.round(gap * 20) / 20.0);
        }
        assertTrue(gaps.size() > 4, "coughs come at random: " + gaps);
        for (Shot cough : shots(EngineSoundController.COUGHS.toArray(CombatCue[]::new))) {
            assertEquals(6.0, cough.x(), EPSILON);
        }
    }

    @Test
    @DisplayName("a healthy engine and a damaged one that does not burn never cough")
    void onlyABurningDamagedEngineCoughs() {
        play(10.0, ship(1, engine(EngineSort.MAIN, 0, 0.9)));
        play(5.0, NOTHING);
        assertTrue(shots(EngineSoundController.COUGHS.toArray(CombatCue[]::new)).isEmpty());
    }

    @Test
    @DisplayName("engines already burning on joining start their loops with no ignite and no puff")
    void alreadyBurningOnJoining() {
        sound = new EngineSoundController(new Random(3));
        play(0.5, NOTHING);
        play(1.0, ship(1, engine(EngineSort.MAIN, 0, 0.9), engine(EngineSort.THRUSTER, 2, 0.5)));
        assertEquals(0, shotCount());
        assertEquals(1, loops(Kind.START, EngineSort.MAIN).size());
        assertEquals(1, loops(Kind.START, EngineSort.THRUSTER).size(), "already burning, so already hissing");
    }

    @Test
    @DisplayName("after a reset, as on a dimension change, burning engines are arrivals, not ignitions")
    void alreadyBurningAfterAReset() {
        play(1.0, ship(1, engine(EngineSort.MAIN, 0, 0.9)));
        List<Loop> stops = sound.reset();
        assertEquals(1, stops.size());
        assertEquals(Kind.STOP, stops.get(0).kind());
        assertEquals(0, sound.activeLoops());
        frames.clear();
        play(0.2, NOTHING);
        play(1.0, ship(2, engine(EngineSort.LIFT, 0, 0.9)));
        assertEquals(0, shotCount());
        assertEquals(1, loops(Kind.START, EngineSort.LIFT).size());
        frames.clear();
        play(2.0, NOTHING);
        play(1.0, ship(3, engine(EngineSort.LIFT, 0, 0.9)));
        assertEquals(1, shots(CombatCue.ENGINE_LIFT_IGNITE).size(), "once the warm-up is over, a lighting ignites");
    }

    @Test
    @DisplayName("a ship coming into view after the listener jumps, as by a teleport, is an arrival")
    void aJumpIsAnArrival() {
        listenerX = 500.0;
        play(1.0, ship(1, engine(EngineSort.MAIN, 510, 0.9)));
        assertEquals(0, shotCount());
        assertEquals(1, loops(Kind.START, EngineSort.MAIN).size());
    }

    @Test
    @DisplayName("a ship hidden from the player goes quiet without a cut, and coming back burning does not ignite")
    void hiddenGoesQuiet() {
        play(1.0, ship(1, engine(EngineSort.MAIN, 0, 0.9), damaged(EngineSort.LIFT, 3, 0.9)));
        frames.clear();
        play(3.0, Map.of(1L, View.hidden()));
        assertEquals(0, shotCount(), "no cut and no cough for a hidden ship");
        List<Loop> main = loopsOf(1, EngineSort.MAIN);
        assertEquals(Kind.STOP, main.get(main.size() - 1).kind());
        assertTrue(main.get(main.size() - 2).volume() <= 0.05f, "wound down, not cut off");
        assertEquals(0, sound.activeLoops());
        frames.clear();
        play(1.0, ship(1, engine(EngineSort.MAIN, 0, 0.9)));
        assertTrue(shots(CombatCue.ENGINE_MAIN_IGNITE).isEmpty());
        assertEquals(1, loops(Kind.START, EngineSort.MAIN).size());
    }

    @Test
    @DisplayName("a replaced ship's loops stop and its next burn is an arrival; no other ship is touched")
    void forgettingAShip() {
        play(1.0, together(ship(1, engine(EngineSort.MAIN, 0, 0.9)), ship(2, engine(EngineSort.MAIN, 9, 0.9))));
        List<Loop> stopped = sound.forget(1L);
        assertEquals(1, stopped.size());
        assertEquals(1L, stopped.get(0).shipId());
        assertEquals(1, sound.activeLoops());
        frames.clear();
        play(1.0, together(ship(1, engine(EngineSort.MAIN, 0, 0.9)), ship(2, engine(EngineSort.MAIN, 9, 0.9))));
        assertEquals(0, shotCount());
        assertEquals(1, loops(Kind.START, EngineSort.MAIN).size());
        assertEquals(2, sound.activeLoops());
    }

    @Test
    @DisplayName("loops are capped for all ships together, and the loudest at the ear keep theirs")
    void loopsAreCapped() {
        Map<Long, View> fleet = new LinkedHashMap<>();
        for (long id = 1; id <= 20; id++) {
            fleet.putAll(ship(id, engine(EngineSort.MAIN, id * 4.0, 1.0)));
        }
        play(2.0, fleet);
        assertEquals(EngineSoundController.MAX_LOOPS, sound.activeLoops());
        for (Loop start : loops(Kind.START, EngineSort.MAIN)) {
            assertTrue(start.shipId() <= EngineSoundController.MAX_LOOPS, "ship " + start.shipId() + " is far");
        }
        // A weak engine close by is louder at the ear than full burns at the edge of hearing.
        frames.clear();
        Map<Long, View> edge = new LinkedHashMap<>();
        for (long id = 101; id <= 112; id++) {
            edge.putAll(ship(id, engine(EngineSort.MAIN, 90.0, 1.0)));
        }
        edge.putAll(ship(200, engine(EngineSort.MAIN, 5.0, 0.2)));
        sound.reset();
        play(3.0, edge);
        assertEquals(EngineSoundController.MAX_LOOPS, sound.activeLoops());
        assertFalse(loopsOf(200, EngineSort.MAIN).isEmpty(), "the near engine is heard");
        assertTrue(loopsOf(112, EngineSort.MAIN).isEmpty(), "one far ship goes without");
    }

    @Test
    @DisplayName("a louder ship takes a slot only once the quietest has wound down: never over the cap, never a click")
    void displacementWindsDown() {
        Map<Long, View> fleet = new LinkedHashMap<>();
        for (long id = 1; id <= EngineSoundController.MAX_LOOPS; id++) {
            fleet.putAll(ship(id, engine(EngineSort.MAIN, 20.0 + id, 1.0)));
        }
        play(2.0, fleet);
        frames.clear();
        fleet.putAll(ship(99, engine(EngineSort.MAIN, 1.0, 1.0)));
        int running = EngineSoundController.MAX_LOOPS;
        float lastOfTwelve = 1.0f;
        for (int step = 0; step < 60; step++) {
            Frame frame = tick(fleet);
            for (Loop loop : frame.loops()) {
                if (loop.kind() == Kind.START) {
                    running++;
                } else if (loop.kind() == Kind.STOP) {
                    running--;
                    assertEquals(EngineSoundController.MAX_LOOPS, loop.shipId(), "the quietest is displaced");
                    assertTrue(lastOfTwelve <= 0.05f, "cut while still at " + lastOfTwelve);
                } else if (loop.shipId() == EngineSoundController.MAX_LOOPS) {
                    lastOfTwelve = loop.volume();
                }
            }
            assertTrue(running <= EngineSoundController.MAX_LOOPS, "over the cap at step " + step);
            assertEquals(running, sound.activeLoops());
        }
        assertEquals(1, loops(Kind.START, EngineSort.MAIN).size());
        assertEquals(99L, loops(Kind.START, EngineSort.MAIN).get(0).shipId());
    }

    @Test
    @DisplayName("main and lift engines are heard to 96 m, maneuvering engines and thrusters to 48 m")
    void ranges() {
        play(1.0, together(ship(1, engine(EngineSort.MAIN, 100, 1.0)), ship(2, engine(EngineSort.MANEUVERING, 50, 1.0)),
                ship(3, engine(EngineSort.LIFT, 90, 1.0)), ship(4, engine(EngineSort.MANEUVERING, 40, 1.0))));
        assertTrue(loopsOf(1, EngineSort.MAIN).isEmpty());
        assertTrue(loopsOf(2, EngineSort.MANEUVERING).isEmpty());
        assertFalse(loopsOf(3, EngineSort.LIFT).isEmpty());
        assertFalse(loopsOf(4, EngineSort.MANEUVERING).isEmpty());
        assertTrue(shots(CombatCue.ENGINE_MAIN_IGNITE).isEmpty(), "an ignite out of earshot is not played");
        assertEquals(1, shots(CombatCue.ENGINE_LIFT_IGNITE).size());
        assertEquals(1, shots(CombatCue.ENGINE_MANEUVER_IGNITE).size());
        assertEquals(40.0, shots(CombatCue.ENGINE_MANEUVER_IGNITE).get(0).x(), EPSILON);
    }

    @Test
    @DisplayName("an ignite's volume follows the burn it lit at")
    void igniteVolumeFollowsTheBurn() {
        play(1.0, together(ship(1, engine(EngineSort.MAIN, 0, 1.0)), ship(2, engine(EngineSort.MAIN, 0, 0.1))));
        List<Shot> ignites = shots(CombatCue.ENGINE_MAIN_IGNITE);
        assertEquals(2, ignites.size());
        Shot strong = ignites.stream().filter(shot -> shot.shipId() == 1).findFirst().orElseThrow();
        Shot weak = ignites.stream().filter(shot -> shot.shipId() == 2).findFirst().orElseThrow();
        assertTrue(strong.play().volume() > weak.play().volume());
    }

    @Test
    @DisplayName("the viewer's volume damps loops and one-shots alike, and zero plays nothing at all")
    void accessibilityVolume() {
        config = new AccessibilityConfig(false, false, false, 0.5, false, true);
        play(1.0, ship(1, engine(EngineSort.MAIN, 0, 1.0)));
        float halfShot = shots(CombatCue.ENGINE_MAIN_IGNITE).get(0).play().volume();
        float halfLoop = loopsOf(1, EngineSort.MAIN).get(loopsOf(1, EngineSort.MAIN).size() - 1).volume();
        config = FULL;
        frames.clear();
        play(1.0, ship(2, engine(EngineSort.MAIN, 0, 1.0)));
        assertEquals(halfShot * 2.0f, shots(CombatCue.ENGINE_MAIN_IGNITE).get(0).play().volume(), 1.0e-5f);
        assertEquals(halfLoop * 2.0f,
                loopsOf(2, EngineSort.MAIN).get(loopsOf(2, EngineSort.MAIN).size() - 1).volume(), 1.0e-5f);
        config = new AccessibilityConfig(false, false, false, 0.0, false, true);
        frames.clear();
        play(5.0, ship(3, engine(EngineSort.MAIN, 0, 1.0), damaged(EngineSort.THRUSTER, 1, 0.5)));
        assertEquals(0, shotCount());
        assertTrue(loopsOf(3, EngineSort.MAIN).isEmpty());
    }

    @Test
    @DisplayName("a resume from pause keeps every running loop: no stop, no restart, no swell, no one-shot")
    void aResumeKeepsTheLoops() {
        Map<Long, View> lit = ship(1, engine(EngineSort.MAIN, 0, 0.9), engine(EngineSort.LIFT, 4, 0.6));
        play(2.0, lit);
        List<Loop> before = loopsOf(1, EngineSort.MAIN);
        float level = before.get(before.size() - 1).volume();
        sound.rebase();
        ticks += 400;
        frames.clear();
        // While the plume store is stale after the pause the ship is only fading, then gone, until the server's
        // next word: a heartbeat at most a second later.
        play(0.4, Map.of(1L, View.heard(List.of())));
        play(0.6, NOTHING);
        play(1.0, lit);
        assertEquals(0, shotCount(), "no cut, no ignite: " + shots());
        assertTrue(loops(Kind.STOP, EngineSort.MAIN).isEmpty(), "the main loop is not cut");
        assertTrue(loops(Kind.START, EngineSort.MAIN).isEmpty(), "nor started again");
        assertTrue(loops(Kind.STOP, EngineSort.LIFT).isEmpty());
        assertTrue(loops(Kind.START, EngineSort.LIFT).isEmpty());
        for (Loop loop : loopsOf(1, EngineSort.MAIN)) {
            assertEquals(level, loop.volume(), 1.0e-4f, "the loop holds its level through the gap");
        }
        assertEquals(2, sound.activeLoops());
    }

    @Test
    @DisplayName("a rebase emits nothing itself")
    void aRebaseIsSilent() {
        play(1.0, ship(1, engine(EngineSort.MAIN, 0, 0.9)));
        sound.rebase();
        assertEquals(1, sound.activeLoops());
    }

    @Test
    @DisplayName("a ship not heard burning again after a resume winds down without a cut once the hold is over")
    void aHeldShipNeverHeardAgainWindsDown() {
        play(1.0, ship(1, engine(EngineSort.MAIN, 0, 0.9)));
        sound.rebase();
        ticks += 400;
        frames.clear();
        play(EngineSoundController.RESUME_HOLD_SECONDS - 0.1, NOTHING);
        assertTrue(loops(Kind.STOP, EngineSort.MAIN).isEmpty(), "held for the whole hold");
        assertEquals(1, sound.activeLoops());
        play(2.0, NOTHING);
        assertEquals(0, shotCount(), "no cut for a ship that only went unheard");
        List<Loop> main = loopsOf(1, EngineSort.MAIN);
        assertEquals(Kind.STOP, main.get(main.size() - 1).kind());
        assertTrue(main.get(main.size() - 2).volume() <= 0.05f, "wound down, not cut off");
        assertEquals(0, sound.activeLoops());
    }

    @Test
    @DisplayName("after a resume, a ship first heard burning is an arrival, and a hidden held ship goes quiet")
    void afterAResume() {
        play(1.0, ship(1, engine(EngineSort.MAIN, 0, 0.9)));
        sound.rebase();
        ticks += 400;
        frames.clear();
        play(3.0, together(Map.of(1L, View.hidden()), ship(2, engine(EngineSort.LIFT, 3, 0.9))));
        assertEquals(0, shotCount());
        assertEquals(1, loops(Kind.START, EngineSort.LIFT).size());
        assertEquals(1, loops(Kind.STOP, EngineSort.MAIN).size(), "hidden is hidden, held or not");
    }
}
