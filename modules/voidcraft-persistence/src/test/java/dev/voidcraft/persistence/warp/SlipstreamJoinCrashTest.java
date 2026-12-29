package dev.voidcraft.persistence.warp;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.warp.BubbleSlots;
import dev.voidcraft.domain.warp.SlipstreamJoin;
import dev.voidcraft.domain.warp.WarpJournal;
import dev.voidcraft.domain.warp.WarpLeg;
import dev.voidcraft.domain.warp.WarpRecord;
import dev.voidcraft.domain.warp.WarpRecovery;
import dev.voidcraft.model.celestial.CelestialKey;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.warp.Warp.DropCause;
import dev.voidcraft.model.warp.Warp.Refusal;
import dev.voidcraft.model.warp.Warp.State;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.function.IntFunction;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * ADR-0187 C4: a join's every order of "saved, moved, died", through the real store and codec. The runtime saves her
 * intent and waits for it on disk, moves her by one fenced call, then saves her place in the host's bubble; a crash can
 * fall between any two. After each, recovery reads only the file and where the engine holds her, and must never move
 * her a second time, lose her, or leave a crew member who logged out aboard her behind.
 */
class SlipstreamJoinCrashTest {

    private static final ShipKey GUEST = new ShipKey(12);
    private static final ShipKey HOST = new ShipKey(9);
    private static final UUID PILOT = UUID.fromString("00000000-0000-0000-0000-0000000000b1");
    private static final WarpLeg LEG = new WarpLeg(new CelestialKey("voidcraft", "lane/a-b"),
            new CelestialKey("voidcraft", "a"), new CelestialKey("voidcraft", "b"), 1L, 1e16, 0, "A", "B");
    private static final IntFunction<WorldPoint> SLOTS = slot -> new WorldPoint(5_600_000.5 + slot * 20_000.0,
            128.5, 5_600_000.5);
    private static final int OWN_SLOT = 3;
    private static final int HOST_SLOT = 1;
    private static final WarpRecord.Bubble BUBBLE = new WarpRecord.Bubble(HOST, 7, BubbleSlots.Side.BEHIND, 0, 0, 0,
            455);
    private static final WorldPoint PLACE = new WorldPoint(5_620_000.5, 128.5, 5_599_545.5);
    private static final WorldPoint OPEN_SPACE = new WorldPoint(1_000, 64, 1_000);

    /** Where the crash falls. */
    private enum Crash { BEFORE_INTENT, AFTER_INTENT, AFTER_MOVE, AFTER_SAVE }

    /** Where the engine holds her after the boot, besides where the run left her. */
    private enum Held { WHERE_LEFT, LOST, ELSEWHERE }

    private static WarpRecord transit(ShipKey ship, long request) {
        return new WarpRecord(ship, State.TRANSIT, request, 10, Optional.of(LEG), 0, 100, 100, 0, true, 100, 1000,
                300, DropCause.NONE, Refusal.NONE, 0, Optional.empty());
    }

    private static WarpSaveCodec.Saved file(WarpRecord guest, WarpJournal journal) {
        WarpJournal host = new WarpJournal(HOST, 7, WarpJournal.Stage.IN_CORRIDOR, HOST_SLOT,
                Optional.of(SLOTS.apply(HOST_SLOT)), 5);
        return new WarpSaveCodec.Saved(700, List.of(new WarpSaveCodec.ShipEntry(transit(HOST, 7), host),
                new WarpSaveCodec.ShipEntry(guest, journal)),
                List.of(new WarpJournal.CrewRecord(PILOT, GUEST, 1, 2, 3, 2)));
    }

    private static void saveAndWait(FileWarpStore store, WarpSaveCodec.Saved saved, long generation) {
        store.save(WarpSaveCodec.encode(saved), generation);
        long deadline = System.nanoTime() + 5_000_000_000L;
        while (store.acknowledged() < generation && System.nanoTime() < deadline) {
            Thread.onSpinWait();
        }
        assertEquals(generation, store.acknowledged(), "on disk before the run goes on");
    }

    /** What a run of the join left: the file on disk and where she is, and how many times she was moved. */
    private record Run(WorldPoint at, int moves) {
    }

    /** The runtime's order, cut at the crash: intent saved and acknowledged, one move, her place saved. */
    private static Run join(Path dir, Crash crash) {
        FileWarpStore store = new FileWarpStore(dir);
        WarpRecord guest = transit(GUEST, 4);
        WarpJournal own = new WarpJournal(GUEST, 4, WarpJournal.Stage.IN_CORRIDOR, OWN_SLOT,
                Optional.of(SLOTS.apply(OWN_SLOT)), 2);
        saveAndWait(store, file(guest, own), 1);
        if (crash == Crash.BEFORE_INTENT) {
            store.close();
            return new Run(SLOTS.apply(OWN_SLOT), 0);
        }
        WarpJournal intent = SlipstreamJoin.intent(own, BUBBLE, PLACE);
        saveAndWait(store, file(guest, intent), 2);
        if (crash == Crash.AFTER_INTENT) {
            store.close();
            return new Run(SLOTS.apply(OWN_SLOT), 0);
        }
        // The one fenced move, made only once the intent is on disk.
        Run moved = new Run(PLACE, 1);
        if (crash == Crash.AFTER_MOVE) {
            store.close();
            return moved;
        }
        saveAndWait(store, file(SlipstreamJoin.boarded(guest, BUBBLE, 640, 2_000, 700),
                SlipstreamJoin.joined(intent, HOST_SLOT)), 3);
        store.close();
        return moved;
    }

