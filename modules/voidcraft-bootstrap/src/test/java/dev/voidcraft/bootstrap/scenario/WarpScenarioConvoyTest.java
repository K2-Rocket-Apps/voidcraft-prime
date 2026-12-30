package dev.voidcraft.bootstrap.scenario;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.warp.Warp;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * {@code scenario warp <n>} (the owner, 2026-12-28): several ships charge together, none engages until every ship that
 * can still go is READY, and then all engage on the same tick; one whose drive gives up, is called off or never becomes
 * ready holds the rest a bounded while at most. The player is told one set of lines for the group, not one a ship.
 * Each ship's drive is {@link WarpScenarioLegTest.Drive}, which does what the production drive's states do.
 */
class WarpScenarioConvoyTest {

    /** Each ship's own drive, ordered as the scenario orders: "<ship> <order>". */
    private static final class Fleet implements WarpScenario.Orders {
        final Map<Long, WarpScenarioLegTest.Drive> drives = new LinkedHashMap<>();

        Fleet(int count) {
            for (int i = 0; i < count; i++) {
                drives.put(100L + i, new WarpScenarioLegTest.Drive(false));
            }
        }

        WarpScenarioLegTest.Drive of(int index) {
            return drives.get(100L + index);
        }

        List<ShipKey> ships() {
            return drives.keySet().stream().map(ShipKey::new).toList();
        }

        @Override
        public List<String> navigation(String request) {
            return List.of("route planned");
        }

        @Override
        public List<String> drive(String request) {
            return drives.get(Long.parseLong(request.substring(0, request.indexOf(' ')))).drive(request);
        }

        @Override
        public Warp.Progress progress(ShipKey ship) {
            return drives.get(ship.value()).progress(ship);
        }

        @Override
        public Warp.Progress readiness(ShipKey ship) {
            return drives.get(ship.value()).readiness(ship);
        }

        @Override
        public Optional<WorldPoint> arrival(ShipKey ship) {
            return Optional.empty();
        }

        void tick() {
            drives.values().forEach(WarpScenarioLegTest.Drive::tick);
        }
    }

