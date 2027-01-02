package dev.voidcraft.client.profile;

import static org.junit.jupiter.api.Assertions.*;

import dev.voidcraft.contract.profile.FocusKind;
import dev.voidcraft.contract.profile.ProfileFrame;
import dev.voidcraft.contract.profile.TickOverview;
import dev.voidcraft.contract.profile.TickSummary;
import dev.voidcraft.model.profile.TickWork;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.Test;

class TickBoardTest {
    private static final TickSummary RATE = new TickSummary(20, 20, 20, 60, 9000, 8000, 9000, 9500, 9500, 0);
    private final TickBoard board = new TickBoard();
    /** One row a system: the default lists families. */
    private final OverlaySettings settings = OverlaySettings.DEFAULT.on(true).families(false);

    /** A frame whose systems take the given microseconds; Voidcraft is their sum plus {@code slack}. */
    private static ProfileFrame frame(int sequence, Map<TickWork, Integer> costs, int slack, List<int[]> ships) {
        return frame(sequence, costs, slack, ships, 0, 0);
    }

    /** As above, with {@code moreShips} ships the server only counts, taking {@code moreShipsUs} between them. */
    private static ProfileFrame frame(int sequence, Map<TickWork, Integer> costs, int slack, List<int[]> ships,
            int moreShips, int moreShipsUs) {
        var systems = new ArrayList<TickOverview.Work>();
        costs.entrySet().stream().sorted((a, b) -> b.getValue() - a.getValue()).forEach(e ->
                systems.add(new TickOverview.Work(e.getKey().ordinal(), e.getValue(), e.getValue() * 2, 20, 20)));
        int voidcraft = costs.values().stream().mapToInt(Integer::intValue).sum() + slack;
        var rows = new ArrayList<TickOverview.Ship>();
        int shipTime = moreShipsUs;
        for (int[] ship : ships) {
            rows.add(new TickOverview.Ship(ship[0], "Ship" + ship[0], ship[1], ship[1] * 3,
                    List.of(new TickOverview.Share(TickWork.HELM.ordinal(), ship[1] / 2))));
            shipTime += ship[1];
        }
        int shared = voidcraft - shipTime;
        var recent = List.of(new TickOverview.Tick(20_000 + sequence, 7_000, 3_000, voidcraft));
        var o = new TickOverview(20, 20, 20_000, -1, 0, 7_000, 3_000, voidcraft, 10_000 - voidcraft, shipTime, shared,
                systems, rows, moreShips, moreShipsUs, List.of(), recent, Optional.empty());
        return new ProfileFrame(sequence, sequence * 1000L, RATE, Optional.of(o), false, 1, 1000, 0,
                new ProfileFrame.Interval(20, 20_000, 30_000, sequence * 20L, 0));
    }

    private static Map<TickWork, Integer> costs(Object... pairs) {
        var out = new LinkedHashMap<TickWork, Integer>();
        for (int i = 0; i < pairs.length; i += 2) {
            out.put((TickWork) pairs[i], (Integer) pairs[i + 1]);
        }
        return out;
    }

    private void assertAddsUp() {
        var budget = board.budget().orElseThrow();
        assertEquals(budget.totalMs(),
                budget.minecraftMs() + budget.skiesMs() + budget.voidcraftMs() + budget.otherMs(), 1e-9);
        for (var s : List.of(settings, settings.systemRows(1), settings.families(true).systemRows(2))) {
            double listed = board.systems(s).stream().mapToDouble(TickBoard.Line::ms).sum();
            assertEquals(budget.voidcraftMs(), listed + board.systemsRestMs(s), 1e-9);
            assertTrue(board.systemsRestMs(s) >= 0);
        }
        for (int limit : new int[] {0, 1, 4}) {
            double ships = board.ships(limit).stream().mapToDouble(TickBoard.ShipLine::ms).sum();
            assertTrue(board.shipsRestMs(limit) >= 0);
            assertEquals(board.shipsRestMs(0), ships + board.shipsRestMs(limit), 1e-9,
                    "listed ships and their rest make the ships' time");
            assertTrue(ships <= budget.voidcraftMs() + 1e-9);
        }
    }

