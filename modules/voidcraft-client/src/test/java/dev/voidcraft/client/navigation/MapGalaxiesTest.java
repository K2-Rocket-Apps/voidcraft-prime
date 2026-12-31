package dev.voidcraft.client.navigation;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.contract.navigation.NavMapRequest;
import dev.voidcraft.contract.navigation.NavMapView;
import dev.voidcraft.model.celestial.CelestialKey;
import dev.voidcraft.model.navigation.ChartLevel;
import dev.voidcraft.model.navigation.DestinationTier;
import dev.voidcraft.model.warp.Warp;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;

/** ADR-0194: the galaxies on the star map, the lane between them and the words of that level. */
class MapGalaxiesTest {

    private static final CelestialKey HOME = new CelestialKey("voidcraft", "milky_way");
    private static final CelestialKey ANDROMEDA = new CelestialKey("voidcraft", "andromeda");

    @Test
    void aGalaxyIsASpiralOfItsOwnThatStaysInItsPlace() {
        List<MapGalaxies.Dot> home = MapGalaxies.dots(HOME);
        assertSame(home, MapGalaxies.dots(HOME), "made once, not every frame");
        assertNotEquals(home, MapGalaxies.dots(ANDROMEDA));
        for (CelestialKey key : List.of(HOME, ANDROMEDA, new CelestialKey("myserver", "triangulum"))) {
            List<MapGalaxies.Dot> dots = MapGalaxies.dots(key);
            assertTrue(dots.size() >= 60 && dots.size() <= 160, key + " has " + dots.size());
            long inner = 0;
            for (MapGalaxies.Dot dot : dots) {
                double r = Math.hypot(dot.x(), dot.y());
                assertTrue(r <= 1.0 && dot.light() > 0 && dot.light() <= 1, dot.toString());
                inner += r < 0.5 ? 1 : 0;
            }
            // A quarter of the disc's face holds clearly more than a quarter of its stars.
            assertTrue(inner > dots.size() * 0.4, key + " " + inner + " of " + dots.size());
        }
    }

    /** Its clouds are what makes the arms read, so every arm needs its share of them. */
    @Test
    void everyArmHasClouds() {
        for (CelestialKey key : List.of(HOME, ANDROMEDA)) {
            int arms = MapGalaxies.look(key).arms();
            int[] clouds = new int[arms];
            for (int i = 0; i < MapGalaxies.dots(key).size(); i++) {
                clouds[i % arms] += MapGalaxies.cloud(i) ? 1 : 0;
            }
            for (int each : clouds) {
                assertTrue(each >= 6, key + " " + java.util.Arrays.toString(clouds));
            }
        }
    }

    @Test
    void theTwoAreToldApartByColour() {
        assertNotEquals(MapGalaxies.look(HOME).core(), MapGalaxies.look(ANDROMEDA).core());
        assertNotEquals(MapGalaxies.look(HOME).arm(), MapGalaxies.look(ANDROMEDA).arm());
    }

    @Test
    void aLaneOnlyTranswarpFliesHasItsOwnColour() {
        assertEquals(0x123456, MapGalaxies.laneRgb(lane(Optional.empty()), 0x123456));
        assertEquals(MapGalaxies.TRANSWARP, MapGalaxies.laneRgb(lane(Optional.of(Warp.Kind.TRANSWARP)), 0x123456));
    }

    private static NavMapView.MapLane lane(Optional<Warp.Kind> drive) {
        return new NavMapView.MapLane(0, 1, ChartLevel.CHARTED, false, drive);
    }

    @Test
    void knownSpaceIsNotCalledAGalaxy() {
        assertEquals("EVERY GALAXY CHARTED", MapGalaxies.titleWords(new NavMapView.Place(NavMapRequest.KNOWN_SPACE,
                DestinationTier.GALAXY, "Known Space", ChartLevel.CHARTED), "GALAXY", "charted, not surveyed"));
        assertEquals("GALAXY  \u2022  CHARTED, NOT SURVEYED", MapGalaxies.titleWords(new NavMapView.Place(ANDROMEDA,
                DestinationTier.GALAXY, "Andromeda", ChartLevel.CHARTED), "GALAXY", "charted, not surveyed"));
    }

    @Test
    void knownSpaceIsNotMeasuredFromAPlace() {
        assertEquals("every galaxy she has charted, in light-years", MapGalaxies.scaleWords(
                new NavMapView.Place(NavMapRequest.KNOWN_SPACE, DestinationTier.GALAXY, "Known Space",
                        ChartLevel.CHARTED)));
        assertEquals("light-years from Andromeda", MapGalaxies.scaleWords(
                new NavMapView.Place(ANDROMEDA, DestinationTier.GALAXY, "Andromeda", ChartLevel.CHARTED)));
    }
}
