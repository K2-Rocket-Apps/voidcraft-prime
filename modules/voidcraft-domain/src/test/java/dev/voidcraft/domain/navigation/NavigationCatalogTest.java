package dev.voidcraft.domain.navigation;

import static dev.voidcraft.domain.navigation.NavigationFixtures.BARNARD;
import static dev.voidcraft.domain.navigation.NavigationFixtures.BUBBLE;
import static dev.voidcraft.domain.navigation.NavigationFixtures.CENTAURI;
import static dev.voidcraft.domain.navigation.NavigationFixtures.EARTH;
import static dev.voidcraft.domain.navigation.NavigationFixtures.EARTH_LOW;
import static dev.voidcraft.domain.navigation.NavigationFixtures.GALAXY;
import static dev.voidcraft.domain.navigation.NavigationFixtures.HOME;
import static dev.voidcraft.domain.navigation.NavigationFixtures.LUNA;
import static dev.voidcraft.domain.navigation.NavigationFixtures.LUNA_LOW;
import static dev.voidcraft.domain.navigation.NavigationFixtures.SOL;
import static dev.voidcraft.domain.navigation.NavigationFixtures.TESSALY;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.space.CelestialRegistry;
import dev.voidcraft.model.celestial.CelestialKey;
import dev.voidcraft.model.navigation.ChartLevel;
import dev.voidcraft.model.navigation.Destination;
import dev.voidcraft.model.navigation.DestinationTier;
import dev.voidcraft.model.planet.PlanetRegion;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** ADR-0169 D1, D2: the hierarchy, validated against itself and the registry. */
class NavigationCatalogTest {

    private static NavigationCatalog build(NavigationCharts charts, CelestialRegistry registry) {
        return NavigationCatalog.build(charts, registry, NavigationCatalog.empty());
    }

    @Test
    @DisplayName("Galaxy > Region > Sol > Earth > Luna > Lunar orbit, and Earth > low orbit > Home Chart")
    void theWholeHierarchyWithEarthAndItsMoon() {
        NavigationCatalog catalog = build(NavigationFixtures.charts(), NavigationFixtures.registry(true));
        assertEquals(List.of(), catalog.refusals(), "the fixture is clean");
        assertEquals(List.of(GALAXY, BUBBLE, SOL, EARTH, LUNA), catalog.ancestorsOf(LUNA_LOW));
        assertEquals(List.of(GALAXY, BUBBLE, SOL, EARTH, EARTH_LOW), catalog.ancestorsOf(HOME));
        assertEquals(DestinationTier.BODY, catalog.destination(LUNA).orElseThrow().tier());
        assertEquals(EARTH, catalog.destination(LUNA).orElseThrow().parent().orElseThrow(),
                "the Moon nests under the planet it orbits");
        Destination lunarOrbit = catalog.destination(LUNA_LOW).orElseThrow();
        assertEquals(LUNA, lunarOrbit.celestialBody(), "an orbit's body is resolved from its parent");
        assertEquals(PlanetRegion.LOW_ORBIT, lunarOrbit.band().orElseThrow());
        assertEquals(EARTH, catalog.destination(HOME).orElseThrow().celestialBody());
        assertEquals(SOL, catalog.systemOf(HOME).orElseThrow());
        assertEquals(SOL, catalog.systemOf(LUNA).orElseThrow());
        assertTrue(catalog.bodiesIn(SOL).containsAll(List.of(EARTH, LUNA)), "a moon is a body of its system");
        assertEquals(List.of(GALAXY), catalog.roots());
    }

    @Test
    @DisplayName("a registry body the charts do not name is derived under its orbit parent, uncharted")
    void derivedFromTheRegistry() {
        NavigationCatalog catalog = build(NavigationFixtures.charts(), NavigationFixtures.registry(true));
        Destination tessaly = catalog.destination(TESSALY).orElseThrow();
        assertEquals(CENTAURI, tessaly.parent().orElseThrow());
        assertEquals("Tessaly", tessaly.name());
        assertEquals(ChartLevel.UNCHARTED, tessaly.publicLevel());
    }

