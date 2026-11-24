package dev.voidcraft.bootstrap.drone;

import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class DroneBayTimingTest {

    @Test
    void sixShaftsProduceOneShipSampleAndOneActiveCountPerBay() {
        var timing = new DroneBayTiming();
        for (int tick = 0; tick < 100; tick++) {
            for (int bay = 1; bay <= 6; bay++) {
                timing.record(tick, bay, true, 1000);
                timing.record(tick, bay, true, 500);
            }
        }
        timing.record(100, 1, false, 0);
        assertTrue(timing.report().contains("ticks=100 window=1200 peakActive=6 p50Us=9.00 p95Us=9.00 p99Us=9.00"));
        for (int tick = 101; tick < 1400; tick++) {
            timing.record(tick, 1, false, 1000);
        }
        assertTrue(timing.report().contains("ticks=1200 window=1200 peakActive=0 p50Us=1.00"));
    }
}
