package dev.voidcraft.adapter.fabric.bridge;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.OptionalInt;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * A console's alert light is a block state, and each write re-meshes its chunk section for every client
 * that can see it (Issue #279): it is written on a real, lasting change and on nothing else.
 */
class ConsoleAlertLightTest {

    private static final OptionalInt NONE = OptionalInt.empty();

    @Test
    @DisplayName("a steady level is written once, however many ticks it is read")
    void aSteadyLevelIsWrittenOnce() {
        ConsoleAlertLight light = new ConsoleAlertLight();
        int writes = 0;
        for (long tick = 0; tick < 2_000; tick++) {
            writes += light.observe(OptionalInt.of(1), tick).isPresent() ? 1 : 0;
        }
        assertEquals(1, writes);
    }

    @Test
    @DisplayName("a change of level is written the tick it is read")
    void aChangeIsWrittenAtOnce() {
        ConsoleAlertLight light = new ConsoleAlertLight();
        light.observe(OptionalInt.of(0), 0);
        assertEquals(OptionalInt.of(3), light.observe(OptionalInt.of(3), 1));
        assertEquals(OptionalInt.of(0), light.observe(OptionalInt.of(0), 2));
    }

    @Test
    @DisplayName("a tick with nothing readable leaves the light as it was: no write off and none back on")
    void aMomentaryLossWritesNothing() {
        ConsoleAlertLight light = new ConsoleAlertLight();
        light.observe(OptionalInt.of(2), 0);
        int writes = 0;
        for (long tick = 1; tick < 1_000; tick++) {
            // Unreadable for a tick in every twenty: a binding or status that came back empty.
            OptionalInt level = tick % 20 == 0 ? NONE : OptionalInt.of(2);
            writes += light.observe(level, tick).isPresent() ? 1 : 0;
        }
        assertEquals(0, writes);
    }

    @Test
    @DisplayName("a console that has had nothing to read for a while goes dark, once")
    void aLastingLossGoesDarkOnce() {
        ConsoleAlertLight light = new ConsoleAlertLight();
        light.observe(OptionalInt.of(2), 0);
        for (long tick = 1; tick < ConsoleAlertLight.DARK_AFTER_TICKS + 1; tick++) {
            assertEquals(NONE, light.observe(NONE, tick), "still lit at " + tick);
        }
        assertEquals(OptionalInt.of(0), light.observe(NONE, ConsoleAlertLight.DARK_AFTER_TICKS + 1));
        assertEquals(NONE, light.observe(NONE, ConsoleAlertLight.DARK_AFTER_TICKS + 2), "and stays dark");
        assertEquals(OptionalInt.of(2), light.observe(OptionalInt.of(2), ConsoleAlertLight.DARK_AFTER_TICKS + 3),
                "lit again the moment it can read her");
    }

    @Test
    @DisplayName("a level out of the block state's range is clamped into it")
    void aLevelIsClamped() {
        ConsoleAlertLight light = new ConsoleAlertLight();
        assertEquals(OptionalInt.of(3), light.observe(OptionalInt.of(7), 0));
        assertEquals(NONE, light.observe(OptionalInt.of(9), 1));
    }
}
