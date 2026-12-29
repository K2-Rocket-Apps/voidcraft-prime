package dev.voidcraft.domain.warp;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.navigation.NavigationChartsParser;
import dev.voidcraft.model.celestial.CelestialKey;
import dev.voidcraft.model.component.ComponentGrade;
import dev.voidcraft.model.warp.Warp;
import dev.voidcraft.model.warp.WarpFactors;
import dev.voidcraft.model.warp.WarpFieldReading;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;

/**
 * ADR-0186 (the master plan's B5): INTERCEPT, solved from what her crew's scanner disclosed and nothing else. Her
 * arrival is the earliest she could make: she goes now, at her coils' top factor, over her lane; only a strategic
 * scanner's exact time replaces it. "You arrive n s before her" therefore means at least n s.
 */
class WarpInterceptTest {

    private static final CelestialKey LANE = new CelestialKey("voidcraft", "lane/sol-vael");
    private static final CelestialKey SOL = new CelestialKey("voidcraft", "system/sol");
    private static final CelestialKey VAEL = new CelestialKey("voidcraft", "system/vael");
    private static final double FOUR_LIGHT_YEARS = 4.0 * NavigationChartsParser.METRES_PER_LIGHT_YEAR;

    private static WarpFieldReading capital(Warp.Kind kind, boolean spinning) {
        return new WarpFieldReading(Optional.of(spinning ? Warp.State.ENGAGING : Warp.State.CHARGING),
                spinning ? 1000 : 400, spinning, Optional.of(ComponentGrade.CAPITAL), 8, Optional.of(LANE),
                Optional.of(VAEL), "Sol", "Vael", WarpFieldReading.UNKNOWN, Optional.of(kind));
    }

    private static WarpFieldReading strategic(long eta) {
        return new WarpFieldReading(Optional.of(Warp.State.CHARGING), 400, false,
                Optional.of(ComponentGrade.CAPITAL), 8, Optional.of(LANE), Optional.of(VAEL), "Sol", "Vael", eta,
                Optional.of(Warp.Kind.NORMAL));
    }

    /** The plan's example line: from a strategic reading, exactly 35 s. */
    @Test
    void youArriveThirtyFiveSecondsBeforeHer() {
        WarpIntercept.Her her = WarpIntercept.her(strategic(2_000), FOUR_LIGHT_YEARS, 200, 30.0);
        assertTrue(her.exact(), "a strategic scanner reads her time exactly");
        assertEquals(2_000, her.arrivalTicks());
        WarpIntercept.Solve solve = WarpIntercept.solve(her, VAEL, Optional.of(SOL), 300, 200, 800);
        assertTrue(solve.reachable());
        assertEquals(Warp.Refusal.NONE, solve.refusal());
        assertEquals(1_300, solve.yourArrivalTicks());
        assertEquals(700, solve.marginTicks());
        assertEquals(35, solve.marginSeconds(), "YOU ARRIVE 35 S BEFORE HER");
    }

    /** Without her time she is taken to go now, at her coils' top factor: the earliest she could arrive. */
    @Test
    void herEarliestArrivalIsHerTopFactorFromNow() {
        long transit = Math.round(4.0 * 30.0 / WarpFactors.speed(WarpFactors.top(ComponentGrade.CAPITAL)) * 20);
        WarpIntercept.Her charging = WarpIntercept.her(capital(Warp.Kind.NORMAL, false), FOUR_LIGHT_YEARS, 200,
                30.0);
        assertFalse(charging.exact());
        assertEquals(200 + transit, charging.arrivalTicks(), "a spin-up, then her lane at factor 7");
        WarpIntercept.Her spinning = WarpIntercept.her(capital(Warp.Kind.NORMAL, true), FOUR_LIGHT_YEARS, 200,
                30.0);
        assertEquals(transit, spinning.arrivalTicks(), "already spinning up, she may go this tick");
        WarpIntercept.Her transwarp = WarpIntercept.her(capital(Warp.Kind.TRANSWARP, false), FOUR_LIGHT_YEARS, 200,
                30.0);
        assertEquals(200 + Math.round(transit / 1.5), transwarp.arrivalTicks(), "Transwarp is half again as fast");
        WarpIntercept.Solve late = WarpIntercept.solve(charging, VAEL, Optional.of(SOL), 2_000, 200, 10_000);
        assertTrue(late.reachable(), "arriving after her is still a course; the crew are told how late");
        assertTrue(late.marginTicks() < 0);
    }

    @Test
    void noLaneNoIntercept() {
        WarpFieldReading standard = new WarpFieldReading(Optional.of(Warp.State.CHARGING), 400, false,
                Optional.empty(), 0, Optional.empty(), Optional.empty(), "", "", WarpFieldReading.UNKNOWN,
                Optional.empty());
        WarpIntercept.Solve solve = WarpIntercept.refuse(standard, Optional.of(SOL)).orElseThrow();
        assertFalse(solve.reachable());
        assertEquals(Warp.Refusal.LANE_NOT_READ, solve.refusal());
        assertEquals("fit a capital warp scanner or better", solve.refusal().fix());
        assertEquals(Warp.Refusal.ALREADY_THERE, WarpIntercept.refuse(capital(Warp.Kind.NORMAL, false),
                Optional.of(VAEL)).orElseThrow().refusal(), "her lane ends where you are");
        assertTrue(WarpIntercept.refuse(capital(Warp.Kind.NORMAL, false), Optional.of(SOL)).isEmpty());
    }

    @Test
    void theNewRefusalsCannotBeOverridden() {
        for (Warp.Refusal refusal : new Warp.Refusal[] {Warp.Refusal.LANE_NOT_READ, Warp.Refusal.NO_WARP_READING,
                Warp.Refusal.ALREADY_THERE, Warp.Refusal.NO_INTERCEPT_ROUTE}) {
            assertFalse(refusal.overridable(), refusal.name());
            assertFalse(refusal.text().isEmpty());
            assertFalse(refusal.fix().isEmpty());
        }
    }