    @Test
    @DisplayName("charts naming a body the registry lacks are refused with their whole subtree, by name")
    void aMissingBodyTakesItsSubtree() {
        NavigationCatalog catalog = build(NavigationFixtures.charts(), NavigationFixtures.registry(false));
        Set<CelestialKey> refused = catalog.refusals().stream().map(NavigationCatalog.Refusal::key)
                .collect(Collectors.toSet());
        assertEquals(Set.of(LUNA, LUNA_LOW), refused);
        assertTrue(catalog.refusals().get(0).reason().contains("no such body"), catalog.refusals().toString());
        assertTrue(catalog.destination(LUNA).isEmpty());
        assertTrue(catalog.destination(EARTH).isPresent(), "nothing else is touched");
    }

    @Test
    @DisplayName("a moon under the wrong parent, a site under upper orbit and a lane to a planet are refused")
    void mismatchesAreRefused() {
        String bad = NavigationFixtures.CHARTS
                .replace("\"tier\": \"body\", \"parent\": \"voidcraft:sol/earth\", \"name\": \"Luna\"",
                        "\"tier\": \"body\", \"parent\": \"voidcraft:sol\", \"name\": \"Luna\"")
                .replace("\"parent\": \"voidcraft:sol/earth/orbit/low\", \"name\": \"Home Chart\"",
                        "\"parent\": \"voidcraft:sol/earth/orbit/upper\", \"name\": \"Home Chart\"")
                .replace("\"from\": \"voidcraft:sol\", \"to\": \"voidcraft:barnard\"",
                        "\"from\": \"voidcraft:sol\", \"to\": \"voidcraft:sol/mars\"");
        NavigationCatalog catalog = build(NavigationChartsParser.parse(bad, "bad"), NavigationFixtures.registry(true));
        String refusals = catalog.refusals().toString();
        assertTrue(refusals.contains("sol/earth/luna, reason=it does not orbit voidcraft:sol"), refusals);
        assertTrue(refusals.contains("sol/earth/site/home, reason=a surface target is reached from low orbit"),
                refusals);
        assertTrue(refusals.contains("lane/sol-barnard, reason=voidcraft:sol/mars is not a system"), refusals);
    }

    @Test
    @DisplayName("a rebuild that changes nothing keeps the revision; a change makes a new one")
    void revisionsTrackContent() {
        CelestialRegistry registry = NavigationFixtures.registry(true);
        NavigationCatalog first = build(NavigationFixtures.charts(), registry);
        NavigationCatalog same = NavigationCatalog.build(NavigationFixtures.charts(), registry, first);
        assertEquals(first.revision(), same.revision());
        assertEquals(1L, first.revision());
        NavigationCatalog changed = NavigationCatalog.build(NavigationChartsParser.parse(
                NavigationFixtures.CHARTS.replace("\"Barnard's Star\"", "\"Barnard\""), "edit"), registry, same);
        assertEquals(2L, changed.revision());
        assertNotEquals(first.fingerprint(), changed.fingerprint());
        NavigationCatalog lost = NavigationCatalog.build(NavigationFixtures.charts(),
                NavigationFixtures.registry(false), changed);
        assertEquals(3L, lost.revision(), "a registry update that removes a body is a new revision");
    }

    @Test
    @DisplayName("lanes are indexed both ways and only between systems")
    void lanesBothWays() {
        NavigationCatalog catalog = build(NavigationFixtures.charts(), NavigationFixtures.registry(true));
        assertEquals(5, catalog.lanes().size());
        assertTrue(catalog.lanesOf(BARNARD).stream().anyMatch(lane -> lane.otherEnd(BARNARD).equals(SOL)));
        assertFalse(catalog.lanesOf(EARTH).iterator().hasNext());
        assertTrue(catalog.extentOf(SOL) > 2_279_000.0, "Sol reaches past Mars: " + catalog.extentOf(SOL));
    }
}
