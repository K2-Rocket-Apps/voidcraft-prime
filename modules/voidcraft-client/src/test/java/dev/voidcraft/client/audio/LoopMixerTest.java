package dev.voidcraft.client.audio;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.client.bridge.AccessibilityConfig;
import dev.voidcraft.model.audio.CombatCue;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class LoopMixerTest {

    private static final AccessibilityConfig FULL = AccessibilityConfig.defaults();

    private static LoopMixer.Source hum(double level) {
        return new LoopMixer.Source(CombatCue.REACTOR_HUM, level, 1.0f);
    }

    private static Map<String, LoopMixer.Source> wanted(Object... keysAndLevels) {
        Map<String, LoopMixer.Source> map = new LinkedHashMap<>();
        for (int i = 0; i < keysAndLevels.length; i += 2) {
            map.put((String) keysAndLevels[i], hum((Double) keysAndLevels[i + 1]));
        }
        return map;
    }

    private static float volumeOf(List<LoopMixer.Command<String>> commands, String key) {
        return commands.stream().filter(command -> command.key().equals(key)).findFirst().orElseThrow().volume();
    }

    @Test
    @DisplayName("a loop fades in by a bounded step a tick and never starts at full volume")
    void aLoopFadesIn() {
        LoopMixer<String> mixer = new LoopMixer<>(4, 0.1);
        List<LoopMixer.Command<String>> first = mixer.update(wanted("a", 1.0), FULL);
        assertEquals(LoopMixer.Kind.START, first.get(0).kind());
        assertEquals(0.1f, first.get(0).volume(), 1.0e-6);
        float previous = first.get(0).volume();
        for (int i = 0; i < 20; i++) {
            float now = volumeOf(mixer.update(wanted("a", 1.0), FULL), "a");
            assertTrue(now - previous <= 0.1f + 1.0e-6, "a step of " + (now - previous));
            previous = now;
        }
        assertEquals(1.0f, previous, 1.0e-6);
    }

    @Test
    @DisplayName("a source that stops asking winds down and is stopped only after a tick of silence")
    void aLoopWindsDownBeforeItStops() {
        LoopMixer<String> mixer = new LoopMixer<>(4, 0.5);
        mixer.update(wanted("a", 1.0), FULL);
        mixer.update(wanted("a", 1.0), FULL);
        List<LoopMixer.Command<String>> falling = mixer.update(Map.of(), FULL);
        assertEquals(LoopMixer.Kind.SUSTAIN, falling.get(0).kind());
        assertEquals(0.5f, falling.get(0).volume(), 1.0e-6);
        assertEquals(LoopMixer.Kind.SUSTAIN, mixer.update(Map.of(), FULL).get(0).kind(), "silent, but not yet cut");
        assertEquals(LoopMixer.Kind.STOP, mixer.update(Map.of(), FULL).get(0).kind());
        assertEquals(0, mixer.sounding());
        assertTrue(mixer.update(Map.of(), FULL).isEmpty());
    }

    @Test
    @DisplayName("no more loops start than the cap, the nearest first, however many sources ask")
    void theCapHoldsAndTheNearestWin() {
        LoopMixer<String> mixer = new LoopMixer<>(2, 0.2);
        Map<String, LoopMixer.Source> many = wanted("near", 1.0, "middle", 1.0, "far", 1.0, "farther", 1.0);
        for (int i = 0; i < 50; i++) {
            List<LoopMixer.Command<String>> commands = mixer.update(many, FULL);
            assertTrue(mixer.sounding() <= 2);
            assertTrue(commands.stream().noneMatch(command -> command.key().startsWith("far")));
        }
        assertEquals(2, mixer.sounding());
    }

    @Test
    @DisplayName("a slot freed by a loop that wound down goes to a source that was waiting")
    void aFreedSlotIsReused() {
        LoopMixer<String> mixer = new LoopMixer<>(1, 1.0);
        mixer.update(wanted("first", 1.0, "second", 1.0), FULL);
        for (int i = 0; i < 3; i++) {
            mixer.update(wanted("second", 1.0), FULL);
        }
        List<LoopMixer.Command<String>> commands = mixer.update(wanted("second", 1.0), FULL);
        assertEquals("second", commands.get(commands.size() - 1).key());
        assertEquals(1, mixer.sounding());
    }

    @Test
    @DisplayName("a source ahead in the order displaces a loop that is no longer among the first, and only then")
    void aPreferredSourceDisplacesAnIncumbent() {
        LoopMixer<String> mixer = new LoopMixer<>(2, 0.5);
        for (int i = 0; i < 4; i++) {
            mixer.update(wanted("console-a", 0.4, "console-b", 0.4), FULL);
        }
        // The viewer walks up to a reactor: it is now first, and both slots are held by consoles.
        Map<String, LoopMixer.Source> now = wanted("reactor", 1.0, "console-a", 0.4, "console-b", 0.4);
        boolean started = false;
        for (int i = 0; i < 6 && !started; i++) {
            started = mixer.update(now, FULL).stream().anyMatch(
                    command -> command.kind() == LoopMixer.Kind.START && command.key().equals("reactor"));
            assertTrue(mixer.sounding() <= 2);
        }
        assertTrue(started, "the reactor got a slot");
        List<LoopMixer.Command<String>> settled = mixer.update(now, FULL);
        assertTrue(settled.stream().anyMatch(command -> command.key().equals("console-a")), "the nearer console stays");
        assertTrue(settled.stream().noneMatch(command -> command.key().equals("console-b")));
        assertEquals(2, mixer.sounding());
        // With no one waiting, an incumbent outside the first two is left alone.
        LoopMixer<String> calm = new LoopMixer<>(2, 0.5);
        calm.update(wanted("x", 1.0), FULL);
        assertEquals(1, calm.update(wanted("x", 1.0), FULL).size());
    }

    @Test
    @DisplayName("a muted viewer starts no loop, and loops already sounding wind down")
    void aMutedViewerHearsNothing() {
        AccessibilityConfig muted = new AccessibilityConfig(false, false, false, 0.0, false, true);
        LoopMixer<String> mixer = new LoopMixer<>(4, 1.0);
        assertTrue(mixer.update(wanted("a", 1.0), muted).isEmpty());
        mixer.update(wanted("a", 1.0), FULL);
        assertEquals(0.0f, mixer.update(wanted("a", 1.0), muted).get(0).volume(), 1.0e-6);
        assertEquals(LoopMixer.Kind.STOP, mixer.update(wanted("a", 1.0), muted).get(0).kind());
    }

    @Test
    @DisplayName("the viewer's volume scales every loop, and stopAll ends them all at once")
    void volumeScalesAndStopAllStops() {
        AccessibilityConfig half = new AccessibilityConfig(false, false, false, 0.5, false, true);
        LoopMixer<String> mixer = new LoopMixer<>(4, 1.0);
        assertEquals(0.5f, mixer.update(wanted("a", 1.0), half).get(0).volume(), 1.0e-6);
        mixer.update(wanted("a", 1.0, "b", 0.4), half);
        List<LoopMixer.Command<String>> stops = mixer.stopAll();
        assertEquals(2, stops.size());
        assertTrue(stops.stream().allMatch(command -> command.kind() == LoopMixer.Kind.STOP));
        assertEquals(0, mixer.sounding());
    }

    @Test
    @DisplayName("a source must be a loop with a level and pitch in range")
    void aSourceIsValidated() {
        assertThrows(IllegalArgumentException.class, () -> new LoopMixer.Source(CombatCue.EXPLOSION, 1.0, 1.0f));
        assertThrows(IllegalArgumentException.class, () -> new LoopMixer.Source(CombatCue.REACTOR_HUM, 1.5, 1.0f));
        assertThrows(IllegalArgumentException.class, () -> new LoopMixer.Source(CombatCue.REACTOR_HUM, 0.5, 0.1f));
        assertThrows(IllegalArgumentException.class, () -> new LoopMixer<String>(0, 0.1));
    }
}
