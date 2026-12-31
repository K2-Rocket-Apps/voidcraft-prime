package dev.voidcraft.adapter.fabric.client.bridge;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import dev.voidcraft.model.sensor.PowerNetworkReading;
import java.util.List;
import org.junit.jupiter.api.Test;

class TacticalNetworkTraceTest {
    private final TacticalNetworkTrace trace = new TacticalNetworkTrace();
    private final PowerNetworkReading first = new PowerNetworkReading(1, 5, 2);
    private final PowerNetworkReading second = new PowerNetworkReading(3, 5, 8);
    private final List<PowerNetworkReading> both = List.of(first, second);

    @Test
    void priorityFinishesOnceIn380msThenTheFirstResumes() {
        trace.step(1, both, 0, false);
        trace.step(1, both, 100, false);
        trace.prefer(second);
        for (int t = 200; t <= 400; t += 100) {
            assertNull(trace.step(1, both, t, false));
        }
        assertEquals(second, trace.step(1, both, 480, false));
        assertEquals(100. / 620, trace.progress(first), .0001);
        assertEquals(480, trace.foundAt(second));
        for (int t = 580; t <= 980; t += 100) {
            assertNull(trace.step(1, both, t, false));
        }
        trace.step(1, both, 1001, false);
        assertEquals(1, trace.progress(first));
    }

    @Test
    void aDifferentObserverReturnOrNewPartitionCancelsAnEarlyPick() {
        trace.step(1, both, 0, false);
        trace.prefer(second);
        assertNull(trace.step(2, both, 1, true));
        assertEquals(1, trace.progress(first));
        trace.step(3, both, 2, false);
        trace.prefer(second);
        assertNull(trace.step(3, List.of(first), 3, true));
        assertEquals(0, trace.progress(second));
        assertNull(trace.step(3, both, 4, true));
    }
}