    @Test
    void theFirstFrameIsShownAsItCameAndTheBudgetAddsUp() {
        assertEquals(TickBoard.State.WARMING, board.state(0));
        board.accept(frame(1, costs(TickWork.HELM, 3000, TickWork.POWER, 1000), 7, List.of(new int[] {4, 2000})),
                1000);
        assertEquals(TickBoard.State.LIVE, board.state(1000));
        var lines = board.systems(settings);
        assertEquals(TickWork.HELM, lines.get(0).work());
        assertEquals(3.0, lines.get(0).ms(), 1e-9);
        assertEquals(6.0, lines.get(0).peakMs(), 1e-9);
        assertEquals(.06, lines.get(0).share(), 1e-9, "a share of the 50 ms tick");
        assertEquals(SystemFamily.FLIGHT, lines.get(0).family());
        assertEquals(.007, board.systemsRestMs(settings), 1e-9, "rounding the server left out");
        var budget = board.budget().orElseThrow();
        assertEquals(7.0, budget.minecraftMs(), 1e-9);
        assertEquals(3.0, budget.skiesMs(), 1e-9);
        assertEquals(4.007, budget.voidcraftMs(), 1e-9);
        assertEquals(20.0, budget.totalMs(), 1e-9);
        assertEquals(30.0, budget.freeMs(), 1e-9);
        var ship = board.ships(4).get(0);
        assertEquals("Ship4", ship.name());
        assertEquals(6.0, ship.peakMs(), 1e-9);
        assertEquals(TickWork.HELM, ship.top().get(0).work());
        assertEquals(1, board.shipCount());
        assertAddsUp();
        assertEquals(1, board.ticks(10).size());
        assertEquals(TickWork.values().length, board.allSystems().size(), "every system, idle ones too");
    }

    @Test
    void valkyrienSkiesIsItsOwnTermAndEveryPartOfTheTpsAddsUpToTwenty() {
        assertEquals(TickBoard.NOMINAL_TPS, board.tpsWithout(5), "nothing known: nothing to take away");
        board.accept(frame(1, costs(TickWork.HELM, 3000, TickWork.POWER, 1000), 0, List.of()), 1000);
        var budget = board.budget().orElseThrow();
        assertEquals(7.0, budget.minecraftMs(), 1e-9);
        assertEquals(3.0, budget.skiesMs(), 1e-9);
        assertEquals(4.0, budget.voidcraftMs(), 1e-9);
        assertEquals(20.0, budget.totalMs(), 1e-9);
        assertEquals(30.0, budget.freeMs(), 1e-9);
        double parts = TickBoard.tpsPart(budget.minecraftMs()) + TickBoard.tpsPart(budget.skiesMs())
                + TickBoard.tpsPart(budget.voidcraftMs()) + TickBoard.tpsPart(budget.otherMs())
                + TickBoard.tpsPart(budget.freeMs());
        assertEquals(20.0, parts, 1e-9, "while the tick fits in 50 ms the parts make 20");
        assertEquals(1.2, TickBoard.tpsPart(3), 1e-9, "3 ms is 1.2 of 20 TPS");
        assertEquals(0, TickBoard.tpsPart(-1));
        assertEquals(0, TickBoard.tpsPart(Double.NaN));
        assertEquals(20.0, board.tpsWithout(0), 1e-9, "a 20 ms tick already runs at 20");

        var slow = new TickBoard();
        var o = new TickOverview(20, 20, 80_000, -1, 0, 20_000, 10_000, 50_000, 0, 0, 50_000, List.of(), List.of(),
                0, 0, List.of(), List.of(), Optional.empty());
        slow.accept(new ProfileFrame(1, 1000, RATE, Optional.of(o), false, 1, 1000, 0, ProfileFrame.Interval.EMPTY),
                1000);
        assertEquals(80.0, slow.budget().orElseThrow().totalMs(), 1e-9, "an overloaded tick");
        assertEquals(12.5, slow.tpsWithout(0), 1e-9);
        assertEquals(1000.0 / 60, slow.tpsWithout(20), 1e-9, "without Minecraft's 20 ms");
        assertEquals(20.0, slow.tpsWithout(40), 1e-9, "never above 20");
        assertEquals(20.0, slow.tpsWithout(80), 1e-9, "nothing left of the tick");
        assertEquals(20.0, slow.tpsWithout(85), 1e-9);
        assertEquals(12.5, slow.tpsWithout(-3), 1e-9, "a negative time takes nothing away");
        assertEquals(20.0, slow.tpsWithout(Double.NaN), 1e-9);
    }

