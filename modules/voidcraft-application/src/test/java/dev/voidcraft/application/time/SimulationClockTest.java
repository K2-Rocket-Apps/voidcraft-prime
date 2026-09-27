package dev.voidcraft.application.time;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** ADR-0059's developer timescale: the accumulator and the Voidcraft tick it stamps. */
class SimulationClockTest {

    @Test
    @DisplayName("a new clock is 1.0x: every server tick is a step and the Voidcraft tick is the server tick")
    void defaultIsNormalAndTheIdentity() {
        SimulationClock clock = new SimulationClock();
        assertEquals(SimulationTimescale.NORMAL, clock.scale());
        for (long serverTick = 1; serverTick <= 10_000; serverTick++) {
            assertTrue(clock.advance(), "tick " + serverTick);
            assertTrue(clock.steppedThisTick());
            assertEquals(serverTick, clock.simulationTick(serverTick));
        }
        assertEquals(10_000, clock.steps());
        assertEquals(0, clock.skipped());
    }

    @Test
    @DisplayName("0.5 steps on every second server tick, starting with the second")
    void half() {
        SimulationClock clock = new SimulationClock();
        clock.set(SimulationTimescale.parse("0.5"));
        assertEquals(List.of(false, true, false, true, false, true, false, true), pattern(clock, 8));
    }

    @Test
    @DisplayName("0.25 steps on every fourth server tick, and nothing moves in between")
    void quarter() {
        SimulationClock clock = new SimulationClock();
        clock.set(SimulationTimescale.parse("0.25"));
        long serverTick = 100;
        long lastStamp = clock.simulationTick(serverTick);
        for (int i = 1; i <= 400; i++) {
            serverTick++;
            boolean stepped = clock.advance();
            long stamp = clock.simulationTick(serverTick);
            assertEquals(i % 4 == 0, stepped, "server tick " + i);
            // Not enough simulated time accumulated: the Voidcraft tick does not move at all.
            assertEquals(stepped ? lastStamp + 1 : lastStamp, stamp, "server tick " + i);
            lastStamp = stamp;
        }
        assertEquals(100, clock.steps());
        assertEquals(300, clock.skipped());
    }

    @Test
    @DisplayName("0.1 over a million server ticks is exactly a hundred thousand steps: no drift")
    void tenthOverALongRun() {
        SimulationClock clock = new SimulationClock();
        clock.set(SimulationTimescale.parse("0.1"));
        long steps = 0;
        for (int i = 1; i <= 1_000_000; i++) {
            if (clock.advance()) {
                steps++;
                assertEquals(0, i % 10, "a step only ever lands on a tenth tick");
            }
        }
        assertEquals(100_000, steps);
        assertEquals(steps, clock.steps());
        assertEquals(900_000, clock.skipped());
    }

    @Test
    @DisplayName("a scale that does not divide a thousand still steps exactly floor(n * scale) times")
    void irregularScale() {
        SimulationClock clock = new SimulationClock();
        clock.set(SimulationTimescale.parse("0.333"));
        for (int i = 1; i <= 3_000; i++) {
            clock.advance();
            assertEquals((long) i * 333 / 1000, clock.steps(), "after " + i + " server ticks");
        }
    }

    @Test
    @DisplayName("changing the scale mid-run keeps the carried fraction: nothing is lost or repeated")
    void runtimeChangesKeepTheCarriedFraction() {
        SimulationClock clock = new SimulationClock();
        clock.set(SimulationTimescale.parse("0.25"));
        assertFalse(clock.advance());
        assertFalse(clock.advance()); // carried 500
        assertEquals(SimulationTimescale.parse("0.25"), clock.set(SimulationTimescale.NORMAL));
        assertTrue(clock.advance()); // 1500 -> step, carried 500
        clock.set(SimulationTimescale.parse("0.5"));
        assertTrue(clock.advance()); // 1000 -> step, carried 0
        assertFalse(clock.advance()); // 500
        assertTrue(clock.advance()); // 1000
        assertEquals(clock.serverTicks(), clock.steps() + clock.skipped(),
                "every server tick is exactly one of a step or a skip");
    }

    @Test
    @DisplayName("the Voidcraft tick never goes backwards and never jumps when 1.0 is restored")
    void simulationTickIsMonotonicAcrossChanges() {
        SimulationClock clock = new SimulationClock();
        long serverTick = 0;
        long last = 0;
        String[] schedule = {"1", "0.25", "0.1", "1", "0.5", "1"};
        for (String scale : schedule) {
            clock.set(SimulationTimescale.parse(scale));
            for (int i = 0; i < 97; i++) {
                serverTick++;
                boolean stepped = clock.advance();
                long stamp = clock.simulationTick(serverTick);
                assertEquals(stepped ? last + 1 : last, stamp, "at " + scale + "x, server tick " + serverTick);
                last = stamp;
            }
        }
        assertEquals(clock.steps(), last, "the Voidcraft tick counts exactly the steps taken");
    }

    @Test
    @DisplayName("reset returns to 1.0x and the production rate from the next server tick")
    void resetRestoresNormal() {
        SimulationClock clock = new SimulationClock();
        clock.set(SimulationTimescale.parse("0.1"));
        for (int i = 0; i < 7; i++) {
            clock.advance();
        }
        clock.set(SimulationTimescale.NORMAL);
        for (int i = 0; i < 50; i++) {
            assertTrue(clock.advance());
        }
    }

    @Test
    @DisplayName("parsing accepts 0.1 to 1.0 in thousandths and refuses everything else with a reason")
    void parsing() {
        assertEquals(1000, SimulationTimescale.parse("1").thousandths());
        assertEquals(1000, SimulationTimescale.parse("1.0").thousandths());
        assertEquals(500, SimulationTimescale.parse("0.5").thousandths());
        assertEquals(250, SimulationTimescale.parse(".25").thousandths());
        assertEquals(100, SimulationTimescale.parse("0.1").thousandths());
        assertEquals(125, SimulationTimescale.parse("0.125").thousandths());
        assertEquals(100, SimulationTimescale.parse("0.1000").thousandths());
        assertEquals("0.25x", SimulationTimescale.parse("0.25").toString());
        assertEquals("1.0x", SimulationTimescale.NORMAL.toString());
        assertEquals("0.1x", SimulationTimescale.parse("0.10").toString());

        assertRefused("0.05", "below 0.1");
        assertRefused("0", "below 0.1");
        assertRefused("-1", "below 0.1");
        assertRefused("1.5", "above 1.0");
        assertRefused("4", "above 1.0");
        assertRefused("0.1234", "three decimal places");
        assertRefused("fast", "not a number");
        assertRefused("NaN", "not a number");
        assertRefused("", "expected a timescale");
        assertThrows(IllegalArgumentException.class, () -> new SimulationTimescale(99));
        assertThrows(IllegalArgumentException.class, () -> new SimulationTimescale(1001));
    }

    private static void assertRefused(String text, String reason) {
        IllegalArgumentException refused =
                assertThrows(IllegalArgumentException.class, () -> SimulationTimescale.parse(text));
        assertTrue(refused.getMessage().contains(reason), text + ": " + refused.getMessage());
    }

    private static List<Boolean> pattern(SimulationClock clock, int ticks) {
        List<Boolean> out = new ArrayList<>();
        for (int i = 0; i < ticks; i++) {
            out.add(clock.advance());
        }
        return out;
    }
}
