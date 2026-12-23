package dev.voidcraft.adapter.vs;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayDeque;
import net.minecraft.world.level.ChunkPos;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Issue #473: on a slow server the last match's ships are let go of all through the next match, the engine's queue of
 * chunks to save fills up in ticks that have no time for it, and what the next reset gives back at once was then saved
 * in one tick of 1,573 ms. This holds {@link ChunkUnloadPace} to a few saves a tick, and to saving everything in the
 * end.
 */
class ChunkUnloadPaceTest {

    /** At the 0.4 to 1 ms a chunk takes to save, this many are 13 to 32 ms. */
    static final int MOST_SAVED_IN_A_LATE_TICK = 32;

    /** How long a match lasts from its first ship to its reset, in the run that stalled. */
    private static final int MATCH_TICKS = 740;

    /** What a reset gives back in one tick: the arena's chunks and those round each ship, one and two ships a side. */
    private static final int ONE_A_SIDE = 1_350;
    private static final int TWO_A_SIDE = 1_837;

    private final Unloads unloads = new Unloads();
    private int worst;

    @Test
    @DisplayName("every tick of a whole match is late, then a reset drops 1,350 more chunks: no tick saves many")
    void aWholeMatchOfLateTicksAndThenAReset() {
        aWholeMatchOfLateTicksAndThenAReset(2, ONE_A_SIDE);
    }

    @Test
    @DisplayName("the same with two ships a side, whose reset drops 1,837")
    void aWholeMatchOfLateTicksAndThenAResetWithTwoShipsASide() {
        aWholeMatchOfLateTicksAndThenAReset(4, TWO_A_SIDE);
    }

    private void aWholeMatchOfLateTicksAndThenAReset(int ships, int givenBack) {
        ShipBlockResidencyTest.Engine engine = new ShipBlockResidencyTest.Engine();
        ShipBlockResidency<String> residency = new ShipBlockResidency<>(engine);
        for (int tick = 0; tick < 60; tick++) {
            for (int ship = 0; ship < ships; ship++) {
                residency.keep("space", new ChunkPos(ship * 1_000, 0), 2);
            }
            residency.settle(true);
            engine.endTick(true);
        }
        int all = engine.held().size() + givenBack;
        for (int tick = 0; tick < ShipBlockResidency.GRACE_TICKS + MATCH_TICKS; tick++) {
            residency.settle(false);
            engine.endTick(false);
            late(engine.lost);
        }
        late(givenBack);
        for (int tick = 0; tick < 600; tick++) {
            residency.settle(false);
            engine.endTick(false);
            late(engine.lost);
        }
        assertTrue(worst <= MOST_SAVED_IN_A_LATE_TICK, "chunks saved in one late tick: " + worst);

        for (int tick = 0; tick < 600; tick++) {
            residency.settle(true);
            engine.endTick(true);
            unloads.tick(engine.lost, 45);
        }
        assertEquals(all, unloads.saved, "every chunk is saved once");
    }

    @Test
    @DisplayName("chunks wanted back before they were saved: the engine counts their saves too, so the pace does")
    void chunksWantedBackStillTakeUpRoom() {
        late(1_300);
        for (int tick = 0; tick < 6; tick++) {
            late(0);
        }
        unloads.wantedBack(300);
        late(ONE_A_SIDE);
        for (int tick = 0; tick < 20; tick++) {
            late(0);
        }
        assertTrue(worst <= MOST_SAVED_IN_A_LATE_TICK, "chunks saved in one late tick: " + worst);
    }

    @Test
    @DisplayName("2,000 chunks still being made and finished ones behind them, on a server that is always late: the"
            + " finished ones are saved as if they were alone")
    void chunksStillBeingMadeDoNotStopTheOthers() {
        Unloads alone = new Unloads();
        unloads.beingMade(2_000);
        for (int tick = 0; tick < 1_000; tick++) {
            late(tick == 0 ? 10_000 : 0);
            alone.tick(tick == 0 ? 10_000 : 0, 0);
            assertEquals(alone.saved, unloads.saved, "saved by late tick " + tick);
        }
        assertTrue(worst <= 50, "chunks saved in one late tick: " + worst);
    }

    @Test
    @DisplayName("a server that is always behind saves what waits in the end, and faster the more there is")
    void anOverloadedServerStillSaves() {
        late(10_000);
        int most = unloads.saved;
        for (int tick = 0; tick < 200; tick++) {
            late(0);
        }
        assertTrue(unloads.saved >= 5_000, "saved in ten seconds of late ticks, of 10,000: " + unloads.saved);
        assertTrue(most <= 100, "saved in the first of them: " + most);
        int ticks = 0;
        while (unloads.saved < 10_000) {
            late(0);
            assertTrue(++ticks < 3_000, "all of them are saved in the end");
        }
    }

    @Test
    @DisplayName("a tick with time to spare saves as many as it has time for, and never has to save more")
    void aTickWithTimeToSpareIsAsItWas() {
        unloads.tick(5_000, 45);
        assertTrue(unloads.saved <= 45, "saved in the first tick: " + unloads.saved);
        for (int tick = 0; tick < 200; tick++) {
            unloads.tick(0, 45);
        }
        assertEquals(5_000, unloads.saved);
    }

    private void late(int lost) {
        int before = unloads.saved;
        unloads.tick(lost, 0);
        worst = Math.max(worst, unloads.saved - before);
    }

    /** The game's rule for a tick, {@code ChunkMap.processUnloads}, with {@link ChunkUnloadPace} asked where it is. */
    static final class Unloads {
        /** Chunks nobody holds that are not queued yet; the game's own set of them has the same name. */
        private int toDrop;
        /** The queue of saves, each true while its chunk still waits for it. Oldest first. */
        private final ArrayDeque<Boolean> saves = new ArrayDeque<>();
        /** Chunks that wait for their save; {@code pendingUnloads}. One that is wanted back leaves its save behind. */
        private int chunks;
        private int saved;

        /** So many chunks that are still being made have been taken up. Such a chunk has no save till it is made. */
        private void beingMade(int count) {
            chunks += count;
        }

        /** Somebody wants the last so many chunks back that were queued. */
        private void wantedBack(int count) {
            for (int i = 0; i < count; i++) {
                assertTrue(saves.removeLast(), "still waiting");
            }
            for (int i = 0; i < count; i++) {
                saves.addLast(false);
            }
            chunks -= count;
        }

        int queued() {
            return saves.size();
        }

        int saved() {
            return saved;
        }

        /** @param time how many chunks there is time to save this tick, none if it started late */
        void tick(int lost, int time) {
            toDrop += lost;
            int takenBack = ChunkUnloadPace.forChunksTakenBack(saves.size(), chunks);
            for (int i = 0; ChunkUnloadPace.room(chunks + takenBack) > 0 && toDrop > 0
                    && (time > 0 || i < 200 || toDrop > 2_000); i++) {
                toDrop--;
                chunks++;
                saves.addLast(true);
            }
            int must = Math.max(Math.max(0, saves.size() - 2_000),
                    ChunkUnloadPace.savedWhateverTheTime(chunks + takenBack, toDrop));
            for (int now = Math.min(saves.size(), Math.max(time, must)); now > 0; now--) {
                if (saves.removeFirst()) {
                    chunks--;
                    saved++;
                }
            }
        }
    }
}
