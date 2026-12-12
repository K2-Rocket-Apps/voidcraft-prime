package dev.voidcraft.domain.navigation;

import static dev.voidcraft.domain.navigation.NavigationFixtures.BARNARD;
import static dev.voidcraft.domain.navigation.NavigationFixtures.BARNARD_VAEL;
import static dev.voidcraft.domain.navigation.NavigationFixtures.CENTAURI;
import static dev.voidcraft.domain.navigation.NavigationFixtures.CENTAURI_BARNARD;
import static dev.voidcraft.domain.navigation.NavigationFixtures.EARTH;
import static dev.voidcraft.domain.navigation.NavigationFixtures.EARTH_LOW;
import static dev.voidcraft.domain.navigation.NavigationFixtures.HOME;
import static dev.voidcraft.domain.navigation.NavigationFixtures.LUNA;
import static dev.voidcraft.domain.navigation.NavigationFixtures.LUNA_LOW;
import static dev.voidcraft.domain.navigation.NavigationFixtures.LY;
import static dev.voidcraft.domain.navigation.NavigationFixtures.MARS;
import static dev.voidcraft.domain.navigation.NavigationFixtures.SHIP;
import static dev.voidcraft.domain.navigation.NavigationFixtures.SOL;
import static dev.voidcraft.domain.navigation.NavigationFixtures.SOL_BARNARD;
import static dev.voidcraft.domain.navigation.NavigationFixtures.SOL_CENTAURI;
import static dev.voidcraft.domain.navigation.NavigationFixtures.TESSALY;
import static dev.voidcraft.domain.navigation.NavigationFixtures.VAEL;
import static dev.voidcraft.domain.navigation.NavigationFixtures.key;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.celestial.CelestialKey;
import dev.voidcraft.model.navigation.ChartLevel;
import dev.voidcraft.model.navigation.DistanceFrame;
import dev.voidcraft.model.navigation.LegMode;
import dev.voidcraft.model.navigation.RouteFault;
import dev.voidcraft.model.navigation.RouteLeg;
import dev.voidcraft.model.navigation.RoutePlan;
import dev.voidcraft.model.navigation.RoutePreference;
import dev.voidcraft.model.planet.CubeFace;
import dev.voidcraft.model.planet.PlanetRegion;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** ADR-0169 D5's golden routes over the Sol-like fixture. */
class RoutePlannerTest {

    private final NavigationFixtures.Rig rig = new NavigationFixtures.Rig();

    private RoutePlan plan(CelestialKey destination, RoutePreference preference) {
        RoutePlanner.Result result = rig.service.plan(SHIP, destination, preference);
        assertTrue(result.plan().isPresent(), "no route to " + destination + ": " + result.fault());
        return result.plan().get();
    }

    private RouteFault fault(CelestialKey destination) {
        return rig.service.plan(SHIP, destination, RoutePreference.FASTEST).fault().orElseThrow();
    }

    private static List<CelestialKey> stops(RoutePlan plan) {
        return plan.legs().stream().map(RouteLeg::to).toList();
    }

    private static List<LegMode> modes(RoutePlan plan) {
        return plan.legs().stream().map(RouteLeg::mode).toList();
    }

    @Test
    @DisplayName("from beside Earth to the Home Chart: insertion, change to low orbit, descent to the site")
    void earthToItsSurface() {
        rig.placeNear(SHIP, EARTH, 1_000);
        RoutePlan plan = plan(HOME, RoutePreference.FASTEST);
        assertEquals(List.of(EARTH, EARTH_LOW, HOME), stops(plan));
        assertEquals(List.of(LegMode.SUBLIGHT, LegMode.ORBIT_INSERTION, LegMode.DESCENT), modes(plan));
        RouteLeg approach = plan.legs().get(0);
        assertEquals(DistanceFrame.WORLD_METRES, approach.frame());
        assertEquals(1_000.0, approach.distanceMetres(), 1e-6, "a kilometre outside Earth's arrival radius");
        assertEquals(5L, approach.estimatedSeconds(), "1 km at 200 m/s");
        RouteLeg insertion = plan.legs().get(1);
        assertEquals(200_000.0 - (145_000.0 + 14_500.0), insertion.distanceMetres(), 1e-6);
        assertEquals(PlanetRegion.LOW_ORBIT, insertion.band().orElseThrow());
        RouteLeg descent = plan.legs().get(2);
        assertEquals(14_500.0, descent.distanceMetres(), 1e-6);
        assertEquals(145L + 30L, descent.estimatedSeconds(), "14.5 km at 100 m/s and a capture's 30 s");
        assertEquals(CubeFace.POS_Y, descent.site().orElseThrow().face());
        assertFalse(plan.warpRequired());
    }

    @Test
    @DisplayName("Earth to the Moon: one sublight leg between two nested bodies, then into lunar orbit")
    void earthToTheMoon() {
        rig.placeNear(SHIP, EARTH, 0);
        RoutePlan plan = plan(LUNA_LOW, RoutePreference.FASTEST);
        assertEquals(List.of(LUNA, LUNA_LOW), stops(plan));
        assertEquals(EARTH, ((RouteOrigin.InSpace) rig.where.get(SHIP)).atBody().orElseThrow(),
                "on Earth's arrival radius, she is at Earth");
        assertEquals(260_000.0 - 45_000.0, plan.legs().get(0).distanceMetres(), 1e-3,
                "from a body: centre to centre (the Moon's 2.6e10 m orbit at 1:100,000) less the Moon's arrival");
        assertEquals(RouteFault.ALREADY_THERE, fault(EARTH));
        assertTrue(plan.legs().get(1).features().isEmpty(),
                "the lunar minefield is hidden: surveyed or not, nothing discloses it");
    }

