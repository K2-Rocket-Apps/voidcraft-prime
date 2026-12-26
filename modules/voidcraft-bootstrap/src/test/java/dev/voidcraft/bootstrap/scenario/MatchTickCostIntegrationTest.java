package dev.voidcraft.bootstrap.scenario;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.bootstrap.match.MatchState;
import dev.voidcraft.bootstrap.match.ServerTickCost;
import java.util.List;
import java.util.OptionalInt;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Issue #473: a long server tick round a match says which tick it was, what the match was doing, and whether the server
 * thread was working, collecting garbage or waiting. The ticks from a reset to the next match count too: the chunks of
 * the deleted ships unload in them, and nothing measured them.
 */
class MatchTickCostIntegrationTest {

    private static final ServerTickCost QUICK = cost(10, 5, 0);

    private final MatchRuntimeIntegrationTest.Rig rig = new MatchRuntimeIntegrationTest.Rig();

    @Test
    @DisplayName("staging names its worst tick, and the worst that assembled a plate, with what each was spent on")
    void stagingNamesItsWorstTicks() {
        rig.start(OptionalInt.empty());
        long own = 0;
        long assembly = 0;
        while (rig.runtime.state() == MatchState.STAGING) {
            rig.harness.step(null);
            List<String> entered = rig.runtime.run().orElseThrow().enteredLastTick();
            if (assembly == 0 && entered.contains("endeavour-a1-assemble")) {
                assembly = now();
                rig.runtime.recordWholeTick(cost(700, 650, 20));
            } else if (assembly != 0 && own == 0 && !entered.isEmpty()) {
                assertEquals(List.of("slot-a1-endeavour-turn"), entered, "the next step after the assembly");
                own = now();
                rig.runtime.recordWholeTick(cost(900, 300, 250));
            } else {
                rig.runtime.recordWholeTick(QUICK);
            }
        }

        String line = statusLine("match 1 staging whole server tick: ");
        assertTrue(line.contains(" max=900.000ms; without a plate assembly max=900.000ms at tick " + own
                + " entering slot-a1-endeavour-turn (server thread 300.000ms, garbage collection 250ms); with one"
                + " max=700.000ms at tick " + assembly + " entering "), line);
        assertTrue(line.endsWith("endeavour-a1-assemble (server thread 650.000ms, garbage collection 20ms)"), line);
    }

    @Test
    @DisplayName("every tick from a reset to the tick the next match starts in is counted, and the worst is named")
    void theTicksAfterAResetAreCounted() {
        long slow = resetThenIdle(100, 1_200);
        rig.start(OptionalInt.empty());
        rig.runtime.recordWholeTick(cost(40, 30, 0));

        int ticks = resetTicks + 101;
        assertEquals("match 1 after its reset whole server tick: n=" + ticks + " max=1200.000ms at tick " + slow
                + " in IDLE (server thread 1000.000ms, garbage collection 60ms)",
                statusLine("match 1 after its reset "));
        rig.runtime.recordWholeTick(cost(5_000, 1, 1));
        assertTrue(statusLine("match 1 after its reset ").contains("n=" + ticks + " max=1200"),
                "the next match's ticks are its own");
    }

    @Test
    @DisplayName("the ticks after the last match are counted until the server stops")
    void theTicksAfterTheLastMatchAreCountedToo() {
        long slow = resetThenIdle(200, 1_100);
        rig.runtime.shutdown();

        assertEquals("match 1 after its reset whole server tick: n=" + (resetTicks + 200) + " max=1100.000ms at tick "
                + slow + " in IDLE (server thread 1000.000ms, garbage collection 60ms)",
                statusLine("match 1 after its reset "));
    }

    @Test
    @DisplayName("with no match after it, the ticks after a reset are counted for thirty seconds")
    void theCountEndsByItself() {
        long slow = resetThenIdle(700, 1_100);

        assertEquals("match 1 after its reset whole server tick: n=600 max=1100.000ms at tick " + slow
                + " in IDLE (server thread 1000.000ms, garbage collection 60ms)",
                statusLine("match 1 after its reset "));
    }

    private int resetTicks;

    /** Runs a match to its reset and on into idle ticks, the hundredth of them slow, and answers which tick it was. */
    private long resetThenIdle(int idleTicks, int slowMillis) {
        rig.start(OptionalInt.of(10));
        while (rig.runtime.state() != MatchState.RESETTING) {
            rig.harness.step(null);
            rig.runtime.recordWholeTick(rig.runtime.state() == MatchState.RESETTING ? QUICK : cost(9_000, 1, 1));
        }
        resetTicks = 1;
        while (rig.runtime.state() == MatchState.RESETTING) {
            rig.harness.step(null);
            rig.runtime.recordWholeTick(QUICK);
            resetTicks++;
        }
        long slow = 0;
        for (int tick = 1; tick <= idleTicks; tick++) {
            rig.harness.step(null);
            if (tick == 100) {
                slow = now();
            }
            rig.runtime.recordWholeTick(tick == 100 ? cost(slowMillis, 1_000, 60) : QUICK);
        }
        return slow;
    }

    private long now() {
        return rig.harness.systems.now().tick();
    }

    private String statusLine(String start) {
        return rig.runtime.status().stream().filter(line -> line.startsWith(start)).findFirst()
                .orElseThrow(() -> new AssertionError("no line starts \"" + start + "\" in " + rig.runtime.status()));
    }

    private static ServerTickCost cost(int wallMillis, int cpuMillis, int gcMillis) {
        return new ServerTickCost(wallMillis * 1_000_000L, cpuMillis * 1_000_000L, gcMillis);
    }
}
