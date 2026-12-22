package dev.voidcraft.adapter.fabric.scenario;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.OptionalLong;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Issue #473: a scenario asks how long the last server tick took while the next one runs. The server counts a tick as
 * it starts and writes its time, into a ring of a hundred, as it ends, so the slot of the tick now running still holds
 * the time of the tick a hundred before it.
 */
class LastServerTickTest {

    private final long[] times = new long[100];
    private int tickCount;

    @Test
    @DisplayName("while a tick runs, the last one is the tick before it, not the one a hundred before")
    void theTickBeforeTheOneNowRunning() {
        run(150);
        for (int tick = 151; tick <= 260; tick++) {
            tickCount++;
            assertEquals(OptionalLong.of(1_000L + tick - 1), asked(), "during tick " + tick);
            times[tickCount % 100] = 1_000L + tick;
        }
    }

    @Test
    @DisplayName("during the first tick there is no last one")
    void theFirstTickHasNoneBeforeIt() {
        tickCount++;
        assertEquals(OptionalLong.empty(), asked());
    }

    /** Runs whole ticks as the server does, the nth of them taking 1,000 + n nanoseconds. */
    private void run(int ticks) {
        for (int i = 0; i < ticks; i++) {
            tickCount++;
            times[tickCount % 100] = 1_000L + tickCount;
        }
    }

    private OptionalLong asked() {
        return FabricScenarioStage.lastCompletedTickNanos(times, tickCount);
    }
}