    private static List<String> names(int count) {
        List<String> names = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            names.add(WarpScenario.shipName(i));
        }
        return names;
    }

    private final List<String> beats = new ArrayList<>();

    private WarpScenario.Convoy run(Fleet fleet, WarpScenario.Convoy convoy, long ticks) {
        for (long now = 0; now < ticks; now++) {
            fleet.tick();
            convoy.tick(fleet.ships(), now, beats::add, note -> { });
        }
        return convoy;
    }

    private static Set<Long> engagedTicks(Fleet fleet) {
        Set<Long> ticks = new TreeSet<>();
        fleet.drives.values().forEach(drive -> ticks.addAll(drive.engagedAt));
        return ticks;
    }

    @ParameterizedTest
    @ValueSource(ints = {2, 3, 5, 7})
    void theyChargeTogetherAndAllEngageOnTheSameTick(int count) {
        Fleet fleet = new Fleet(count);
        // Their fields charge at different speeds: the slowest is READY 180 ticks after the first.
        for (int i = 0; i < count; i++) {
            fleet.of(i).chargeFor = 200 + 30 * i;
        }
        WarpScenario.Convoy convoy = run(fleet, new WarpScenario.Convoy(fleet, false, Warp.Kind.NORMAL,
                names(count)), 14_000);
        assertEquals(1, engagedTicks(fleet).size(), () -> "engaged at " + engagedTicks(fleet));
        long engaged = engagedTicks(fleet).iterator().next();
        long slowestReady = 200 + 30L * (count - 1);
        assertTrue(engaged > slowestReady, () -> "engaged at " + engaged + " before the slowest was ready");
        for (WarpScenarioLegTest.Drive drive : fleet.drives.values()) {
            assertEquals(1, drive.count("arm"), drive.orders::toString);
            assertEquals(1, drive.count("engage"), drive.orders::toString);
            assertEquals(Warp.State.IDLE, drive.state, "each arrived, cooled and was left alone");
        }
        assertTrue(convoy.over());
        // One set of lines for the group.
        assertEquals(List.of("All " + count + " ships are READY for " + WarpScenario.Leg.FAR + ": a GROUP WARP,"
                + " together, in a few seconds.", "All " + count + " ships are out of warp at " + WarpScenario.Leg.FAR
                + ". They are yours now, and they will not go again by themselves. " + WarpScenario.AGAIN_ALL),
                beats);
    }

    @ParameterizedTest
    @EnumSource(Warp.Kind.class)
    void eachGoesTheScenariosWayAndTheWatcherIsNotToldOfReady(Warp.Kind kind) {
        Fleet fleet = new Fleet(3);
        run(fleet, new WarpScenario.Convoy(fleet, true, kind, names(3)), 14_000);
        for (WarpScenarioLegTest.Drive drive : fleet.drives.values()) {
            assertEquals(kind, drive.kind);
            assertEquals(1, drive.count("engage"), drive.orders::toString);
        }
        assertEquals(1, engagedTicks(fleet).size(), () -> "engaged at " + engagedTicks(fleet));
        assertEquals(1, beats.size(), beats::toString);
        assertTrue(beats.get(0).startsWith("All 3 ships are out of warp at"), beats::toString);
    }

    @ParameterizedTest
    @ValueSource(ints = {0, 2})
    void oneWhoseDriveGivesUpDoesNotHoldTheRest(int refusing) {
        Fleet fleet = new Fleet(4);
        fleet.drives.put(100L + refusing, new WarpScenarioLegTest.Drive(true));
        WarpScenario.Convoy convoy = run(fleet, new WarpScenario.Convoy(fleet, false, Warp.Kind.NORMAL, names(4)),
                14_000);
        assertEquals(0, fleet.of(refusing).count("engage"), fleet.of(refusing).orders::toString);
        assertEquals(WarpAutopilot.MAX_TRIES, fleet.of(refusing).count("arm"));
        assertEquals(1, engagedTicks(fleet).size(), () -> "engaged at " + engagedTicks(fleet));
        for (int i = 0; i < 4; i++) {
            if (i != refusing) {
                assertEquals(1, fleet.of(i).count("engage"), fleet.of(i).orders::toString);
                assertEquals(Warp.State.IDLE, fleet.of(i).state);
            }
        }
        assertTrue(convoy.over());
        String name = names(4).get(refusing);
        assertEquals(3, beats.size(), beats::toString);
        assertTrue(beats.get(0).startsWith(name + " stays behind: her drive would not take her to warp after "
                + WarpAutopilot.MAX_TRIES + " tries (REFUSED: the reactor is cooling)."), beats::toString);
        assertEquals("3 of 4 ships are READY for " + WarpScenario.Leg.FAR + ": a GROUP WARP, together,"
                + " in a few seconds.",
                beats.get(1));
        assertTrue(beats.get(2).startsWith("3 of 4 ships are out of warp at " + WarpScenario.Leg.FAR + "; " + name
                + " stayed behind."), beats::toString);
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void oneThatNeverBecomesReadyHoldsTheRestHalfAMinuteAtMost(boolean watch) {
        Fleet fleet = new Fleet(3);
        fleet.of(1).chargeFor = Integer.MAX_VALUE;
        WarpScenario.Convoy convoy = run(fleet, new WarpScenario.Convoy(fleet, watch, Warp.Kind.NORMAL, names(3)),
                14_000);
        assertEquals(1, engagedTicks(fleet).size(), () -> "engaged at " + engagedTicks(fleet));
        long engaged = engagedTicks(fleet).iterator().next();
        // The first two are READY at 200 and poised 80 ticks later: they wait half a minute for the third.
        assertTrue(engaged >= 280 + WarpScenario.Convoy.WAIT_TICKS && engaged <= 300 + WarpScenario.Convoy.WAIT_TICKS,
                () -> "engaged at " + engaged);
        assertEquals(0, fleet.of(1).count("engage"));
        assertEquals(1, fleet.of(1).count("abort"), "the one left behind is stood down once");
        assertEquals(Warp.State.IDLE, fleet.of(1).state);
        assertTrue(convoy.over());
        String stayed = "Endeavour B stays behind: her field was still CHARGING after half a minute.";
        assertEquals(stayed, beats.get(0));
        assertEquals(watch ? 2 : 3, beats.size(), beats::toString);
        assertTrue(beats.get(beats.size() - 1).startsWith("2 of 3 ships are out of warp at"), beats::toString);
    }

    @ParameterizedTest
    @EnumSource(Warp.Kind.class)
    void aShipCalledOffDoesNotHoldTheRestEither(Warp.Kind kind) {
        Fleet fleet = new Fleet(3);
        WarpScenario.Convoy convoy = new WarpScenario.Convoy(fleet, false, kind, names(3));
        for (long now = 0; now < 14_000; now++) {
            fleet.tick();
            if (now == 100) {
                // Somebody at the player's own ship's Engineering console calls her warp off.
                fleet.drive(100 + " abort");
            }
            convoy.tick(fleet.ships(), now, beats::add, note -> { });
        }
        assertEquals(0, fleet.of(0).count("engage"));
        assertEquals(1, fleet.of(0).count("arm"), "a warp called off stays off");
        assertEquals(1, engagedTicks(fleet).size());
        assertTrue(convoy.over());
        assertEquals("Endeavour stays behind: her warp was called off, and it stays off.", beats.get(0));
        assertTrue(beats.get(beats.size() - 1).startsWith("2 of 3 ships are out of warp at"), beats::toString);
    }

    @ParameterizedTest
    @ValueSource(ints = {0, 2})
    void oneSentAheadByHandIsNeitherCalledOffNorWaitedFor(int early) {
        // Review, 2026-12-28: the player engages one ship at her Engineering console while the others still charge.
        // She was counted as one that could still go and was never poised, so the others waited out the half minute
        // and then "stood her down": an abort sent to a ship in transit, and a line saying she had stayed behind.
        Fleet fleet = new Fleet(3);
        for (int i = 0; i < 3; i++) {
            fleet.of(i).chargeFor = i == early ? 200 : 600;
        }
        WarpScenario.Convoy convoy = new WarpScenario.Convoy(fleet, false, Warp.Kind.NORMAL, names(3));
        for (long now = 0; now < 14_000; now++) {
            fleet.tick();
            if (now == 350) {
                fleet.drive((100 + early) + " engage");
            }
            convoy.tick(fleet.ships(), now, beats::add, note -> { });
        }
        assertEquals(0, fleet.of(early).count("abort"), fleet.of(early).orders::toString);
        assertEquals(1, fleet.of(early).count("engage"), "her own engage, and no other");
        Set<Long> others = new TreeSet<>();
        for (int i = 0; i < 3; i++) {
            if (i != early) {
                others.addAll(fleet.of(i).engagedAt);
                assertEquals(1, fleet.of(i).count("engage"), fleet.of(i).orders::toString);
            }
        }
        assertEquals(1, others.size(), () -> "the others engaged at " + others);
        long together = others.iterator().next();
        // Ready about 600 ticks in and poised 80 later: sent then, not held to the half minute after the first poised.
        assertTrue(together < 280 + WarpScenario.Convoy.WAIT_TICKS, () -> "the others engaged at " + together);
        assertTrue(convoy.over());
        String name = names(3).get(early);
        assertFalse(beats.stream().anyMatch(line -> line.contains("stays behind") || line.contains("stayed behind")),
                beats::toString);
        assertEquals(name + " went to warp ahead of the others.", beats.get(0));
        assertEquals("All 3 ships are out of warp at " + WarpScenario.Leg.FAR + ". They are yours now, and they will"
                + " not go again by themselves. " + WarpScenario.AGAIN_ALL, beats.get(beats.size() - 1));
    }

    @ParameterizedTest
    @ValueSource(ints = {2, 5})
    void whenNoneCanGoThePlayerIsToldOnceAndTheyAreLeftAlone(int count) {
        Fleet fleet = new Fleet(count);
        for (int i = 0; i < count; i++) {
            fleet.drives.put(100L + i, new WarpScenarioLegTest.Drive(true));
        }
        WarpScenario.Convoy convoy = run(fleet, new WarpScenario.Convoy(fleet, false, Warp.Kind.NORMAL,
                names(count)), 5_000);
        assertTrue(convoy.over());
        assertTrue(engagedTicks(fleet).isEmpty());
        assertEquals(1, beats.size(), beats::toString);
        assertEquals("None of the " + count + " ships went: her drive would not take her to warp after "
                + WarpAutopilot.MAX_TRIES + " tries (REFUSED: the reactor is cooling). They are yours. "
                + WarpScenario.AGAIN_ALL, beats.get(0));
        assertFalse(beats.get(0).contains("\u2014"));
    }
}