    @Test
    void valuesMoveTowardsTheirTargetOverAboutThreeSecondsAndTheListAlwaysAddsUp() {
        board.accept(frame(1, costs(TickWork.HELM, 1000), 0, List.of()), 0);
        board.accept(frame(2, costs(TickWork.HELM, 4000), 0, List.of()), 1000);
        double one = board.systems(settings).get(0).ms();
        assertEquals(1 + 3 * (1 - Math.exp(-1 / 3.0)), one, 1e-9);
        assertAddsUp();
        for (int i = 3; i < 20; i++) {
            board.accept(frame(i, costs(TickWork.HELM, 4000), 0, List.of()), i * 1000L);
        }
        assertEquals(4.0, board.systems(settings).get(0).ms(), .01);
        assertEquals(8.0, board.systems(settings).get(0).peakMs(), 1e-9);
    }

    @Test
    void rowsDoNotSwapUntilOneIsClearlyAboveTheOther() {
        board.accept(frame(1, costs(TickWork.HELM, 2000, TickWork.POWER, 1950), 0, List.of()), 0);
        for (int i = 2; i < 30; i++) {
            // POWER is now a little above HELM, but never clearly.
            board.accept(frame(i, costs(TickWork.POWER, 2100, TickWork.HELM, 2000), 0, List.of()), i * 1000L);
            assertEquals(TickWork.HELM, board.systems(settings).get(0).work(), "frame " + i);
        }
        for (int i = 30; i < 40; i++) {
            board.accept(frame(i, costs(TickWork.POWER, 4000, TickWork.HELM, 2000), 0, List.of()), i * 1000L);
        }
        assertEquals(TickWork.POWER, board.systems(settings).get(0).work());
    }

    /** No row is clearly below any row under it, whether listed next to it or not. */
    private static void assertNoRowClearlyBelowAnyUnderIt(List<Double> values, String what) {
        for (int i = 0; i < values.size(); i++) {
            for (int j = i + 1; j < values.size(); j++) {
                assertFalse(TickBoard.clearlyAbove(values.get(j), values.get(i)),
                        what + ": row " + j + " is clearly above row " + i + " in " + values);
            }
        }
    }

    @Test
    void noRowStaysClearlyBelowARowFurtherDownAndNearlyEqualRowsKeepTheirPlaces() {
        // One system in each of six families, and six ships with the same times. WEAPONS spikes, then decays; the
        // rest arrive in descending order and then drift into an ascending chain whose every step is too small to
        // swap two neighbours, though its foot ends clearly above its head and above the decayed spike.
        var works = List.of(TickWork.WEAPONS, TickWork.WARP, TickWork.POWER, TickWork.SENSORS, TickWork.SHIELDS,
                TickWork.DAMAGE);
        int[] first = {3000, 1500, 1400, 1300, 1200, 1100};
        int[] later = {1050, 1000, 1080, 1160, 1250, 1350};
        for (int i = 1; i < 40; i++) {
            int[] us = i == 1 ? first : later;
            var costs = new LinkedHashMap<TickWork, Integer>();
            var ships = new ArrayList<int[]>();
            for (int k = 0; k < works.size(); k++) {
                costs.put(works.get(k), us[k]);
                ships.add(new int[] {k + 1, us[k]});
            }
            ships.sort((x, y) -> y[1] - x[1]); // the wire lists ships costliest first
            board.accept(frame(i, costs, 0, ships), i * 1000L);
            if (i == 1) {
                assertEquals(works, board.allSystems().subList(0, 6).stream().map(TickBoard.Line::work).toList());
            }
        }
        var systems = board.allSystems().subList(0, 6);
        assertNoRowClearlyBelowAnyUnderIt(systems.stream().map(TickBoard.Line::ms).toList(), "systems");
        var families = board.allFamilies().subList(0, 6);
        assertNoRowClearlyBelowAnyUnderIt(families.stream().map(TickBoard.Line::ms).toList(), "families");
        var ships = board.ships(6);
        assertNoRowClearlyBelowAnyUnderIt(ships.stream().map(TickBoard.ShipLine::ms).toList(), "ships");
        assertNotEquals(TickWork.WEAPONS, systems.get(0).work(), "the decayed spike does not keep the top");
        // Steady: the same frames move nobody again.
        var order = board.allSystems().stream().map(TickBoard.Line::work).toList();
        for (int i = 40; i < 45; i++) {
            var costs = new LinkedHashMap<TickWork, Integer>();
            var rows = new ArrayList<int[]>();
            for (int k = 0; k < works.size(); k++) {
                costs.put(works.get(k), later[k]);
                rows.add(new int[] {k + 1, later[k]});
            }
            rows.sort((x, y) -> y[1] - x[1]);
            board.accept(frame(i, costs, 0, rows), i * 1000L);
            assertEquals(order, board.allSystems().stream().map(TickBoard.Line::work).toList(), "frame " + i);
        }
    }

