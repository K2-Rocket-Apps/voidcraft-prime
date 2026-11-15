package dev.voidcraft.client.audio;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.client.audio.ThrusterLoopController.Command;
import dev.voidcraft.client.audio.ThrusterLoopController.Kind;
import dev.voidcraft.client.bridge.AccessibilityConfig;
import dev.voidcraft.client.propulsion.ThrusterPlumeEffects.Plume;
import dev.voidcraft.model.propulsion.ActuatorClass;
import dev.voidcraft.model.propulsion.ActuatorPlumeSample;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.ModelVector;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class ThrusterLoopControllerTest {

    private static final AccessibilityConfig FULL = AccessibilityConfig.defaults();
    private static final Map<Long, Double> NOTHING = Map.of();

    @Test
    void replacingOnePublicationOriginRestartsOnlyThatShipsSound() {
        ThrusterLoopController controller = new ThrusterLoopController();
        controller.update(ships(1, 1, 2, 1), FULL);
        List<Command> stopped = controller.stop(1L);
        only(stopped, Kind.STOP, 1L);
        assertEquals(1, controller.activeLoops(), "the other ship keeps its own sound state");
        var next = controller.update(ships(1, 1, 2, 1), FULL);
        only(next, Kind.START, 1L);
        only(next, Kind.SUSTAIN, 2L);
    }

    private static Map<Long, Double> ships(Object... shipThenLevel) {
        Map<Long, Double> levels = new TreeMap<>();
        for (int index = 0; index < shipThenLevel.length; index += 2) {
            levels.put(((Number) shipThenLevel[index]).longValue(), ((Number) shipThenLevel[index + 1]).doubleValue());
        }
        return levels;
    }

    private static Command only(List<Command> commands, Kind kind, long shipId) {
        List<Command> matching = commands.stream()
                .filter(command -> command.kind() == kind && command.shipId() == shipId)
                .toList();
        assertEquals(1, matching.size(), kind + " for ship " + shipId + " in " + commands);
        return matching.get(0);
    }

    private static Plume plume(double intensity) {
        return new Plume(new ActuatorPlumeSample(
                new ModelPoint(0, 0, 0),
                new ModelVector(0, 0, 1),
                ActuatorClass.MAIN_ENGINE,
                intensity,
                false), intensity);
    }

    @Test
    @DisplayName("no authoritative thrust, no loop: nothing starts from an empty or sub-threshold set")
    void noThrustNoLoop() {
        ThrusterLoopController controller = new ThrusterLoopController();
        assertTrue(controller.update(NOTHING, FULL).isEmpty());
        assertTrue(controller.update(ships(1, 0.0), FULL).isEmpty());
        assertTrue(controller.update(ships(1, ThrusterLoopController.START_LEVEL / 2), FULL).isEmpty());
        assertEquals(0, controller.activeLoops());
    }

    @Test
    @DisplayName("a ship burning starts exactly one loop, and keeps exactly one however long it burns")
    void oneLoopPerShip() {
        ThrusterLoopController controller = new ThrusterLoopController();
        List<Command> first = controller.update(ships(7, 0.8), FULL);
        assertEquals(1, first.size());
        assertEquals(Kind.START, first.get(0).kind());
        for (int tick = 0; tick < 30; tick++) {
            List<Command> later = controller.update(ships(7, 0.8), FULL);
            assertEquals(1, later.size());
            assertEquals(Kind.SUSTAIN, later.get(0).kind());
        }
        assertEquals(1, controller.activeLoops());
    }

    @Test
    @DisplayName("many actuators on one hull collapse to one level, not one loop each")
    void manyPlumesOneLevel() {
        List<Plume> plumes = new ArrayList<>();
        for (int actuator = 0; actuator < 12; actuator++) {
            plumes.add(plume(0.4));
        }
        double level = ThrusterLoopController.levelOf(plumes);
        assertTrue(level > 0.4 && level <= 1.0, "level " + level);
        assertEquals(0.0, ThrusterLoopController.levelOf(List.of()));
        assertTrue(ThrusterLoopController.levelOf(List.of(plume(0.9)))
                > ThrusterLoopController.levelOf(List.of(plume(0.3))));
        assertTrue(ThrusterLoopController.levelOf(List.of(plume(0.5), plume(0.5)))
                > ThrusterLoopController.levelOf(List.of(plume(0.5))), "a second engine adds to the burn");
    }

    @Test
    @DisplayName("the loop's volume and pitch follow the authoritative thrust level up and down")
    void sustainsWithIntensity() {
        ThrusterLoopController controller = new ThrusterLoopController();
        Command low = null;
        for (int tick = 0; tick < 20; tick++) {
            low = only(controller.update(ships(1, 0.25), FULL), tick == 0 ? Kind.START : Kind.SUSTAIN, 1);
        }
        Command high = null;
        for (int tick = 0; tick < 20; tick++) {
            high = only(controller.update(ships(1, 0.95), FULL), Kind.SUSTAIN, 1);
        }
        assertTrue(high.volume() > low.volume(), "full burn is louder than a trickle");
        assertTrue(high.pitch() > low.pitch(), "full burn is higher than a trickle");
        Command backDown = null;
        for (int tick = 0; tick < 20; tick++) {
            backDown = only(controller.update(ships(1, 0.25), FULL), Kind.SUSTAIN, 1);
        }
        assertEquals(low.volume(), backDown.volume(), 1.0e-6f);
    }

    @Test
    @DisplayName("volume never jumps: a step from silence to full thrust is slewed, not clicked in")
    void volumeIsSlewed() {
        ThrusterLoopController controller = new ThrusterLoopController();
        float previous = 0.0f;
        boolean reachedTarget = false;
        for (int tick = 0; tick < 30; tick++) {
            List<Command> commands = controller.update(ships(1, 1.0), FULL);
            float volume = commands.get(0).volume();
            float largestStep = (float) (ThrusterLoopController.MAX_VOLUME * ThrusterLoopController.SLEW_PER_TICK);
            assertTrue(volume - previous <= largestStep + 1.0e-6f,
                    "tick " + tick + " jumped " + (volume - previous));
            previous = volume;
            reachedTarget = volume >= ThrusterLoopController.MAX_VOLUME - 1.0e-6f;
        }
        assertTrue(reachedTarget, "the slew still arrives");
    }

    @Test
    @DisplayName("when thrust stops the loop ramps down and is cut once inaudible, exactly once")
    void cutsCleanly() {
        ThrusterLoopController controller = new ThrusterLoopController();
        for (int tick = 0; tick < 20; tick++) {
            controller.update(ships(3, 1.0), FULL);
        }
        List<Command> all = new ArrayList<>();
        for (int tick = 0; tick < 40; tick++) {
            all.addAll(controller.update(NOTHING, FULL));
        }
        List<Command> stops = all.stream().filter(command -> command.kind() == Kind.STOP).toList();
        assertEquals(1, stops.size(), "exactly one cut");
        assertEquals(3L, stops.get(0).shipId());
        Command lastAudible = all.get(all.indexOf(stops.get(0)) - 1);
        assertEquals(Kind.SUSTAIN, lastAudible.kind());
        assertTrue(lastAudible.volume() <= 0.05f, "cut at " + lastAudible.volume() + " is a click, not a fade");
        // Volume only ever falls while it winds down.
        float previous = Float.MAX_VALUE;
        for (Command command : all) {
            if (command.kind() == Kind.SUSTAIN) {
                assertTrue(command.volume() <= previous + 1.0e-6f);
                previous = command.volume();
            }
        }
        assertEquals(0, controller.activeLoops());
        assertTrue(controller.update(NOTHING, FULL).isEmpty(), "nothing after the cut");
    }

    @Test
    @DisplayName("a level between the stop and start thresholds neither starts a loop nor cuts a running one")
    void hysteresis() {
        double between = (ThrusterLoopController.START_LEVEL + ThrusterLoopController.STOP_LEVEL) / 2;
        ThrusterLoopController idle = new ThrusterLoopController();
        assertTrue(idle.update(ships(1, between), FULL).isEmpty());
        ThrusterLoopController running = new ThrusterLoopController();
        for (int tick = 0; tick < 20; tick++) {
            running.update(ships(1, 0.5), FULL);
        }
        for (int tick = 0; tick < 60; tick++) {
            for (Command command : running.update(ships(1, between), FULL)) {
                assertFalse(command.kind() == Kind.STOP, "a marginal level must not flap the loop off");
            }
        }
        assertEquals(1, running.activeLoops());
    }

    @Test
    @DisplayName("loops are capped and the loudest ships keep theirs")
    void loopsAreCapped() {
        ThrusterLoopController controller = new ThrusterLoopController();
        Map<Long, Double> fleet = new TreeMap<>();
        for (long ship = 1; ship <= 12; ship++) {
            fleet.put(ship, ship / 12.0);
        }
        for (int tick = 0; tick < 5; tick++) {
            controller.update(fleet, FULL);
        }
        assertEquals(ThrusterLoopController.MAX_LOOPS, controller.activeLoops());
        List<Command> sustain = controller.update(fleet, FULL);
        for (Command command : sustain) {
            assertTrue(command.shipId() > 12 - ThrusterLoopController.MAX_LOOPS,
                    "ship " + command.shipId() + " is not among the loudest");
        }
    }

    @Test
    @DisplayName("the viewer's volume setting damps the loop, and zero starts none")
    void accessibilityDampsTheLoop() {
        ThrusterLoopController full = new ThrusterLoopController();
        ThrusterLoopController half = new ThrusterLoopController();
        Command loud = null;
        Command soft = null;
        for (int tick = 0; tick < 20; tick++) {
            loud = full.update(ships(1, 0.9), new AccessibilityConfig(false, false, false, 1.0, false, true)).get(0);
            soft = half.update(ships(1, 0.9), new AccessibilityConfig(false, false, false, 0.5, false, true)).get(0);
        }
        assertEquals(loud.volume() * 0.5f, soft.volume(), 1.0e-6f);
        ThrusterLoopController muted = new ThrusterLoopController();
        AccessibilityConfig silent = new AccessibilityConfig(false, false, false, 0.0, false, true);
        assertTrue(muted.update(ships(1, 0.9), silent).isEmpty());
    }

    @Test
    @DisplayName("stopAll cuts every running loop and forgets them, as leaving the world must")
    void stopAllCutsEverything() {
        ThrusterLoopController controller = new ThrusterLoopController();
        controller.update(ships(1, 0.9, 2, 0.6), FULL);
        List<Command> stops = controller.stopAll();
        assertEquals(2, stops.size());
        assertTrue(stops.stream().allMatch(command -> command.kind() == Kind.STOP));
        assertEquals(0, controller.activeLoops());
        assertTrue(controller.stopAll().isEmpty());
    }

    @Test
    @DisplayName("a hull that becomes the loudest takes a loop from the quietest, which winds down rather than cutting")
    void rankingSwapDemotesTheQuietestGracefully() {
        ThrusterLoopController controller = new ThrusterLoopController();
        Map<Long, Double> fleet = new TreeMap<>();
        for (long ship = 1; ship <= ThrusterLoopController.MAX_LOOPS; ship++) {
            fleet.put(ship, 0.4 + ship * 0.05);
        }
        for (int tick = 0; tick < 10; tick++) {
            controller.update(fleet, FULL);
        }
        // A seventh hull lights up louder than all of them: ship 1, the quietest, is demoted.
        fleet.put(99L, 1.0);
        List<Command> next = controller.update(fleet, FULL);
        assertEquals(1, next.stream().filter(command -> command.kind() == Kind.START).count());
        assertEquals(99L, only(next, Kind.START, 99L).shipId());
        assertTrue(next.stream().noneMatch(command -> command.kind() == Kind.STOP),
                "the demoted loop is wound down, never cut while audible");
        Command demoted = only(next, Kind.SUSTAIN, 1L);
        assertTrue(demoted.volume() < ThrusterLoopController.MAX_VOLUME * 0.45f, "ship 1 is fading, not held");
        List<Command> later = new ArrayList<>();
        for (int tick = 0; tick < 20; tick++) {
            later.addAll(controller.update(fleet, FULL));
        }
        assertEquals(1, later.stream().filter(command -> command.kind() == Kind.STOP && command.shipId() == 1L).count(),
                "the demoted loop is cut exactly once, after it has faded");
        assertEquals(ThrusterLoopController.MAX_LOOPS, controller.activeLoops());
    }
}
