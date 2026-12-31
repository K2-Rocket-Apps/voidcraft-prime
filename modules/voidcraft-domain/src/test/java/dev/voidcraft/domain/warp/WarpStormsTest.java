package dev.voidcraft.domain.warp;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.warp.WarpHazards.Kind;
import dev.voidcraft.domain.warp.WarpHazards.Planned;
import dev.voidcraft.domain.warp.WarpHazards.Spec;
import dev.voidcraft.domain.warp.WarpStorms.Beat;
import dev.voidcraft.domain.warp.WarpStorms.Moment;
import dev.voidcraft.model.celestial.CelestialKey;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.warp.Warp;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.OptionalInt;
import org.junit.jupiter.api.Test;

/** Each turbulence on her lane is warned of once, strikes three times with its heat split, and is got through. */
class WarpStormsTest {

    private static final ShipKey SHIP = new ShipKey(7);
    private static final ShipKey MATE = new ShipKey(8);
    private static final String LANE = "voidcraft:lane/sol-centauri";

    private static WarpRecord transit(long request, long start, long ticks) {
        WarpRecord.Builder b = WarpRecord.idle(SHIP).edit();
        b.state = Warp.State.TRANSIT;
        b.request = request;
        b.leg = Optional.of(new WarpLeg(new CelestialKey("voidcraft", "lane/sol-centauri"),
                new CelestialKey("voidcraft", "sol"), new CelestialKey("voidcraft", "centauri"), 42L, 4.13e16, 0,
                "Sol", "Alpha Centauri"));
        b.transitStart = start;
        b.transitTicks = ticks;
        return b.build();
    }

    private static List<Planned> plan(int magnitude, int at) {
        return List.of(new Planned(new Spec("shake", LANE, Kind.TURBULENCE, magnitude, OptionalInt.of(at)), at));
    }

    /** Every moment from {@code from} to {@code to}, with the tick it came on. */
    private static List<long[]> run(WarpStorms storms, ShipKey ship, WarpRecord timedBy, List<Planned> plan,
            long from, long to, List<Moment> into) {
        List<long[]> ticks = new ArrayList<>();
        for (long t = from; t <= to; t++) {
            for (Moment m : storms.tick(ship, timedBy, timedBy.transitStartTick(), plan, t)) {
                into.add(m);
                ticks.add(new long[] {t, m.beat().ordinal()});
            }
        }
        return ticks;
    }

    @Test
    void itIsWarnedOfThenStrikesThreeTimesAndIsGotThroughEachOnce() {
        WarpStorms storms = new WarpStorms();
        WarpRecord record = transit(5, 0, 1_200);
        List<Planned> plan = plan(250_000, 500);
        List<Moment> moments = new ArrayList<>();
        List<long[]> at = run(storms, SHIP, record, plan, 0, 1_200, moments);
        assertEquals(5, moments.size(), "a warning, three blows and through: " + moments);
        assertEquals(Beat.WARN, moments.get(0).beat());
        assertEquals(600 - 48, at.get(0)[0], "warned 48 ticks before her run reaches it");
        assertEquals(List.of(600L, 635L, 678L, 758L), List.of(at.get(1)[0], at.get(2)[0], at.get(3)[0], at.get(4)[0]));
        assertEquals(List.of(Beat.BLOW, Beat.BLOW, Beat.BLOW, Beat.THROUGH),
                moments.subList(1, 5).stream().map(Moment::beat).toList());
        assertEquals(250_000, moments.subList(1, 4).stream().mapToInt(Moment::heat).sum(), "the heat is all there");
        assertEquals(List.of(0, 1, 2), moments.subList(1, 4).stream().map(Moment::blow).toList());
        assertEquals(WarpTurbulence.seed(5, "shake"), moments.get(0).storm().seed());
        assertTrue(moments.stream().allMatch(m -> m.hazard().equals("shake")));
    }

    @Test
    void itIsAheadUntilItsLastBlowHasLanded() {
        WarpStorms storms = new WarpStorms();
        WarpRecord record = transit(5, 0, 1_200);
        List<Planned> plan = plan(9, 500);
        assertTrue(storms.ahead(SHIP, record, 0, plan));
        run(storms, SHIP, record, plan, 0, 677, new ArrayList<>());
        assertTrue(storms.ahead(SHIP, record, 0, plan), "the last blow is still to land");
        run(storms, SHIP, record, plan, 678, 678, new ArrayList<>());
        assertFalse(storms.ahead(SHIP, record, 0, plan));
        assertFalse(storms.ahead(SHIP, record, 0, List.of()));
    }