    @Test
    @DisplayName("Sol to Barnard's Star: FASTEST takes the direct lane through the shear, SAFEST goes by Centauri")
    void fastestAgainstSafest() {
        rig.placeNear(SHIP, EARTH, 0);
        RoutePlan fastest = plan(BARNARD, RoutePreference.FASTEST);
        assertEquals(List.of(BARNARD), stops(fastest));
        RouteLeg direct = fastest.legs().get(0);
        assertEquals(LegMode.WARP, direct.mode());
        assertEquals(SOL_BARNARD, direct.lane().orElseThrow());
        assertEquals(DistanceFrame.CELESTIAL_METRES, direct.frame());
        double ly = Math.sqrt(0.06 * 0.06 + 1.5 * 1.5 + 5.77 * 5.77);
        assertEquals(ly * LY, direct.distanceMetres(), LY * 1e-9, "the lane spans the systems' registry origins");
        assertEquals((long) Math.ceil(ly * 30.0) + 20L, direct.estimatedSeconds(), "30 s a light-year and a spool");
        assertEquals(ly * 2.0e9, direct.estimatedEnergyJoules().orElseThrow(), 1.0);
        assertTrue(direct.warpRequired());
        assertEquals(1, direct.knownFeatures(), "the shear is charted on the lane");

        RoutePlan safest = plan(BARNARD, RoutePreference.SAFEST);
        assertEquals(List.of(CENTAURI, BARNARD), stops(safest));
        assertEquals(List.of(SOL_CENTAURI, CENTAURI_BARNARD),
                safest.legs().stream().map(leg -> leg.lane().orElseThrow()).toList());
        assertEquals(1, safest.suspectedFeatures(), "the radiation belt is suspected, not identified");
        assertTrue(safest.estimatedSeconds() > fastest.estimatedSeconds(), "the careful way is the slow one");
        assertTrue(fastest.digest() != safest.digest());
    }

    @Test
    @DisplayName("Vael, behind a collapsed corridor and an uncharted lane, is NO_ROUTE until Barnard is surveyed")
    void disconnectedUntilSurveyed() {
        rig.placeNear(SHIP, EARTH, 0);
        assertEquals(RouteFault.UNKNOWN_DESTINATION, fault(VAEL), "nobody has charted Vael yet");
        rig.service.survey(SHIP);
        assertEquals(ChartLevel.CHARTED, rig.service.knowledge().levelOf(SHIP,
                rig.service.catalog().destination(VAEL).orElseThrow()), "Sol's survey charts the lane's far end");
        assertEquals(RouteFault.NO_ROUTE, fault(VAEL), "the only charted lane is blocked by a known obstacle");
        rig.placeNear(SHIP, rig.service.catalog().destination(BARNARD).orElseThrow().key(), 0);
        rig.service.survey(SHIP);
        RoutePlan plan = plan(VAEL, RoutePreference.FASTEST);
        assertEquals(List.of(BARNARD_VAEL), plan.legs().stream().map(leg -> leg.lane().orElseThrow()).toList());
        assertEquals(ChartLevel.CHARTED, plan.legs().get(0).knowledge(), "charted, not surveyed");
        assertTrue(plan.legs().get(0).features().isEmpty(), "the minefield is hidden and the lane unsurveyed");
    }

    @Test
    @DisplayName("an uncharted place and one that does not exist are the same fault")
    void unknownIsUnknown() {
        rig.placeNear(SHIP, EARTH, 0);
        assertEquals(RouteFault.UNKNOWN_DESTINATION, fault(TESSALY), "derived from the registry, uncharted");
        assertEquals(RouteFault.UNKNOWN_DESTINATION, fault(key("nowhere")));
        assertEquals(RouteFault.UNKNOWN_DESTINATION, fault(NavigationFixtures.BUBBLE), "a region is not a place");
        assertEquals(RouteFault.ALREADY_THERE, fault(SOL));
        rig.where.clear();
        assertEquals(RouteFault.NO_ORIGIN, fault(MARS), "a ship nowhere routes nowhere");
    }

    @Test
    @DisplayName("from Earth's surface: ascent to low orbit, then on to Mars by an in-system jump")
    void fromTheSurface() {
        rig.where.put(SHIP, new RouteOrigin.OnSurface(EARTH));
        RoutePlan plan = plan(MARS, RoutePreference.FASTEST);
        assertEquals(List.of(LegMode.ASCENT, LegMode.ORBIT_DEPARTURE, LegMode.SYSTEM_WARP), modes(plan));
        assertEquals(List.of(EARTH_LOW, EARTH, MARS), stops(plan));
        assertEquals(ChartLevel.CHARTED, plan.legs().get(2).knowledge());
        assertTrue(plan.legs().get(2).features().isEmpty(),
                "Mars is only charted, so even that its dust storms are suspected is not disclosed yet");
        assertEquals(Optional.empty(), plan.legs().get(0).from(), "the first leg starts where she is");
    }
}
