package dev.voidcraft.client.audio;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.client.audio.TractorLoopController.Command;
import dev.voidcraft.client.audio.TractorLoopController.Hum;
import dev.voidcraft.client.audio.TractorLoopController.Key;
import dev.voidcraft.client.audio.TractorLoopController.Kind;
import dev.voidcraft.client.bridge.AccessibilityConfig;
import dev.voidcraft.client.tractor.TractorBeamEffects.Beam;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.tractor.TractorBeamPhase;
import dev.voidcraft.model.tractor.TractorBeamSample;
import dev.voidcraft.model.tractor.TractorMode;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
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
}
