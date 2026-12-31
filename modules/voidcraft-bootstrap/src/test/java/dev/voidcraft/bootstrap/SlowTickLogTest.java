package dev.voidcraft.bootstrap;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class SlowTickLogTest {

    private long now;
    private final List<String> lines = new ArrayList<>();
    private final SlowTickLog log = new SlowTickLog(50, () -> now, lines::add);

    private void tick(long tickNumber, long startWork, long beforeLevels, long space, long overworld, long after,
            long endWork) {
        log.serverTickStarted();
        now += startWork;
        log.voidcraftStartDone();
        now += beforeLevels;
        log.levelStarted("voidcraft:space");
        now += space;
        log.levelEnded("voidcraft:space");
        log.levelStarted("minecraft:overworld");
        now += overworld;
        log.levelEnded("minecraft:overworld");
        now += after;
        log.voidcraftEndStarted();
        now += endWork;
        log.serverTickEnded(tickNumber, 3L, 41_000_000L);
    }

    @Test
    @DisplayName("a tick of 50 ms or less says nothing")
    void aTickAtTheLimitSaysNothing() {
        tick(1, 1_000_000, 0, 40_000_000, 5_000_000, 2_000_000, 2_000_000);
        assertEquals(List.of(), lines);
    }

    @Test
    @DisplayName("a tick over 50 ms names its number, its whole time and every phase, which add up to it")
    void aSlowTickNamesEveryPhase() {
        tick(77, 1_500_000, 500_000, 48_000_000, 4_000_000, 1_000_000, 2_000_000);
        assertEquals(1, lines.size(), lines::toString);
        String line = lines.get(0);
        assertEquals("slow tick 77: 57.0 ms (cpu 41.0, gc 3) voidcraft-start 1.5, before-levels 0.5, "
                + "voidcraft:space 48.0, minecraft:overworld 4.0, after-levels 1.0, voidcraft-end 2.0", line);
    }

    @Test
    @DisplayName("an autosave in the tick is split into its parts, which still add up to the tick, and what follows "
            + "it is named after-save")
    void anAutosaveIsSplitIntoItsParts() {
        log.serverTickStarted();
        now += 1_000_000;
        log.voidcraftStartDone();
        log.levelStarted("voidcraft:space");
        now += 20_000_000;
        log.levelEnded("voidcraft:space");
        now += 1_000_000;
        log.reached("after-levels");
        now += 3_000_000;
        log.reached("save-players");
        now += 400_000_000;
        log.reached("save-data voidcraft:space");
        now += 200_000_000;
        log.reached("save-chunks voidcraft:space");
        now += 5_000_000;
        log.reached("save-entities voidcraft:space");
        now += 2_000_000;
        log.reached("save-level-dat");
        now += 1_000_000;
        log.voidcraftEndStarted();
        now += 2_000_000;
        log.serverTickEnded(6000, 0L, -1L);
        assertEquals(List.of("slow tick 6000: 635.0 ms (cpu ?, gc 0) voidcraft-start 1.0, before-levels 0.0, "
                + "voidcraft:space 20.0, after-levels 1.0, save-players 3.0, save-data voidcraft:space 400.0, "
                + "save-chunks voidcraft:space 200.0, save-entities voidcraft:space 5.0, save-level-dat 2.0, "
                + "after-save 1.0, voidcraft-end 2.0"), lines);
    }

    @Test
    @DisplayName("a save between ticks (save-all, shutdown) says nothing, and the next tick is named as usual")
    void aSaveBetweenTicksSaysNothing() {
        log.reached("save-players");
        now += 500_000_000;
        log.reached("save-level-dat");
        tick(9, 1_500_000, 500_000, 48_000_000, 4_000_000, 1_000_000, 2_000_000);
        assertEquals(List.of("slow tick 9: 57.0 ms (cpu 41.0, gc 3) voidcraft-start 1.5, before-levels 0.5, "
                + "voidcraft:space 48.0, minecraft:overworld 4.0, after-levels 1.0, voidcraft-end 2.0"), lines);
    }

    @Test
    @DisplayName("a tick whose start was not seen says nothing, and the next one is measured afresh")
    void aTickWhoseStartWasNotSeen() {
        log.serverTickEnded(1, 0L, 0L);
        tick(2, 0, 0, 60_000_000, 0, 0, 0);
        assertEquals(1, lines.size());
        assertTrue(lines.get(0).startsWith("slow tick 2: 60.0 ms"), lines::toString);
    }
}
