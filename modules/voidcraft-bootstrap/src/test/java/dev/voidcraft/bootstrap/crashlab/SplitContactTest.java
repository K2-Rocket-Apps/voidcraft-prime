package dev.voidcraft.bootstrap.crashlab;

import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.engine.lab.Approach;
import dev.voidcraft.engine.lab.CrashLab;
import org.junit.jupiter.api.Test;

/** On breaking off, a piece takes the hooks of its own faces with it, even before their next pull. */
class SplitContactTest {

    @Test
    void aPieceStillHeldOnTheStepItBreaksOffKeepsTheSharedTurn() {
        var scene = Approach.seeded(Crashes.ship("halcyon"), Crashes.ship("shuttle"), 60, 98, Crashes.TODAY);
        var report = CrashLab.run(scene).report();
        assertTrue(report.meeting().centresApart() > 3, report::text);
        assertTrue(report.meeting().separationSpeed() <= 3, report::text);
        assertTrue(report.faults().isEmpty(), report::text);
    }
}
