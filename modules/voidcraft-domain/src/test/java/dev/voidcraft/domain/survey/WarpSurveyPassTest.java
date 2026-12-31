package dev.voidcraft.domain.survey;

import static dev.voidcraft.domain.navigation.NavigationFixtures.MARS;
import static dev.voidcraft.domain.navigation.NavigationFixtures.SHIP;
import static dev.voidcraft.domain.navigation.NavigationFixtures.SOL;
import static dev.voidcraft.domain.navigation.NavigationFixtures.SOL_CENTAURI;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.navigation.NavigationFixtures;
import dev.voidcraft.model.component.ComponentGrade;
import dev.voidcraft.model.navigation.ChartLevel;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.survey.ChartFind;
import dev.voidcraft.model.survey.SurveyAheadStatus;
import dev.voidcraft.model.survey.SurveyInstrument;
import dev.voidcraft.model.survey.WarpSurvey;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * ADR-0193 on its clock: the pass reads the warp's own transit (start, length, the point she resumed from) as
 * {@link dev.voidcraft.domain.warp.WarpMachine#reachedAt} does, once a second, and a survey takes a share of the trip
 * set by the class: a trip twice as long takes twice as long, a better class finishes sooner.
 */
class WarpSurveyPassTest {

    private static final int PASS = 20;

    /** A warp of one ship: in transit from {@code start} for {@code ticks}, from {@code fromPermille} on. */
    private static final class Warp implements WarpSurveyPass.Warps {
        final Map<ShipKey, long[]> transits = new HashMap<>();
        final WorldPoint arrival;
        long clock;

        Warp(WorldPoint arrival) {
            this.arrival = arrival;
        }

        void transit(ShipKey ship, long start, long ticks, int fromPermille) {
            transits.put(ship, new long[] {start, ticks, fromPermille});
        }

        @Override
        public List<ShipKey> ships() {
            return new ArrayList<>(transits.keySet());
        }

        @Override
        public Optional<WarpSurveyPass.Underway> underway(ShipKey ship) {
            long[] t = transits.get(ship);
            if (t == null) {
                return Optional.empty();
            }
            long elapsed = Math.max(0, clock - t[0]);
            int reached = elapsed >= t[1] ? 1000 : (int) (t[2] + (1000 - t[2]) * elapsed / t[1]);
            return Optional.of(new WarpSurveyPass.Underway(SOL_CENTAURI, SOL, arrival, reached));
        }
    }

    private static WorldPoint nearMars(NavigationFixtures.Rig rig) {
        WorldPoint at = rig.position(MARS);
        return new WorldPoint(at.x() + 200_000, at.y(), at.z());
    }

    /** Flies one trip of {@code ticks} and answers the tick the instrument's survey was first done. */
    private static long doneAt(long ticks, SurveyInstrument instrument, ComponentGrade grade) {
        NavigationFixtures.Rig rig = new NavigationFixtures.Rig();
        SpaceSurveyLog log = new SpaceSurveyLog();
        Warp warp = new Warp(nearMars(rig));
        WarpSurveyPass pass = new WarpSurveyPass(log, warp, ship -> Map.of(instrument, grade));
        warp.transit(SHIP, 0, ticks, 0);
        for (warp.clock = 0; warp.clock <= ticks; warp.clock += PASS) {
            pass.tick(rig.service, warp.clock);
            WarpSurvey.Track track = log.warpSurvey(SHIP).orElseThrow().tracks().get(0);
            if (WarpDestinationSurvey.donePermille(track) == 1000) {
                assertFalse(log.finds(SHIP).isEmpty(), "a survey done has found something");
                assertTrue(log.finds(SHIP).stream().allMatch(find -> find.tick() <= warp.clock));
                return warp.clock;
            }
        }
        return -1;
    }

    @Test
    @DisplayName("it takes time in proportion to the trip and the class: 30% of it at STRATEGIC, 60% at CAPITAL")
    void timeByTripAndClass() {
        assertEquals(600, doneAt(2_000, SurveyInstrument.PLANET_SCANNER, ComponentGrade.STRATEGIC));
        assertEquals(1_200, doneAt(4_000, SurveyInstrument.PLANET_SCANNER, ComponentGrade.STRATEGIC),
                "twice the trip, twice the time");
        assertEquals(1_200, doneAt(2_000, SurveyInstrument.PLANET_SCANNER, ComponentGrade.CAPITAL));
        assertEquals(1_800, doneAt(2_000, SurveyInstrument.DEEP_PLANET_SCANNER, ComponentGrade.LIGHT));
    }

    @Test
    @DisplayName("a ship that drops out keeps what she read and her crew see it held; a resume goes on to the end")
    void dropOutAndResume() {
        NavigationFixtures.Rig rig = new NavigationFixtures.Rig();
        SpaceSurveyLog log = new SpaceSurveyLog();
        Warp warp = new Warp(nearMars(rig));
        WarpSurveyPass pass = new WarpSurveyPass(log, warp,
                ship -> Map.of(SurveyInstrument.PLANET_SCANNER, ComponentGrade.CAPITAL));
        warp.transit(SHIP, 0, 2_000, 0);
        for (warp.clock = 0; warp.clock <= 800; warp.clock += PASS) {
            pass.tick(rig.service, warp.clock);
        }
        WarpSurveyPass.Sight flying = pass.sightOf(SHIP, 8);
        assertTrue(flying.underway());
        assertEquals(SurveyAheadStatus.READING, flying.status());
        assertEquals(Set.of(SurveyInstrument.PLANET_SCANNER), flying.reading());
        int before = flying.survey().orElseThrow().tracks().get(0).travelledPermille();
        assertEquals(400, before, "800 ticks of 2,000");
        List<ChartFind> kept = log.finds(SHIP);

        warp.transits.clear(); // dropped out at 400 permille: no longer in transit
        for (int i = 0; i < 5; i++) {
            warp.clock += PASS;
            assertEquals(List.of(), pass.tick(rig.service, warp.clock));
        }
        WarpSurveyPass.Sight held = pass.sightOf(SHIP, 8);
        assertFalse(held.underway(), "out of warp");
        assertEquals(Set.of(), held.reading(), "nothing reads out of warp");
        assertEquals(SurveyAheadStatus.IDLE, held.status(), "out of warp her crew are told nothing reads");
        assertEquals(before, held.survey().orElseThrow().tracks().get(0).travelledPermille(), "kept");
        assertEquals(kept, log.finds(SHIP), "her finds are kept");

        long resumedAt = warp.clock;
        warp.transit(SHIP, resumedAt, 1_200, 400); // RESUME: the same lane, from the drop point
        for (; warp.clock <= resumedAt + 1_200; warp.clock += PASS) {
            pass.tick(rig.service, warp.clock);
        }
        WarpSurvey.Track done = log.warpSurvey(SHIP).orElseThrow().tracks().get(0);
        assertEquals(1000, WarpDestinationSurvey.donePermille(done), "it went on from where it was");
        assertEquals(ChartLevel.RESOLVED, rig.service.knowledge().levelOf(SHIP,
                rig.service.catalog().destination(MARS).orElseThrow()));
        assertTrue(log.finds(SHIP).containsAll(kept));
    }

    /** Instruments of which the working ones are {@code working}, and {@code why} none works when none does. */
    private static WarpSurveyPass.Instruments instruments(Map<SurveyInstrument, ComponentGrade> working,
            SurveyAheadStatus why) {
        return new WarpSurveyPass.Instruments() {
            @Override
            public Map<SurveyInstrument, ComponentGrade> working(ShipKey ship) {
                return working;
            }

            @Override
            public SurveyAheadStatus blindness(ShipKey ship) {
                return why;
            }
        };
    }

    @Test
    @DisplayName("with no charting instrument nothing is surveyed, and her crew are told she has none while in warp")
    void nothingWorking() {
        NavigationFixtures.Rig rig = new NavigationFixtures.Rig();
        SpaceSurveyLog log = new SpaceSurveyLog();
        Warp warp = new Warp(nearMars(rig));
        WarpSurveyPass pass = new WarpSurveyPass(log, warp,
                ship -> Map.of(SurveyInstrument.SPACE_SENSOR, ComponentGrade.STRATEGIC));
        warp.transit(SHIP, 0, 1_000, 0);
        assertEquals(SurveyAheadStatus.NO_SCANNER, pass.sightOf(SHIP, 8).status(), "told before the first pass too");
        for (warp.clock = 0; warp.clock <= 1_000; warp.clock += PASS) {
            assertEquals(List.of(), pass.tick(rig.service, warp.clock));
        }
        assertEquals(Optional.empty(), log.warpSurvey(SHIP));
        WarpSurveyPass.Sight told = pass.sightOf(SHIP, 8);
        assertEquals(SurveyAheadStatus.NO_SCANNER, told.status());
        assertEquals(Optional.empty(), told.survey());
        assertFalse(told.isEmpty(), "her crew are shown why, though she holds no survey");
        warp.transits.clear();
        assertEquals(WarpSurveyPass.Sight.NONE, pass.sightOf(SHIP, 8), "out of warp there is nothing to show");
    }

    @Test
    @DisplayName("a scanner her power does not serve is said to be unpowered, and once served it reads and finishes")
    void unpoweredThenReadingThenReadAll() {
        NavigationFixtures.Rig rig = new NavigationFixtures.Rig();
        SpaceSurveyLog log = new SpaceSurveyLog();
        Warp warp = new Warp(nearMars(rig));
        Map<SurveyInstrument, ComponentGrade> working = new EnumMap<>(SurveyInstrument.class);
        WarpSurveyPass pass = new WarpSurveyPass(log, warp, instruments(working, SurveyAheadStatus.UNPOWERED));
        warp.transit(SHIP, 0, 2_000, 0);
        for (warp.clock = 0; warp.clock <= 200; warp.clock += PASS) {
            assertEquals(List.of(), pass.tick(rig.service, warp.clock));
        }
        assertEquals(SurveyAheadStatus.UNPOWERED, pass.sightOf(SHIP, 8).status());
        assertEquals(Optional.empty(), log.warpSurvey(SHIP), "an unpowered scanner surveys nothing");

        working.put(SurveyInstrument.PLANET_SCANNER, ComponentGrade.STRATEGIC); // her power serves it now
        warp.clock += PASS;
        pass.tick(rig.service, warp.clock);
        assertEquals(SurveyAheadStatus.READING, pass.sightOf(SHIP, 8).status());
        for (; warp.clock <= 2_000; warp.clock += PASS) {
            pass.tick(rig.service, warp.clock);
        }
        WarpSurveyPass.Sight done = pass.sightOf(SHIP, 8);
        assertEquals(1000, WarpDestinationSurvey.donePermille(done.survey().orElseThrow().tracks().get(0)));
        assertEquals(SurveyAheadStatus.READ_ALL, done.status(), "nothing is left for it to read there");
        assertEquals(Set.of(SurveyInstrument.PLANET_SCANNER), done.reading());
    }

    @Test
    @DisplayName("a pass steps at most its cap of ships; one left for a later pass loses nothing by waiting")
    void bounded() {
        NavigationFixtures.Rig rig = new NavigationFixtures.Rig();
        SpaceSurveyLog log = new SpaceSurveyLog();
        Warp warp = new Warp(nearMars(rig));
        Map<SurveyInstrument, ComponentGrade> light = new EnumMap<>(SurveyInstrument.class);
        light.put(SurveyInstrument.STELLAR_SCANNER, ComponentGrade.LIGHT);
        WarpSurveyPass pass = new WarpSurveyPass(log, warp, ship -> light);
        int ships = WarpSurveyPass.SHIPS_PER_PASS * 2;
        for (int i = 0; i < ships; i++) {
            warp.transit(new ShipKey(100 + i), 0, 10_000, 0);
        }
        warp.clock = 0;
        pass.tick(rig.service, 0);
        long first = warp.ships().stream().filter(ship -> log.warpSurvey(ship).isPresent()).count();
        assertEquals(WarpSurveyPass.SHIPS_PER_PASS, first, "the cap");
        warp.clock = 20;
        pass.tick(rig.service, 20);
        assertTrue(warp.ships().stream().allMatch(ship -> log.warpSurvey(ship).isPresent()), "the rest next pass");
        // Every ship has been stepped at 0 or 20; from here a ship each pass skips is caught up by the lane itself.
        for (warp.clock = 40; warp.clock <= 5_000; warp.clock += PASS) {
            pass.tick(rig.service, warp.clock);
        }
        warp.clock = 5_000;
        pass.tick(rig.service, warp.clock); // both halves stepped at the same point, whichever went last
        pass.tick(rig.service, warp.clock);
        for (ShipKey ship : warp.ships()) {
            WarpSurvey survey = log.warpSurvey(ship).orElseThrow();
            int started = survey.startedTick() == 0 ? 0 : 2; // 20 ticks of 10,000 is 2 permille
            assertEquals(500 - started, survey.tracks().get(0).travelledPermille(), "ship " + ship);
        }
    }

    @Test
    @DisplayName("her crew are shown her finds newest first, at most the limit, with how many were left out")
    void sightNewestFirst() {
        NavigationFixtures.Rig rig = new NavigationFixtures.Rig();
        SpaceSurveyLog log = new SpaceSurveyLog();
        Warp warp = new Warp(nearMars(rig));
        WarpSurveyPass pass = new WarpSurveyPass(log, warp,
                ship -> Map.of(SurveyInstrument.STELLAR_SCANNER, ComponentGrade.STRATEGIC));
        warp.transit(SHIP, 0, 1_000, 0);
        for (warp.clock = 0; warp.clock <= 1_000; warp.clock += PASS) {
            pass.tick(rig.service, warp.clock);
        }
        List<ChartFind> all = log.finds(SHIP);
        assertTrue(all.size() >= 2, "a solar system scanner finds more than one place: " + all);
        WarpSurveyPass.Sight sight = pass.sightOf(SHIP, 1);
        assertEquals(List.of(all.get(all.size() - 1)), sight.finds());
        assertEquals(all.size() - 1, sight.omittedFinds());
        assertTrue(sight.underway(), "at 1000 she is in transit until she is placed");
        assertEquals(WarpSurveyPass.Sight.NONE, pass.sightOf(new ShipKey(999), 8));
    }
}