    @Test
    void aRowNeedsAClearLeadToMoveUpAndTheLeadIsSmallerThanBefore() {
        assertFalse(TickBoard.clearlyAbove(1.05, 1.0), "5% is near-equal");
        assertTrue(TickBoard.clearlyAbove(1.15, 1.0), "15% is clear");
        assertFalse(TickBoard.clearlyAbove(.012, .005), "a few microseconds never move a row");
        assertTrue(TickBoard.clearlyAbove(.2, .1));
    }

    @Test
    void aSystemThatStopsFadesToZeroAndLeaves() {
        board.accept(frame(1, costs(TickWork.WARP, 5000, TickWork.HELM, 100), 0, List.of(new int[] {2, 3000})), 0);
        board.accept(frame(2, costs(TickWork.HELM, 100), 0, List.of()), 1000);
        var warp = board.systems(settings).stream().filter(l -> l.work() == TickWork.WARP).findFirst().orElseThrow();
        assertTrue(warp.ms() > 0 && warp.ms() < 5, "fading: " + warp.ms());
        assertEquals(1, board.ships(4).size(), "a ship fades too");
        assertAddsUp();
        int i = 3;
        while (board.systems(settings).stream().anyMatch(l -> l.work() == TickWork.WARP)) {
            board.accept(frame(i, costs(TickWork.HELM, 100), 0, List.of()), i * 1000L);
            assertAddsUp();
            assertTrue(++i < 60, "never left");
        }
        assertTrue(board.ships(4).isEmpty());
        assertEquals(0, board.shipCount(), "the count is the latest interval's");
    }

    @Test
    void pinnedSystemsComeFirstEvenIdleAndFamiliesFoldTheirSystems() {
        board.accept(frame(1, costs(TickWork.HELM, 3000, TickWork.PROPULSION, 2000, TickWork.POWER, 1000,
                TickWork.SENSORS, 500), 0, List.of()), 0);
        var pinned = settings.togglePin(TickWork.SENSORS).togglePin(TickWork.WARP).systemRows(3);
        var lines = board.systems(pinned);
        assertEquals(List.of(TickWork.SENSORS, TickWork.WARP, TickWork.HELM), lines.stream()
                .map(TickBoard.Line::work).toList());
        assertTrue(lines.get(0).pinned() && lines.get(1).pinned() && !lines.get(2).pinned());
        assertEquals(0, lines.get(1).ms());
        assertEquals(3.0, board.systemsRestMs(pinned), 1e-9);
        var families = board.systems(settings.families(true));
        assertNull(families.get(0).work());
        assertEquals(SystemFamily.FLIGHT, families.get(0).family());
        assertEquals(5.0, families.get(0).ms(), 1e-9);
        assertEquals(6.0, families.get(0).peakMs(), 1e-9, "the worst of its systems");
        assertEquals(SystemFamily.values().length, board.allFamilies().size());
        assertEquals(TickWork.values().length, board.allSystems().size());
        assertEquals(0, board.allSystems().get(TickWork.values().length - 1).ms());
    }

    @Test
    void theGraphKeepsAMinuteOfRawTicksAcrossFrames() {
        for (int i = 1; i <= 70; i++) {
            board.accept(frame(i, costs(TickWork.HELM, 1000 * (i % 3)), 0, List.of()), i * 1000L);
        }
        assertEquals(10, board.ticks(10).size());
        assertEquals(60, board.ticks(60).size());
        assertEquals(60, board.ticks(300).size(), "a minute at most");
        var last = board.ticks(5);
        assertEquals(20_070, last.get(4).wallUs(), "raw, oldest first");
        assertEquals(1000, last.get(4).voidcraftUs());
    }

    @Test
    void onlyTheSummaryGivesOneHonestBarASecondAndEmptyLists() {
        board.limited(true);
        for (int i = 1; i <= 3; i++) {
            board.accept(new ProfileFrame(i, i * 1000L, RATE, Optional.empty(), false, 1, 1000, 0,
                    new ProfileFrame.Interval(20, 12_000 + i, 40_000, 5, 0)), i * 1000L);
        }
        assertTrue(board.limited());
        assertEquals(List.of(new TickOverview.Tick(12_001, 0, 0, 0), new TickOverview.Tick(12_002, 0, 0, 0),
                new TickOverview.Tick(12_003, 0, 0, 0)), board.ticks(10));
        assertTrue(board.systems(settings).isEmpty());
        assertTrue(board.ships(4).isEmpty());
        assertTrue(board.budget().isEmpty());
        assertTrue(board.overview().isEmpty());
        assertEquals(RATE, board.summary().orElseThrow());
        assertEquals(0, board.shipCount());
    }

