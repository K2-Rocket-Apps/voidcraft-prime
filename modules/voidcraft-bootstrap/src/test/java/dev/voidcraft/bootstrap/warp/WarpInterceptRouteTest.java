package dev.voidcraft.bootstrap.warp;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.navigation.RoutePlanBook;
import dev.voidcraft.model.celestial.CelestialKey;
import dev.voidcraft.model.navigation.ChartLevel;
import dev.voidcraft.model.navigation.DistanceFrame;
import dev.voidcraft.model.navigation.LegMode;
import dev.voidcraft.model.navigation.RouteLeg;
import dev.voidcraft.model.navigation.RoutePlan;
import dev.voidcraft.model.navigation.RoutePreference;
import dev.voidcraft.model.ship.ShipKey;
import java.util.List;
import java.util.Optional;
import java.util.OptionalDouble;
import org.junit.jupiter.api.Test;

/**
 * ADR-0186: INTERCEPT confirms a route to the end of her lane before her ordinary ARM decides; when ARM refuses, the
 * crew's own course is what they had before, not one they never got to fly.
 */
class WarpInterceptRouteTest {

    private static final ShipKey SHIP = new ShipKey(4);

    private static RoutePlan to(String system) {
        CelestialKey end = new CelestialKey("voidcraft", "system/" + system);
        RouteLeg leg = new RouteLeg(Optional.empty(), end, LegMode.WARP,
                Optional.of(new CelestialKey("voidcraft", "lane/" + system)), DistanceFrame.CELESTIAL_METRES, 4.0e16,
                120, OptionalDouble.empty(), true, ChartLevel.CHARTED, List.of(), Optional.empty(),
                Optional.empty());
        return new RoutePlan(SHIP, end, RoutePreference.FASTEST, 1, 10, List.of(leg));
    }

    @Test
    void aRefusedInterceptLeavesTheCourseSheHad() {
        RoutePlanBook plans = new RoutePlanBook();
        plans.confirm(to("tau"), 10, 1);
        Optional<RoutePlanBook.Confirmed> before = plans.of(SHIP);
        plans.confirm(to("vael"), 20, 1);
        WarpRuntime.putBackRoute(plans, SHIP, before);
        assertEquals(to("tau"), plans.of(SHIP).orElseThrow().plan());
    }

    @Test
    void aRefusedInterceptLeavesNoCourseWhenSheHadNone() {
        RoutePlanBook plans = new RoutePlanBook();
        plans.confirm(to("vael"), 20, 1);
        WarpRuntime.putBackRoute(plans, SHIP, Optional.empty());
        assertTrue(plans.of(SHIP).isEmpty());
    }

    private static RouteLeg leg(LegMode mode, String to, double metres) {
        CelestialKey end = new CelestialKey("voidcraft", to);
        return new RouteLeg(Optional.empty(), end, mode, mode == LegMode.WARP
                ? Optional.of(new CelestialKey("voidcraft", "lane/" + to)) : Optional.empty(),
                mode == LegMode.WARP ? DistanceFrame.CELESTIAL_METRES : DistanceFrame.WORLD_METRES, metres, 120,
                OptionalDouble.empty(), mode.warp(), ChartLevel.CHARTED, List.of(), Optional.empty(), Optional.empty());
    }

    /**
     * Her lane's end two lanes away: the second warp is timed by her drive, and the stop between them is counted, for
     * there she drops out at speed and her crew slow her and arm again.
     */
    @Test
    void aSecondLaneIsALaterWarpAndAStop() {
        List<RouteLeg> legs = List.of(leg(LegMode.WARP, "system/tau", 4.0e16), leg(LegMode.WARP, "system/vael",
                3.0e16));
        WarpRuntime.Later later = WarpRuntime.later(legs, new CelestialKey("voidcraft", "system/tau"), each -> 1.0);
        assertEquals(List.of(new dev.voidcraft.domain.warp.WarpIntercept.LaterWarp(3.0e16, false)), later.warps());
        assertEquals(1, later.stops());
    }

    /** A jump within one system is read at its system's scale, as her drive reads it; a flown leg is a stop only. */
    @Test
    void aLaterJumpIsReadAtItsSystemsScaleAndAFlownLegIsOnlyAStop() {
        List<RouteLeg> legs = List.of(leg(LegMode.WARP, "system/tau", 4.0e16),
                leg(LegMode.SYSTEM_WARP, "body/tau-b", 2.0e6), leg(LegMode.SUBLIGHT, "body/tau-c", 5.0e4));
        WarpRuntime.Later later = WarpRuntime.later(legs, new CelestialKey("voidcraft", "system/tau"),
                each -> 1_000.0);
        assertEquals(List.of(new dev.voidcraft.domain.warp.WarpIntercept.LaterWarp(2.0e9, true)), later.warps());
        assertEquals(2, later.stops());
    }

    @Test
    void oneWarpHasNothingLater() {
        WarpRuntime.Later later = WarpRuntime.later(List.of(leg(LegMode.WARP, "system/vael", 4.0e16)),
                new CelestialKey("voidcraft", "system/vael"), each -> 1.0);
        assertEquals(List.of(), later.warps());
        assertEquals(0, later.stops());
    }
}
