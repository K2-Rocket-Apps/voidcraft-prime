package dev.voidcraft.client.audio;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.client.audio.TractorLoopController.Command;
import dev.voidcraft.client.audio.TractorLoopController.Hum;
import dev.voidcraft.client.audio.TractorLoopController.Key;
import dev.voidcraft.client.audio.TractorLoopController.Kind;
import dev.voidcraft.client.bridge.AccessibilityConfig;
import dev.voidcraft.client.tractor.TractorBeamEffects.Beam;
import dev.voidcraft.model.audio.CombatCue;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.tractor.TractorBeamPhase;
import dev.voidcraft.model.tractor.TractorBeamSample;
import dev.voidcraft.model.tractor.TractorMode;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class TractorLoopControllerTest {

    private static final AccessibilityConfig DEFAULTS = AccessibilityConfig.defaults();

    private final TractorLoopController controller = new TractorLoopController();

    private static Key key(long source, double x) {
        return new Key(source, new ModelPoint(x, 1.5, 3.5));
    }

    private static TractorBeamSample sample(double x, int band) {
        return new TractorBeamSample(new ModelPoint(x, 1.5, 3.5), 22L, new ModelPoint(0.5, 2.5, -30.5),
                TractorMode.PULL, band, TractorBeamPhase.HELD);
    }

    private List<Command> run(Map<Key, Hum> hums, int ticks) {
        List<Command> last = List.of();
        for (int tick = 0; tick < ticks; tick++) {
            last = controller.update(hums, DEFAULTS);
        }
        return last;
    }

    @Test
    @DisplayName("a held beam hums, one per emitter; an ending beam asks for no hum")
    void humsFromHeldBeamsOnly() {
        Map<Key, Hum> hums = TractorLoopController.humsOf(List.of(
                new Beam(1L, sample(0.5, 2), 1.0, false),
                new Beam(1L, sample(0.5, 2), 0.4, false),
                new Beam(1L, sample(2.5, 0), 0.8, true)));

        assertEquals(Map.of(key(1L, 0.5), new Hum(1.0, 2)), hums);
    }

    @Test
    @DisplayName("a hum starts quietly, swells over a few ticks rather than clicking in, and holds")
    void startSlews() {
        Map<Key, Hum> hums = Map.of(key(1L, 0.5), new Hum(1.0, 0));

        List<Command> first = controller.update(hums, DEFAULTS);

        assertEquals(1, first.size());
        assertEquals(Kind.START, first.get(0).kind());
        assertTrue(first.get(0).volume() < TractorLoopController.MAX_VOLUME);
        List<Command> later = run(hums, 10);
        assertEquals(Kind.SUSTAIN, later.get(0).kind());
        assertEquals(TractorLoopController.MAX_VOLUME, later.get(0).volume(), 1e-6);
    }

    @Test
    @DisplayName("the pitch follows the strain band and glides between bands")
    void pitchFollowsBand() {
        Key hum = key(1L, 0.5);
        run(Map.of(hum, new Hum(1.0, 0)), 10);
        assertEquals(TractorLoopController.pitchOf(0), controller.update(Map.of(hum, new Hum(1.0, 0)), DEFAULTS)
                .get(0).pitch(), 1e-6);

        float stepped = controller.update(Map.of(hum, new Hum(1.0, 3)), DEFAULTS).get(0).pitch();
        float settled = run(Map.of(hum, new Hum(1.0, 3)), 20).get(0).pitch();

        assertTrue(stepped > TractorLoopController.pitchOf(0) && stepped < TractorLoopController.pitchOf(3),
                "a band change glides");
        assertEquals(TractorLoopController.pitchOf(3), settled, 1e-6);
        assertEquals(1.2f, TractorLoopController.pitchOf(3), 1e-6);
    }

    @Test
    @DisplayName("a beam that ends winds down to silence before its loop is cut")
    void stopAfterSilence() {
        Key hum = key(1L, 0.5);
        run(Map.of(hum, new Hum(1.0, 1)), 10);

        List<Command> first = controller.update(Map.of(), DEFAULTS);
        assertEquals(Kind.SUSTAIN, first.get(0).kind(), "an audible hum is never cut");
        List<Command> all = new java.util.ArrayList<>(first);
        for (int tick = 0; tick < 10; tick++) {
            all.addAll(controller.update(Map.of(), DEFAULTS));
        }

        assertEquals(1, all.stream().filter(command -> command.kind() == Kind.STOP).count());
        assertEquals(0, controller.activeLoops());
    }

    @Test
    @DisplayName("at most four hums sound; the loudest keep theirs")
    void capsLoops() {
        Map<Key, Hum> hums = new HashMap<>();
        for (int index = 0; index < 7; index++) {
            hums.put(key(index, 0.5), new Hum(0.3 + 0.1 * index, 0));
        }

        List<Command> started = controller.update(hums, DEFAULTS);

        assertEquals(TractorLoopController.MAX_LOOPS, started.size());
        assertTrue(started.stream().allMatch(command -> command.key().sourceId() >= 3L));
    }

    @Test
    @DisplayName("a muted viewer starts no hum")
    void mutedStartsNothing() {
        AccessibilityConfig muted = new AccessibilityConfig(false, false, false, 0.0, false, false);

        assertEquals(List.of(), controller.update(Map.of(key(1L, 0.5), new Hum(1.0, 0)), muted));
    }

    @Test
    @DisplayName("stopping all cuts every running hum")
    void stopAll() {
        run(Map.of(key(1L, 0.5), new Hum(1.0, 0), key(2L, 0.5), new Hum(1.0, 0)), 3);

        List<Command> stopped = controller.stopAll();

        assertEquals(2, stopped.size());
        assertTrue(stopped.stream().allMatch(command -> command.kind() == Kind.STOP));
        assertEquals(0, controller.activeLoops());
    }
    private static TractorBeamSample in(double x, TractorMode mode) {
        return new TractorBeamSample(new ModelPoint(x, 1.5, 3.5), 22L, new ModelPoint(0.5, 2.5, -30.5), mode, 1,
                TractorBeamPhase.HELD);
    }

    private static Key loop(long source, double x, CombatCue cue) {
        return new Key(source, new ModelPoint(x, 1.5, 3.5), cue);
    }

    @Test
    @DisplayName("a group of three beams is one hum and one second hum over it, however many hold, and reels as one")
    void oneHumAGroup() {
        Map<Key, Hum> loops = TractorLoopController.loopsOf(List.of(
                new Beam(1L, in(2.5, TractorMode.PULL), 0.8, false),
                new Beam(1L, in(0.5, TractorMode.PULL), 1.0, false),
                new Beam(1L, in(4.5, TractorMode.PULL), 0.6, false)), (ship, emitter) -> 1);

        assertEquals(Set.of(loop(1L, 0.5, CombatCue.TRACTOR_HUM), loop(1L, 0.5, CombatCue.TRACTOR_HUM_SECOND),
                loop(1L, 0.5, CombatCue.TRACTOR_REEL)), loops.keySet());
        assertEquals(1.0, loops.get(loop(1L, 0.5, CombatCue.TRACTOR_HUM)).level(), 1e-9, "its loudest beam");
    }

    @Test
    @DisplayName("a push and a tow have their loops, a hold only its hum, an ending beam none")
    void modeLoops() {
        Map<Key, Hum> loops = TractorLoopController.loopsOf(List.of(
                new Beam(1L, in(0.5, TractorMode.PUSH), 1.0, false),
                new Beam(2L, in(0.5, TractorMode.TOW), 1.0, false),
                new Beam(3L, in(0.5, TractorMode.HOLD), 1.0, false),
                new Beam(4L, in(0.5, TractorMode.PULL), 1.0, true)), (ship, emitter) -> 1);

        assertEquals(Set.of(loop(1L, 0.5, CombatCue.TRACTOR_HUM), loop(1L, 0.5, CombatCue.TRACTOR_PUSH),
                loop(2L, 0.5, CombatCue.TRACTOR_HUM), loop(2L, 0.5, CombatCue.TRACTOR_TOW),
                loop(3L, 0.5, CombatCue.TRACTOR_HUM)), loops.keySet());
    }

    @Test
    @DisplayName("emitters of no group hum each on their own")
    void ungroupedHumApart() {
        Map<Key, Hum> loops = TractorLoopController.loopsOf(List.of(
                new Beam(1L, in(0.5, TractorMode.HOLD), 1.0, false),
                new Beam(1L, in(2.5, TractorMode.HOLD), 1.0, false)), (ship, emitter) -> 0);

        assertEquals(Set.of(loop(1L, 0.5, CombatCue.TRACTOR_HUM), loop(1L, 2.5, CombatCue.TRACTOR_HUM)),
                loops.keySet());
    }

    @Test
    @DisplayName("one beam of a group hums alone; the second hum joins when a second beam holds and leaves with it")
    void theSecondHumNeedsASecondBeam() {
        Map<Key, Hum> one = TractorLoopController.loopsOf(List.of(
                new Beam(1L, in(0.5, TractorMode.HOLD), 1.0, false),
                new Beam(1L, in(2.5, TractorMode.HOLD), 1.0, true)), (ship, emitter) -> 1);
        assertEquals(Set.of(loop(1L, 0.5, CombatCue.TRACTOR_HUM)), one.keySet(), "an ending beam is not a second");

        Map<Key, Hum> two = TractorLoopController.loopsOf(List.of(
                new Beam(1L, in(0.5, TractorMode.HOLD), 1.0, false),
                new Beam(1L, in(2.5, TractorMode.HOLD), 0.7, false)), (ship, emitter) -> 1);
        assertEquals(Set.of(loop(1L, 0.5, CombatCue.TRACTOR_HUM), loop(1L, 0.5, CombatCue.TRACTOR_HUM_SECOND)),
                two.keySet());
        assertEquals(0.7, two.get(loop(1L, 0.5, CombatCue.TRACTOR_HUM_SECOND)).level(), 1e-9,
                "the second hum is as loud as the second beam");

        Map<Key, Hum> apart = TractorLoopController.loopsOf(List.of(
                new Beam(1L, in(0.5, TractorMode.HOLD), 1.0, false),
                new Beam(1L, in(2.5, TractorMode.HOLD), 1.0, false)), (ship, emitter) -> 0);
        assertTrue(apart.keySet().stream().noneMatch(key -> key.cue() == CombatCue.TRACTOR_HUM_SECOND),
                "two emitters of no group are two hums, not a group's second");
    }

    @Test
    @DisplayName("a DOCK beam reels her in until she is docked, then only hums")
    void aDockReelsUntilDocked() {
        List<Beam> docking = List.of(new Beam(1L, in(0.5, TractorMode.DOCK), 1.0, false));
        assertEquals(Set.of(loop(1L, 0.5, CombatCue.TRACTOR_HUM), loop(1L, 0.5, CombatCue.TRACTOR_REEL)),
                TractorLoopController.loopsOf(docking, (ship, emitter) -> 1, (source, target) -> false).keySet());
        assertEquals(Set.of(loop(1L, 0.5, CombatCue.TRACTOR_HUM)),
                TractorLoopController.loopsOf(docking, (ship, emitter) -> 1, (source, target) -> source == 1L
                        && target == 22L).keySet());
    }
}