    @Test
    void losingTheOperatorViewDropsItsDataButKeepsTheRate() {
        board.accept(frame(1, costs(TickWork.HELM, 3000), 0, List.of(new int[] {2, 1000})), 0);
        board.limited(true);
        assertTrue(board.systems(settings).isEmpty());
        assertTrue(board.ticks(60).isEmpty());
        assertTrue(board.summary().isPresent());
        board.limited(false);
        board.accept(frame(2, costs(TickWork.HELM, 1000), 0, List.of()), 1000);
        assertEquals(1.0, board.systems(settings).get(0).ms(), 1e-9, "starts afresh, not smoothed from before");
    }

    @Test
    void orderingGenerationsStalenessExpiryAndDenialFollowTheVersionOneRules() {
        board.expect(7);
        board.accept(frame(1, costs(TickWork.HELM, 1000), 0, List.of()).forRequest(6), 0);
        assertEquals(TickBoard.State.WARMING, board.state(0), "another request's frame is ignored");
        board.accept(frame(2, costs(TickWork.HELM, 1000), 0, List.of()).forRequest(7), 1000);
        board.accept(frame(1, costs(TickWork.HELM, 9000), 0, List.of()).forRequest(7), 1100);
        assertEquals(1.0, board.systems(settings).get(0).ms(), 1e-9, "an older sequence is ignored");
        assertEquals(TickBoard.State.STALE, board.state(4100));
        assertEquals(TickBoard.State.LIVE, board.state(3900));
        board.freeze(true);
        board.accept(frame(3, costs(TickWork.HELM, 9000), 0, List.of()).forRequest(7), 2000);
        assertEquals(TickBoard.State.FROZEN, board.state(2000));
        assertEquals(1.0, board.systems(settings).get(0).ms(), 1e-9, "a freeze holds the list");
        assertEquals(1, board.ticks(60).size(), "and the graph");
        board.freeze(false);
        assertTrue(board.systems(settings).get(0).ms() > 1);
        board.freeze(true);
        assertEquals(TickBoard.State.STALE, board.state(14_000), "expiry clears even a frozen view");
        assertFalse(board.frozen());
        assertTrue(board.systems(settings).isEmpty());

        board.accept(frame(4, costs(TickWork.HELM, 1000), 0, List.of()).forRequest(7), 15_000);
        var next = new ProfileFrame(1, 1000, RATE, frame(1, costs(TickWork.POWER, 500), 0, List.of()).overview(),
                false, 2, 1000, 7, ProfileFrame.Interval.EMPTY);
        board.accept(next, 15_500);
        assertEquals(TickWork.POWER, board.systems(settings).get(0).work(), "a new server generation starts afresh");
        board.freeze(true);
        board.accept(ProfileFrame.DENIED.forRequest(7), 16_000);
        assertEquals(TickBoard.State.DENIED, board.state(16_000));
        assertFalse(board.frozen(), "denial clears a frozen view");
        assertTrue(board.summary().isEmpty());
        board.accept(frame(9, costs(TickWork.HELM, 1000), 0, List.of()).forRequest(7), 16_100);
        assertEquals(TickBoard.State.DENIED, board.state(16_100), "until a new subscription");
        board.follow(8);
        board.accept(frame(9, costs(TickWork.HELM, 1000), 0, List.of()).forRequest(8), 16_200);
        assertEquals(TickBoard.State.LIVE, board.state(16_200));
    }