    @Test
    void onAVeryShortTripItIsLeftOutAndSaidSoOnce() {
        WarpStorms storms = new WarpStorms();
        WarpRecord record = transit(5, 0, 300);
        List<Moment> moments = new ArrayList<>();
        run(storms, SHIP, record, plan(9, 500), 0, 300, moments);
        assertEquals(List.of(Beat.LEFT_OUT), moments.stream().map(Moment::beat).toList());
        assertFalse(storms.ahead(SHIP, record, 0, plan(9, 500)));
    }

    @Test
    void aBlowItWasNotSteppedOnLandsOnTheNextTickItIs() {
        WarpStorms storms = new WarpStorms();
        WarpRecord record = transit(5, 0, 1_200);
        List<Planned> plan = plan(300, 500);
        List<Moment> moments = new ArrayList<>();
        run(storms, SHIP, record, plan, 0, 600, moments);
        // Not stepped from 601 to 699 (her chunk was slow): the two blows still to land land on 700, all their heat.
        moments.addAll(storms.tick(SHIP, record, 0, plan, 700));
        assertEquals(300, moments.stream().filter(m -> m.beat() == Beat.BLOW).mapToInt(Moment::heat).sum());
    }

    @Test
    void aTurbulenceWhoseWarningWasBeforeTheSaveIsNotMetAgainAfterARestart() {
        WarpRecord record = transit(5, 0, 1_200);
        List<Planned> plan = plan(300, 500);
        WarpStorms restarted = new WarpStorms();
        restarted.loaded(560);
        List<Moment> moments = new ArrayList<>();
        run(restarted, SHIP, record, plan, 561, 1_200, moments);
        assertEquals(List.of(Beat.LOST), moments.stream().map(Moment::beat).toList(), "never twice: " + moments);
        WarpStorms early = new WarpStorms();
        early.loaded(400);
        List<Moment> after = new ArrayList<>();
        run(early, SHIP, record, plan, 401, 1_200, after);
        assertEquals(Beat.WARN, after.get(0).beat(), "one still ahead at the save is met as ever");
    }

    @Test
    void aGroupIsWarnedTogetherWithOneSeed() {
        WarpStorms storms = new WarpStorms();
        WarpRecord leader = transit(5, 0, 1_200);
        List<Planned> plan = plan(300, 500);
        List<Moment> mine = new ArrayList<>();
        List<Moment> hers = new ArrayList<>();
        List<long[]> a = run(storms, SHIP, leader, plan, 0, 1_200, mine);
        List<long[]> b = run(storms, MATE, leader, plan, 0, 1_200, hers);
        assertEquals(a.get(0)[0], b.get(0)[0]);
        assertEquals(mine.get(0).storm(), hers.get(0).storm());
    }

    @Test
    void anOperatorsTurbulenceBeginsNowAndOnlyIfItIsOverBeforeTheDropOut() {
        WarpStorms storms = new WarpStorms();
        WarpRecord record = transit(5, 0, 1_200);
        Optional<WarpTurbulence.Storm> now = storms.beginNow(SHIP, record, "operator", 90, 7, 100);
        assertTrue(now.isPresent());
        assertEquals(100, now.get().warnTick());
        assertTrue(storms.beginNow(SHIP, record, "operator", 90, 7, 101).isEmpty(), "one at a time");
        List<Moment> moments = new ArrayList<>();
        for (long t = 101; t <= 400; t++) {
            moments.addAll(storms.tick(SHIP, record, 0, List.of(), t));
        }
        assertEquals(90, moments.stream().filter(m -> m.beat() == Beat.BLOW).mapToInt(Moment::heat).sum());
        assertEquals(Beat.THROUGH, moments.get(moments.size() - 1).beat());
        long late = 1_200 - 40 - WarpTurbulence.END_TICKS - WarpTurbulence.WARNING_TICKS + 1;
        assertTrue(storms.beginNow(SHIP, record, "operator", 90, 7, late).isEmpty(), "too near the drop-out");
        assertTrue(storms.beginNow(SHIP, record, "operator", 90, 7, late - 1).isPresent());
    }

    @Test
    void herWarpEndingForgetsHerTurbulence() {
        WarpStorms storms = new WarpStorms();
        WarpRecord record = transit(5, 0, 1_200);
        List<Planned> plan = plan(300, 500);
        run(storms, SHIP, record, plan, 0, 610, new ArrayList<>());
        storms.ended(SHIP);
        assertTrue(storms.tick(SHIP, record, 0, plan, 700).stream().noneMatch(m -> m.beat() == Beat.BLOW),
                "no blow after her warp ended");
    }
}