    /**
     * Transwarp's speed is read from the whole lane's length (ADR-0185), not from what is left of it: a ship that
     * dropped out half way down a 12 light-year lane still flies the rest at the long lane's speed, so her earliest
     * arrival must be counted at it too, or "at least" would promise more than is sure.
     */
    @Test
    void aResumedTranswarpLaneIsFlownAtTheWholeLanesSpeed() {
        double twelve = 12.0 * NavigationChartsParser.METRES_PER_LIGHT_YEAR;
        WarpIntercept.Her her = WarpIntercept.her(capital(Warp.Kind.TRANSWARP, true), twelve / 2, twelve, 200,
                30.0);
        long transit = Math.max(120L, Math.round(6.0 * 30.0
                / (WarpFactors.speed(WarpFactors.top(ComponentGrade.CAPITAL)) * 2.0) * 20));
        assertEquals(transit, her.arrivalTicks(), "six light-years left, at a twelve light-year lane's speed");
    }

    /**
     * A route of several warps: each later one is flown by her own drive's functions, from an empty field (ENGAGE
     * spends it) charged at full power, after the tick ARM's checks take, through her spin-up and at her factor. A jump
     * within one system lasts its floor however short it is.
     */
    @Test
    void everyLaterWarpIsChargedSpunUpAndFlownByHerOwnDrive() {
        WarpDriveModel drive = new WarpDriveModel(4, 0, 100_000, 40_000, Optional.of(ComponentGrade.STANDARD),
                WarpDriveModel.REFERENCE_MASS_KILOGRAMS, 30.0, Warp.Kind.NORMAL, 5);
        double jump = 2.0e9;
        long lane = 1 + ceil(drive.requiredWattTicks(FOUR_LIGHT_YEARS), drive.chargeWatts()) + 60
                + drive.transitTicks(FOUR_LIGHT_YEARS, FOUR_LIGHT_YEARS);
        long system = 1 + ceil(drive.requiredWattTicks(jump), drive.chargeWatts()) + 60
                + Math.max(drive.transitTicks(jump, jump), 400);
        assertTrue(drive.transitTicks(jump, jump) < 400, "the jump is shorter than its floor");
        assertEquals(lane + system, WarpIntercept.laterWarpTicks(drive, 60, 400, List.of(
                new WarpIntercept.LaterWarp(FOUR_LIGHT_YEARS, false), new WarpIntercept.LaterWarp(jump, true))));
        assertEquals(0, WarpIntercept.laterWarpTicks(drive, 60, 400, List.of()), "one warp: nothing later");
    }

    /**
     * Every warp of her route is in her time, and how many times she stops on the way is told: there her crew slow her
     * and arm again, which nothing can time, so the lead is not one she is sure of.
     */
    @Test
    void aRouteWithStopsCountsEveryWarpAndSaysHowManyStops() {
        WarpIntercept.Her her = new WarpIntercept.Her(10_000, false);
        WarpIntercept.Solve solve = WarpIntercept.solve(her, VAEL, Optional.of(SOL), 300, 200, 800, 2_500, 2);
        assertEquals(3_800, solve.yourArrivalTicks());
        assertEquals(6_200, solve.marginTicks());
        assertEquals(2, solve.stops());
        assertEquals(0, WarpIntercept.solve(her, VAEL, Optional.of(SOL), 300, 200, 800).stops(), "one warp: none");
        assertEquals(0, WarpIntercept.Solve.refusedFor(Warp.Refusal.NO_INTERCEPT_ROUTE).stops());
    }

    /**
     * A ship moving faster than a bubble forms at (40 m/s) charges her field as she slows, but cannot spin up until
     * her crew have slowed her, which nothing can time. Her time is then only the soonest she could arrive, so no lead
     * is claimed. It is not a stop on the way: she has not left yet, and the route has none.
     */
    @Test
    void aShipTooFastToGoClaimsNoLead() {
        WarpIntercept.Her her = new WarpIntercept.Her(10_000, true);
        WarpIntercept.Solve fast = WarpIntercept.solve(her, VAEL, Optional.of(SOL), 300, 200, 800, 0, 0, true);
        assertTrue(fast.reachable(), "her course is still planned and armed");
        assertTrue(fast.slowFirst());
        assertEquals(0, fast.stops(), "slowing before she goes is not a stop on the way");
        assertEquals(1_300, fast.yourArrivalTicks(), "the soonest: slowed while her field charges");
        assertFalse(fast.sure(), "no lead is claimed");
        WarpIntercept.Solve slow = WarpIntercept.solve(her, VAEL, Optional.of(SOL), 300, 200, 800, 0, 0, false);
        assertTrue(slow.sure(), "one warp, slow enough, her time read exactly: the lead is sure");
        assertFalse(WarpIntercept.solve(her, VAEL, Optional.of(SOL), 300, 200, 800, 900, 1, false).sure(),
                "a stop on the way claims none either");
        assertFalse(WarpIntercept.Solve.refusedFor(Warp.Refusal.NO_INTERCEPT_ROUTE).slowFirst());
        assertFalse(WarpIntercept.Solve.refusedFor(Warp.Refusal.NO_INTERCEPT_ROUTE).sure());
        assertTrue(WarpIntercept.mustSlowFirst(40.5, 40.0));
        assertFalse(WarpIntercept.mustSlowFirst(40.0, 40.0), "at the limit a bubble still forms");
    }

    private static long ceil(long numerator, long denominator) {
        return (numerator + denominator - 1) / denominator;
    }
}
