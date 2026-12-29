package dev.voidcraft.persistence.warp;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.warp.BubbleSlots;
import dev.voidcraft.domain.warp.SlipstreamJoin;
import dev.voidcraft.domain.warp.WarpEffect;
import dev.voidcraft.domain.warp.WarpJournal;
import dev.voidcraft.domain.warp.WarpLeg;
import dev.voidcraft.domain.warp.WarpMachine;
import dev.voidcraft.domain.warp.WarpRecord;
import dev.voidcraft.domain.warp.WarpRecovery;
import dev.voidcraft.domain.warp.WarpTuning;
import dev.voidcraft.model.celestial.CelestialKey;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.warp.Warp.DropCause;
import dev.voidcraft.model.warp.Warp.Refusal;
import dev.voidcraft.model.warp.Warp.State;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.IntFunction;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * ADR-0187 C5 and C8: the host drops out and his guest drops out with him, each by her own placement, saved before
 * she is moved and settled after. Every order the runtime can take those six steps in (his drop before hers, each
 * ship's intent before its move before its settle) is cut at every point and booted from the file alone. Neither
 * ship is ever moved twice, neither is lost, and the guest always ends where he dropped; while he still rides on,
 * she does too.
 */
class SlipstreamEndingCrashTest {

    private static final ShipKey HOST = new ShipKey(9);
    private static final ShipKey GUEST = new ShipKey(12);
    private static final WarpLeg LEG = new WarpLeg(new CelestialKey("voidcraft", "lane/a-b"),
            new CelestialKey("voidcraft", "a"), new CelestialKey("voidcraft", "b"), 1L, 1e16, 0, "A", "B");
    private static final IntFunction<WorldPoint> SLOTS = slot -> new WorldPoint(5_600_000.5 + slot * 20_000.0,
            128.5, 5_600_000.5);
    private static final int HOST_SLOT = 1;
    private static final WarpRecord.Bubble BUBBLE = new WarpRecord.Bubble(HOST, 7, BubbleSlots.Side.BEHIND, 0, 0, 0,
            455);
    /** Her place in his slot, 455 m behind him. */
    private static final WorldPoint PLACE = new WorldPoint(5_620_000.5, 128.5, 5_599_545.5);
    private static final WorldPoint HIS_LANE_POINT = new WorldPoint(1_000.5, 64.5, 1_000.5);
    private static final WorldPoint HER_LANE_POINT = new WorldPoint(1_000.5, 64.5, 1_455.5);
    private static final long DROP_TICK = 600;
    private static final WarpMachine MACHINE = new WarpMachine(WarpTuning.standard());

    /** The six steps of the two endings. */
    private enum Step { HIS_INTENT, HER_INTENT, HE_MOVES, SHE_MOVES, HE_SETTLES, SHE_SETTLES }

    private static WarpRecord transit(ShipKey ship, long request) {
        return new WarpRecord(ship, State.TRANSIT, request, 10, Optional.of(LEG), 0, 100, 100, 0, true, 100, 1000,
                300, DropCause.NONE, Refusal.NONE, 0, Optional.empty());
    }

    /** What the run holds of one ship: her record and journal in memory, where the engine has her, and her moves. */
    private static final class Ship {
        WarpRecord record;
        WarpJournal journal;
        WorldPoint at;
        int moves;

        Ship(WarpRecord record, WarpJournal journal, WorldPoint at) {
            this.record = record;
            this.journal = journal;
            this.at = at;
        }
    }

    /** Every order of the six steps the runtime can take: his drop decides hers, each ship's own steps in turn. */
    private static List<List<Step>> orders() {
        List<List<Step>> out = new ArrayList<>();
        permute(new ArrayList<>(), new ArrayList<>(List.of(Step.values())), out);
        return out;
    }

    private static void permute(List<Step> done, List<Step> left, List<List<Step>> out) {
        if (left.isEmpty()) {
            out.add(List.copyOf(done));
            return;
        }
        for (Step next : List.copyOf(left)) {
            if (allowed(done, next)) {
                done.add(next);
                left.remove(next);
                permute(done, left, out);
                left.add(next);
                done.remove(done.size() - 1);
            }
        }
    }

    private static boolean allowed(List<Step> done, Step next) {
        return switch (next) {
            case HIS_INTENT -> true;
            case HER_INTENT -> done.contains(Step.HIS_INTENT);
            case HE_MOVES -> done.contains(Step.HIS_INTENT);
            case SHE_MOVES -> done.contains(Step.HER_INTENT);
            case HE_SETTLES -> done.contains(Step.HE_MOVES);
            case SHE_SETTLES -> done.contains(Step.SHE_MOVES);
        };
    }

    private static void save(FileWarpStore store, Map<ShipKey, Ship> ships, long generation) {
        List<WarpSaveCodec.ShipEntry> entries = new ArrayList<>();
        ships.values().forEach(s -> entries.add(new WarpSaveCodec.ShipEntry(s.record, s.journal)));
        store.save(WarpSaveCodec.encode(new WarpSaveCodec.Saved(DROP_TICK, entries, List.of())), generation);
        long deadline = System.nanoTime() + 5_000_000_000L;
        while (store.acknowledged() < generation && System.nanoTime() < deadline) {
            Thread.onSpinWait();
        }
        assertEquals(generation, store.acknowledged(), "on disk before the run goes on");
    }

    /** Her placement intent, as the runtime journals it before the move. */
    private static WarpJournal placing(WarpJournal journal, WorldPoint target) {
        return new WarpJournal(journal.ship(), journal.request(), WarpJournal.Stage.PLACE_INTENT, journal.slot(),
                Optional.of(target), journal.moveGeneration() + 1);
    }

    /** Runs the first {@code cut} steps of an order, as the runtime does them, and returns the ships. */
    private static Map<ShipKey, Ship> run(Path dir, List<Step> order, int cut) {
        FileWarpStore store = new FileWarpStore(dir);
        Map<ShipKey, Ship> ships = new LinkedHashMap<>();
        ships.put(HOST, new Ship(transit(HOST, 7), new WarpJournal(HOST, 7, WarpJournal.Stage.IN_CORRIDOR,
                HOST_SLOT, Optional.of(SLOTS.apply(HOST_SLOT)), 5), SLOTS.apply(HOST_SLOT)));
        ships.put(GUEST, new Ship(SlipstreamJoin.adopted(transit(GUEST, 4), BUBBLE), new WarpJournal(GUEST, 4,
                WarpJournal.Stage.IN_CORRIDOR, HOST_SLOT, Optional.of(PLACE), 3), PLACE));
        long generation = 1;
        save(store, ships, generation++);
        Ship his = ships.get(HOST);
        Ship hers = ships.get(GUEST);
        for (Step step : order.subList(0, cut)) {
            switch (step) {
                case HIS_INTENT -> {
                    his.record = MACHINE.interdict(his.record, DROP_TICK).record();
                    his.journal = placing(his.journal, HIS_LANE_POINT);
                    save(store, ships, generation++);
                }
                case HER_INTENT -> {
                    WarpMachine.Step ending = SlipstreamJoin.ending(MACHINE, hers.record, Optional.of(his.record),
                            DROP_TICK).orElseThrow();
                    assertTrue(ending.effects().stream().anyMatch(WarpEffect.MoveToLanePoint.class::isInstance));
                    hers.record = ending.record();
                    hers.journal = placing(hers.journal, HER_LANE_POINT);
                    save(store, ships, generation++);
                }
                case HE_MOVES -> move(his);
                case SHE_MOVES -> move(hers);
                case HE_SETTLES -> {
                    settle(his);
                    save(store, ships, generation++);
                }
                case SHE_SETTLES -> {
                    settle(hers);
                    save(store, ships, generation++);
                }
            }
        }
        store.close();
        return ships;
    }

    private static void move(Ship ship) {
        ship.at = ship.journal.target().orElseThrow();
        ship.moves++;
    }

    private static void settle(Ship ship) {
        ship.record = MACHINE.placed(ship.record, ship.record.request(), DROP_TICK + 1).record();
        ship.journal = WarpJournal.none(ship.record.ship());
    }

    /**
     * Boots from the file, recovers each ship by observation as the runtime does (the host first; a guest whose host
     * is still observed waits), then lets the live ending rule act on a guest resumed in his bubble.
     */
    private static void boot(Path dir, Map<ShipKey, Ship> ships) {
        FileWarpStore store = new FileWarpStore(dir);
        WarpSaveCodec.Saved saved = store.load().saved().orElseThrow();
        store.close();
        for (WarpSaveCodec.ShipEntry entry : saved.ships()) {
            Ship ship = ships.get(entry.record().ship());
            ship.record = entry.record();
            ship.journal = entry.journal();
            WarpRecovery.Seen seen = WarpRecovery.seen(ship.journal, ship.at, SLOTS, 2_000);
            WarpRecovery.Action action = WarpRecovery.decide(ship.record, Optional.of(ship.journal), seen).action();
            switch (action) {
                case NOTHING, RESUME_TRANSIT -> { }
                case COMPLETE -> settle(ship);
                case PLACE_AGAIN -> {
                    WorldPoint target = ship.record.ship().equals(HOST) ? HIS_LANE_POINT : HER_LANE_POINT;
                    ship.journal = placing(ship.journal, target);
                    move(ship);
                    settle(ship);
                }
                default -> throw new AssertionError(ship.record.ship() + " recovered by " + action + " from "
                        + ship.journal.stage() + " seen " + seen);
            }
        }
        Ship hers = ships.get(GUEST);
        Optional<WarpMachine.Step> ending = SlipstreamJoin.ending(MACHINE, hers.record,
                Optional.of(ships.get(HOST).record), DROP_TICK + 2);
        if (ending.isPresent()) {
            hers.record = ending.get().record();
            hers.journal = placing(hers.journal, HER_LANE_POINT);
            move(hers);
            settle(hers);
        }
    }

    @Test
    void everyOrderOfBothEndingsCutAnywhereMovesEachShipOnceAndLeavesHerWhereHeDropped(@TempDir Path root)
            throws Exception {
        List<List<Step>> orders = orders();
        // His intent comes first (it decides hers); then his move and settle interleave with her three: 5 choose 2.
        assertEquals(10, orders.size(), "every order: " + orders);
        Map<State, Integer> ends = new EnumMap<>(State.class);
        int runs = 0;
        for (List<Step> order : orders) {
            for (int cut = 0; cut <= order.size(); cut++) {
                Path dir = Files.createDirectories(root.resolve("run-" + runs++));
                Map<ShipKey, Ship> ships = run(dir, order, cut);
                boot(dir, ships);
                Ship his = ships.get(HOST);
                Ship hers = ships.get(GUEST);
                String at = order.subList(0, cut) + " then the crash";
                assertTrue(his.moves <= 1 && hers.moves <= 1, at + ": one move each at most");
                if (cut == 0) {
                    assertEquals(State.TRANSIT, his.record.state(), at);
                    assertEquals(State.TRANSIT, hers.record.state(), at + ": he rides on, so she does");
                    assertEquals(Optional.of(BUBBLE), hers.record.bubble(), at);
                    assertEquals(0, his.moves + hers.moves, at);
                    continue;
                }
                ends.merge(hers.record.state(), 1, Integer::sum);
                assertEquals(State.COOLDOWN, his.record.state(), at + ": his warp ended");
                assertEquals(State.COOLDOWN, hers.record.state(), at + ": hers ended with it");
                assertEquals(1, his.moves, at + ": he is out of the corridor");
                assertEquals(1, hers.moves, at + ": she is out of the corridor");
                assertEquals(HIS_LANE_POINT, his.at, at);
                assertEquals(HER_LANE_POINT, hers.at, at);
                int dropped = his.record.interrupted().orElseThrow().startPermille();
                assertEquals(dropped, hers.record.interrupted().orElseThrow().startPermille(),
                        at + ": she came out where he did");
                assertEquals(Optional.empty(), hers.record.bubble(), at + ": her ride is over");
            }
        }
        assertEquals(Map.of(State.COOLDOWN, runs - orders.size()), ends, "every cut after his drop ends both warps");
    }
}
