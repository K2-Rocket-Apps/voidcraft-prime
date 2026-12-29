package dev.voidcraft.bootstrap.warp;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.celestial.CelestialKey;
import dev.voidcraft.model.navigation.ChartLevel;
import dev.voidcraft.model.navigation.DistanceFrame;
import dev.voidcraft.model.navigation.LegMode;
import dev.voidcraft.model.navigation.RouteLeg;
import dev.voidcraft.model.navigation.SurfaceSite;
import dev.voidcraft.model.planet.CubeFace;
import dev.voidcraft.model.planet.PlanetRegion;
import dev.voidcraft.model.planet.PlanetTransition;
import dev.voidcraft.model.space.WorldPoint;
import java.util.List;
import java.util.Optional;
import java.util.OptionalDouble;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** The owner's 2026-11-23 request: an in-system jump drops out beside its planet and goes on into its orbit. */
class WarpSystemJumpTest {

    private static final CelestialKey EARTH = new CelestialKey("voidcraft", "sol/earth");
    private static final CelestialKey LOW = new CelestialKey("voidcraft", "sol/earth/orbit/low");
    private static final CelestialKey HOME = new CelestialKey("voidcraft", "sol/earth/site/home");

    private static RouteLeg leg(LegMode mode, CelestialKey to, Optional<PlanetRegion> band,
            Optional<SurfaceSite> site) {
        return new RouteLeg(Optional.empty(), to, mode, Optional.empty(), DistanceFrame.WORLD_METRES, 1000.0, 10,
                OptionalDouble.empty(), mode.warp(), ChartLevel.SURVEYED, List.of(), band, site);
    }

    @Test
    @DisplayName("she drops out ahead of a moving planet, on its orbit, at the distance asked")
    void dropsOutAheadOfTheBody() {
        WorldPoint body = new WorldPoint(1_000_000, 0, 0);
        WorldPoint later = new WorldPoint(1_000_000, 0, 7_800);
        WorldPoint at = WarpRuntime.systemArrival(body, later, new WorldPoint(0, 0, 0), 180_000);
        assertEquals(1_000_000, at.x(), 1e-6);
        assertEquals(180_000, at.z(), 1e-6, "ahead along its motion, so it comes to her");
        assertEquals(WarpRuntime.CORRIDOR_Y, at.y(), 1e-9);
    }

    @Test
    @DisplayName("ADR-0181 D6: a jump to an enterable body drops out beyond its capture cube's corners and a lead"
            + " of its own travel, never inside the line")
    void aJumpToAnEnterableBodyDropsOutBeyondItsCaptureCube() {
        // Earth: 191.4 km inscribed, moving 783 m/s; the chart's own 180 km would be inside the cube.
        double earth = WarpRuntime.captureDropDistance(180_000, 191_400, 783);
        assertEquals(191_400 * Math.sqrt(3) + 20 * 783, earth, 1e-6);
        assertTrue(earth > 191_400 * Math.sqrt(3), "beyond every corner of the turning cube");
        // Luna: a 1.32 km line closing at 1.7 km/s gets 20 s of its travel to arm and fence, not the chart's 7.2 km.
        double luna = WarpRuntime.captureDropDistance(0.9 * 8_000, 1_320, 1_706);
        assertEquals(1_320 * Math.sqrt(3) + 20 * 1_706, luna, 1e-6);
        // A body that barely moves still gets the 2 km lead; a chart distance beyond all of it is kept.
        assertEquals(500 * Math.sqrt(3) + 2_000, WarpRuntime.captureDropDistance(0, 500, 1), 1e-6);
        assertEquals(900_000, WarpRuntime.captureDropDistance(900_000, 191_400, 783), 1e-6);
    }

    @Test
    @DisplayName("a body at rest is approached from the side she came from")
    void approachesAStillBodyFromHerSide() {
        WorldPoint body = new WorldPoint(1_000_000, 0, 0);
        WorldPoint at = WarpRuntime.systemArrival(body, body, new WorldPoint(0, 0, 0), 100_000);
        assertEquals(900_000, at.x(), 1e-6);
        assertEquals(0, at.z(), 1e-6);
    }

    @Test
    @DisplayName("a route on into the body's orbit asks for the entry, at the site it descends to")
    void entryAfterTheJump() {
        SurfaceSite site = new SurfaceSite(CubeFace.POS_Y, 60_000, -60_000);
        var entry = WarpPlanetEntry.entryAfter(List.of(leg(LegMode.SYSTEM_WARP, EARTH, Optional.empty(),
                Optional.empty()), leg(LegMode.ORBIT_INSERTION, LOW, Optional.of(PlanetRegion.LOW_ORBIT),
                Optional.empty()), leg(LegMode.DESCENT, HOME, Optional.empty(), Optional.of(site))), EARTH)
                .orElseThrow();
        assertEquals(PlanetTransition.Intent.ENTER_ORBIT, entry.intent());
        assertEquals(EARTH, entry.body());
        assertEquals(new PlanetTransition.Target(CubeFace.POS_Y, 60_000, -60_000), entry.target().orElseThrow());

        var beneath = WarpPlanetEntry.entryAfter(List.of(leg(LegMode.SYSTEM_WARP, EARTH, Optional.empty(),
                Optional.empty()), leg(LegMode.ORBIT_INSERTION, LOW, Optional.of(PlanetRegion.LOW_ORBIT),
                Optional.empty())), EARTH).orElseThrow();
        assertTrue(beneath.target().isEmpty(), "no site: the point beneath her");
    }

    @Test
    @DisplayName("Luna or Mars picked itself, not its orbit: she still goes on into its orbit, above the point beneath")
    void aRouteThatStopsAtThePlanetEntersItsOrbit() {
        for (String path : List.of("sol/earth/luna", "sol/mars")) {
            CelestialKey body = new CelestialKey("voidcraft", path);
            var entry = WarpPlanetEntry.entryAfter(List.of(leg(LegMode.SYSTEM_WARP, body, Optional.empty(),
                    Optional.empty())), body);
            assertTrue(entry.isPresent(), "the pilot who warps to " + path + " is taken into its orbit");
            assertEquals(PlanetTransition.Intent.ENTER_ORBIT, entry.orElseThrow().intent());
            assertEquals(body, entry.orElseThrow().body());
            assertTrue(entry.orElseThrow().target().isEmpty(), "no site: the point beneath her");
        }
    }

    @Test
    @DisplayName("a route that no longer jumps to the planet she reached asks for nothing")
    void noEntryForAnotherRoute() {
        CelestialKey mars = new CelestialKey("voidcraft", "sol/mars");
        assertTrue(WarpPlanetEntry.entryAfter(List.of(leg(LegMode.SYSTEM_WARP, mars, Optional.empty(),
                Optional.empty())), EARTH).isEmpty());
    }
}