    @Test
    void followingAFocusChangeKeepsWhatIsShown() {
        board.expect(1);
        board.accept(frame(1, costs(TickWork.HELM, 2000), 0, List.of(new int[] {3, 1000})).forRequest(1), 0);
        board.follow(2);
        assertEquals(2.0, board.systems(settings).get(0).ms(), 1e-9);
        var o = frame(2, costs(TickWork.HELM, 2000), 0, List.of(new int[] {3, 1000})).overview().orElseThrow();
        var focused = new TickOverview(o.ticks(), o.solves(), o.wallUs(), o.cpuUs(), o.gcUs(), o.minecraftUs(),
                o.skiesUs(), o.voidcraftUs(), o.otherUs(), o.shipsUs(), o.sharedUs(), o.systems(), o.ships(), 0, 0,
                o.phases(), o.recent(), Optional.of(new TickOverview.Focus(FocusKind.SHIP, 3, "Ship3", 1000, 3000, 0,
                        List.of(new TickOverview.Work(TickWork.HELM.ordinal(), 500, 500, 1, 1)), List.of())));
        board.accept(new ProfileFrame(2, 2000, RATE, Optional.of(focused), false, 1, 1000, 2,
                ProfileFrame.Interval.EMPTY), 1000);
        assertEquals(3, board.overview().orElseThrow().focus().orElseThrow().id());
        assertEquals(2, board.ticks(60).size(), "the graph continues");
        assertEquals(Set.of(), Set.copyOf(board.ships(0)));
    }

    /** Ships {@code first} to {@code last}, costliest first: the first takes {@code top}, the rest {@code us}. */
    private static List<int[]> fleet(int first, int last, int top, int us) {
        var out = new ArrayList<int[]>();
        for (int id = first; id <= last; id++) {
            out.add(new int[] {id, id == first ? top : us});
        }
        return out;
    }

    @Test
    void aShipThatLeftAndIsFadingTakesNobodysPlace() {
        board.accept(frame(1, costs(TickWork.HELM, 5000), 0, List.of(new int[] {1, 3000}, new int[] {2, 100})), 0);
        board.accept(frame(2, costs(TickWork.HELM, 5000), 0, List.of(new int[] {2, 100})), 1000);
        assertEquals(1, board.shipCount());
        assertEquals(1, board.ships(1).get(0).id(), "the ship that left is still fading at the top");
        assertEquals(1, board.shipsUnlisted(1), "the ship still here is the one left out");
        assertEquals(0, board.shipsUnlisted(4), "both rows shown, nobody left out");
    }

    @Test
    void aShipPushedOutOfTheNamedShipsWhileLoadedIsCountedOnce() {
        // 33 ships: the server names 32 and counts one. Ship 1 is the costliest, then drops to 33rd.
        board.accept(frame(1, costs(TickWork.HELM, 7000), 0, fleet(1, 32, 3000, 100), 1, 50), 0);
        board.accept(frame(2, costs(TickWork.HELM, 7000), 0, fleet(2, 33, 100, 100), 1, 50), 1000);
        assertEquals(33, board.shipCount());
        var rows = board.ships(TickOverview.SHIPS);
        assertEquals(TickOverview.SHIPS, rows.size());
        assertTrue(rows.stream().anyMatch(line -> line.id() == 1), "ship 1 is still listed, fading");
        assertEquals(1, board.shipsUnlisted(TickOverview.SHIPS), "33 ships, 32 rows: one more");
        assertEquals(0, board.shipsUnlisted(40), "every ship listed");
    }

    @Test
    void moreShipsThanTheLimitAreCountedAndNoOverviewCountsNone() {
        assertEquals(0, board.shipsUnlisted(4), "no overview yet");
        board.accept(frame(1, costs(TickWork.HELM, 5000), 0, fleet(1, 5, 500, 100)), 0);
        assertEquals(3, board.shipsUnlisted(2));
        assertEquals(5, board.shipsUnlisted(0));
        assertEquals(0, board.shipsUnlisted(5));
        board.accept(frame(2, costs(TickWork.HELM, 5000), 0, fleet(1, 32, 500, 100), 7, 70), 1000);
        assertEquals(39 - 4, board.shipsUnlisted(4), "the named and the counted");
        board.limited(true);
        assertEquals(0, board.shipsUnlisted(4), "only the public summary: no overview");
    }

    @Test
    void aFrozenPageCountsWhatItShows() {
        board.accept(frame(1, costs(TickWork.HELM, 7000), 0, fleet(1, 32, 3000, 100), 1, 50), 0);
        board.accept(frame(2, costs(TickWork.HELM, 7000), 0, fleet(2, 33, 100, 100), 1, 50), 1000);
        board.freeze(true);
        board.accept(frame(3, costs(TickWork.HELM, 5000), 0, List.of(new int[] {2, 100})), 2000);
        assertEquals(33, board.shipCount(), "the frozen count");
        assertEquals(1, board.shipsUnlisted(TickOverview.SHIPS), "from the frozen rows and overview");
        board.freeze(false);
        assertEquals(1, board.shipCount());
        assertEquals(0, board.shipsUnlisted(TickOverview.SHIPS), "live again: one ship, and she is listed");
    }
}