    /** After a boot: what recovery decided for her, and her record and journal once it has acted. */
    private record Recovered(WarpRecovery.Action action, WarpRecord record, WarpJournal journal,
            WarpJournal.CrewRecord crew) {
    }

    private static Recovered boot(Path dir, WorldPoint heldAt, Held held) {
        FileWarpStore store = new FileWarpStore(dir);
        WarpSaveCodec.Saved saved = store.load().saved().orElseThrow();
        store.close();
        WarpSaveCodec.ShipEntry entry = saved.ships().stream().filter(e -> e.record().ship().equals(GUEST))
                .findFirst().orElseThrow();
        WarpRecovery.Seen seen = switch (held) {
            case LOST -> WarpRecovery.Seen.GONE;
            case ELSEWHERE -> WarpRecovery.seen(entry.journal(), OPEN_SPACE, SLOTS, 2_000);
            case WHERE_LEFT -> WarpRecovery.seen(entry.journal(), heldAt, SLOTS, 2_000);
        };
        WarpRecovery.Action action = WarpRecovery.decide(entry.record(), Optional.of(entry.journal()), seen).action();
        SlipstreamJoin.Recovered done = SlipstreamJoin.recover(entry.record(), entry.journal(), action, SLOTS,
                HOST_SLOT).orElse(new SlipstreamJoin.Recovered(entry.record(), entry.journal()));
        return new Recovered(action, done.record(), done.journal(), saved.crew().get(0));
    }

    @Test
    void everyOrderOfSavedMovedAndDiedEndsWithHerMovedAtMostOnce(@TempDir Path root) throws Exception {
        for (Crash crash : Crash.values()) {
            Path dir = java.nio.file.Files.createDirectories(root.resolve(crash.name()));
            Run run = join(dir, crash);
            Recovered after = boot(dir, run.at(), Held.WHERE_LEFT);
            assertTrue(run.moves() <= 1, crash + ": one fenced move at most");
            // Recovery itself never moves her: it adopts what the engine shows.
            assertTrue(after.action() == WarpRecovery.Action.RESUME_TRANSIT
                    || after.action() == WarpRecovery.Action.JOINED, crash + ": " + after.action());
            boolean inBubble = run.at().equals(PLACE);
            assertEquals(inBubble, after.record().bubble().isPresent(), crash + ": a guest exactly when she moved");
            assertEquals(inBubble ? HOST_SLOT : OWN_SLOT, after.journal().slot(), crash + ": in one slot only");
            assertEquals(WarpJournal.Stage.IN_CORRIDOR, after.journal().stage(), crash.name());
            assertEquals(Optional.empty(), after.journal().joining(), crash + ": no join is left in hand");
            assertEquals(State.TRANSIT, after.record().state(), crash + ": her warp goes on");
            if (inBubble) {
                // She moved: a crew member who logged out before is put back aboard her where they stood.
                assertNotEquals(after.crew().moveGeneration(), after.journal().moveGeneration(), crash.name());
            }
        }
    }

    @Test
    void aSecondBootChangesNothingTheFirstSettled(@TempDir Path root) throws Exception {
        for (Crash crash : Crash.values()) {
            Path dir = java.nio.file.Files.createDirectories(root.resolve(crash.name()));
            Run run = join(dir, crash);
            Recovered first = boot(dir, run.at(), Held.WHERE_LEFT);
            FileWarpStore store = new FileWarpStore(dir);
            saveAndWait(store, file(first.record(), first.journal()), 9);
            store.close();
            Recovered second = boot(dir, run.at(), Held.WHERE_LEFT);
            assertEquals(WarpRecovery.Action.RESUME_TRANSIT, second.action(), crash + ": nothing more to do");
            assertEquals(first.record(), second.record(), crash.name());
            assertEquals(first.journal(), second.journal(), crash.name());
        }
    }

    @Test
    void aHullTheEngineLostIsHeldAndOneElsewhereEndsWhereSheIsNeverMovedAgain(@TempDir Path root)
            throws Exception {
        List<WarpRecovery.Action> lost = new ArrayList<>();
        List<WarpRecovery.Action> elsewhere = new ArrayList<>();
        for (Crash crash : Crash.values()) {
            Path dir = java.nio.file.Files.createDirectories(root.resolve(crash.name()));
            Run run = join(dir, crash);
            lost.add(boot(dir, run.at(), Held.LOST).action());
            elsewhere.add(boot(dir, run.at(), Held.ELSEWHERE).action());
        }
        assertTrue(lost.stream().allMatch(a -> a == WarpRecovery.Action.QUARANTINE), lost.toString());
        assertTrue(elsewhere.stream().allMatch(a -> a == WarpRecovery.Action.SETTLE_WHERE_SHE_IS),
                elsewhere.toString());
    }
}
