package dev.voidcraft.bootstrap.transporter;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/** The live transporter tick measure (plan section 20.1): one sum a tick, a bounded window, honest percentiles. */
class TransporterTickTimerTest {

    @Test
    void sumsEachTicksCallsAndReportsPercentilesOverTheWindow() {
        TransporterTickTimer timer = new TransporterTickTimer();
        assertEquals("transporter tick: no ticks measured yet", timer.line());
        // 100 ticks: 99 of them 0.1 ms in two calls, one of 3 ms.
        for (int tick = 0; tick < 100; tick++) {
            timer.add(60_000L);
            timer.add(40_000L);
            if (tick == 50) {
                timer.add(2_900_000L);
            }
            timer.endTick();
        }
        String line = timer.line();
        assertTrue(line.contains("window=100 ticks"), line);
        assertTrue(line.contains("p50=0.1000"), line);
        assertTrue(line.contains("p95=0.1000"), line);
        assertTrue(line.contains("max=3.0000"), line);
        assertTrue(line.contains("over2ms=1 of 100"), line);
    }

    @Test
    void keepsOnlyTheLastMinuteAndStartsCleanOnReset() {
        TransporterTickTimer timer = new TransporterTickTimer();
        for (int tick = 0; tick < 100; tick++) {
            timer.add(5_000_000L);
            timer.endTick();
        }
        for (int tick = 0; tick < TransporterTickTimer.WINDOW; tick++) {
            timer.add(1_000_000L);
            timer.endTick();
        }
        String line = timer.line();
        assertTrue(line.contains("window=1200 ticks"), line);
        assertTrue(line.contains("max=1.0000"), "the 5 ms ticks have left the window: " + line);
        timer.reset();
        assertEquals("transporter tick: no ticks measured yet", timer.line());
        timer.add(-7L);
        timer.endTick();
        assertTrue(timer.line().contains("max=0.0000"), "a negative reading counts as nothing: " + timer.line());
    }
}
