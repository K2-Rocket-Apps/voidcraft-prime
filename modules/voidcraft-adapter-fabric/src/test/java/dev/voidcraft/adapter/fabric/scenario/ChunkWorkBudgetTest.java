package dev.voidcraft.adapter.fabric.scenario;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/**
 * Fault 3 of the 2026-12-28 far-ship gallery. Minecraft runs a chunk's main-thread steps only in the server's spare
 * time, and its priority sorter hands the main thread one chunk's step at a time: the next is delivered only after the
 * last has run, by way of a worker thread. A server behind its schedule has no spare time, so a build waiting on a box
 * of chunks forced in the background waited 24.6 s (and in the owner's run more than 600 ticks) for work each step of
 * which took 0.1 ms. The stage gives that work a share of the tick, and within it waits for the next step to arrive
 * rather than giving up at the first empty poll, which is what spent 0.05 ms of a 4 ms share live.
 */
class ChunkWorkBudgetTest {

    private static final long MS = 1_000_000L;

    /**
     * Work whose next task is delivered some time after the last one ran, as the sorter delivers it, on a clock that
     * each task and each pause moves on.
     */
    private static final class Work {
        long now;
        int left;
        final long taskNanos;
        final long hopNanos;
        long nextAt;
        int pauses;

        Work(int tasks, long taskNanos, long hopNanos) {
            this.left = tasks;
            this.taskNanos = taskNanos;
            this.hopNanos = hopNanos;
        }

        boolean run() {
            if (left == 0 || now < nextAt) {
                return false;
            }
            left--;
            now += taskNanos;
            nextAt = now + hopNanos;
            return true;
        }

        void pause(long nanos) {
            pauses++;
            now += nanos;
        }

        ChunkWorkBudget budget(long share) {
            return new ChunkWorkBudget(share, () -> now, this::pause);
        }
    }

    @Test
    void workDeliveredAHopAfterEachTaskIsStillRunWithinTheShare() {
        // As measured live: a step of 0.1 ms, the next delivered 0.4 ms later.
        Work work = new Work(100, MS / 10, 4 * MS / 10);
        int ran = work.budget(4 * MS).spend(7, work::run, () -> work.left == 0);
        assertTrue(ran >= 7, "a 4 ms share holds about eight 0.5 ms round trips, and ran " + ran);
        assertTrue(work.now <= 4 * MS + MS / 10, "and it kept within its share: " + work.now);
    }

    @Test
    void itStopsWaitingOnceWhatItWaitsForHasFinished() {
        Work work = new Work(100, MS / 10, MS / 10);
        int ran = work.budget(4 * MS).spend(7, work::run, () -> work.left <= 97);
        assertEquals(3, ran, "three steps were all it needed");
        assertTrue(work.now < MS, "and it gave the rest of the share back: " + work.now);
    }

    @Test
    void nothingAwaitedCostsNothing() {
        Work work = new Work(0, MS, 0);
        assertEquals(0, work.budget(4 * MS).spend(1, work::run, () -> true));
        assertEquals(0, work.now);
        assertEquals(0, work.pauses);
    }

    @Test
    void waitingForWorkThatNeverComesCostsTheShareOnceATick() {
        Work work = new Work(0, MS, 0);
        ChunkWorkBudget budget = work.budget(4 * MS);
        assertEquals(0, budget.spend(1, work::run, () -> false));
        long afterFirst = work.now;
        assertTrue(afterFirst >= 4 * MS && afterFirst < 5 * MS, "it waited out its share: " + afterFirst);
        assertEquals(0, budget.spend(1, work::run, () -> false));
        assertEquals(afterFirst, work.now, "a second caller in the same tick has nothing left to wait with");
        assertEquals(0, budget.spend(2, work::run, () -> false));
        assertTrue(work.now >= afterFirst + 4 * MS, "the next tick has its whole share again");
    }

    @Test
    void everyCallerInOneTickSharesIt() {
        Work work = new Work(100, MS, 0);
        ChunkWorkBudget budget = work.budget(4 * MS);
        assertEquals(3, budget.spend(7, work::run, () -> work.left <= 97), "one caller is done at three");
        assertEquals(1, budget.spend(7, work::run, () -> false), "the next has the millisecond left");
        assertEquals(0, budget.spend(7, work::run, () -> false), "and a third nothing");
        assertEquals(4, budget.spend(8, work::run, () -> false), "the next tick has its whole share again");
    }

    @Test
    void aShareMustBePositive() {
        assertThrows(IllegalArgumentException.class, () -> new ChunkWorkBudget(0, () -> 0, nanos -> { }));
    }
}
