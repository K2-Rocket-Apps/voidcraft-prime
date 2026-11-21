package dev.voidcraft.domain.navigation;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.space.CelestialRegistry;
import dev.voidcraft.domain.space.RegistryLimits;
import dev.voidcraft.model.celestial.CelestialBody;
import dev.voidcraft.model.celestial.CelestialKey;
import dev.voidcraft.model.celestial.CelestialKind;
import dev.voidcraft.model.celestial.CelestialPoint;
import dev.voidcraft.model.celestial.OrbitElements;
import dev.voidcraft.model.celestial.SystemDescriptor;
import dev.voidcraft.model.navigation.ChartLevel;
import dev.voidcraft.model.navigation.RoutePreference;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.SectorIndex;
import dev.voidcraft.model.space.WorldPoint;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.Random;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * ADR-0169 D8's large-catalog measurement: the registry at its caps (512 systems, 8,192 bodies), each body with two
 * orbits and each planet a surface site, so the catalog holds about 24,000 candidate destinations against its cap
 * of 16,384, and 2,048 lanes. It asserts the bounds (the cap refuses by name, a query never expands more than its
 * budget, every query answers) and prints the timings, which are a container's shape and not a gate.
 */
class NavigationLargeCatalogTest {

    @Test
    @DisplayName("a capped catalog builds, refuses the overflow by name, and answers every query within budget")
    void largeCatalog() {
        RegistryLimits limits = RegistryLimits.standard();
        CelestialRegistry registry = new CelestialRegistry(limits);
        StringBuilder charts = new StringBuilder("""
                {"schema": 1, "default_region": "voidcraft:r", "destinations": [
                  {"id": "voidcraft:g", "tier": "galaxy", "name": "G", "centre_ly": [0, 0, 0], "public": "charted"},
                  {"id": "voidcraft:r", "tier": "region", "parent": "voidcraft:g", "name": "R",
                    "centre_ly": [0, 0, 0], "public": "charted"}
                """);
        int systems = 512;
        int bodiesPerSystem = 15;
        List<CelestialKey> systemKeys = new ArrayList<>();
        int sector = 0;
        for (int s = 0; s < systems; s++) {
            CelestialKey system = new CelestialKey("voidcraft", "s" + s);
            systemKeys.add(system);
            int x = sector % 13 - 6;
            int z = sector / 13 % 13 - 6;
            int y = sector / 169 - 6;
            sector++;
            CelestialPoint origin = NavigationFixtures.ly(s * 0.7, s % 7, s % 11);
            registry.defineSystem(new SystemDescriptor(system, origin, new SectorIndex(x, y, z), 100_000L))
                    .orElseThrow();
            registry.addBody(CelestialBody.anchored(system, CelestialKind.STAR, system, origin, 600_000_000L))
                    .orElseThrow();
            charts.append(",{\"id\": \"").append(system).append("\", \"tier\": \"system\", \"parent\": ")
                    .append("\"voidcraft:r\", \"name\": \"S").append(s).append("\", \"public\": \"surveyed\"}");
            for (int b = 0; b < bodiesPerSystem; b++) {
                CelestialKey body = new CelestialKey("voidcraft", "s" + s + "/b" + b);
                registry.addBody(CelestialBody.orbiting(body, CelestialKind.PLANET, system,
                        OrbitElements.flat(system, 1_000_000_000L * (b + 2), 6_000 + b, b), 1_000_000L))
                        .orElseThrow();
                charts.append(",{\"id\": \"").append(body).append("\", \"tier\": \"body\", \"parent\": \"")
                        .append(system).append("\", \"name\": \"B").append(b)
                        .append("\", \"arrival_radius_m\": 5000, \"public\": \"surveyed\"}");
                for (String band : List.of("upper", "low")) {
                    charts.append(",{\"id\": \"").append(body).append("/").append(band).append("\", \"tier\": ")
                            .append("\"orbit\", \"parent\": \"").append(body).append("\", \"name\": \"O\", ")
                            .append("\"band\": \"").append(band).append("_orbit\", \"altitude_m\": 1000, ")
                            .append("\"public\": \"surveyed\"}");
                }
            }
        }
        charts.append("], \"lanes\": [");
        Random random = new Random(42);
        for (int l = 0; l < 2_048; l++) {
            int a = l < systems - 1 ? l : random.nextInt(systems);
            int b = l < systems - 1 ? l + 1 : random.nextInt(systems);
            if (a == b) {
                b = (b + 1) % systems;
            }
            charts.append(l == 0 ? "" : ",").append("{\"id\": \"voidcraft:lane/").append(l).append("\", \"from\": \"")
                    .append(systemKeys.get(a)).append("\", \"to\": \"").append(systemKeys.get(b))
                    .append("\", \"public\": \"surveyed\"}");
        }
        charts.append("]}");
        NavigationCharts parsed = NavigationChartsParser.parse(charts.toString(), "large");
        assertEquals(List.of(), parsed.refusals());

        long buildStart = System.nanoTime();
        NavigationCatalog catalog = NavigationCatalog.build(parsed, registry, NavigationCatalog.empty());
        long buildMillis = (System.nanoTime() - buildStart) / 1_000_000;
        assertEquals(NavigationCatalog.MAX_DESTINATIONS, catalog.size(), "filled to the cap");
        List<NavigationCatalog.Refusal> lanesRefused = catalog.refusals().stream()
                .filter(refusal -> refusal.key().path().startsWith("lane/")).toList();
        List<NavigationCatalog.Refusal> destinationsRefused = catalog.refusals().stream()
                .filter(refusal -> !refusal.key().path().startsWith("lane/")).toList();
        assertTrue(destinationsRefused.stream().allMatch(refusal -> refusal.reason().contains("16384")
                || refusal.reason().contains("was refused")), destinationsRefused.subList(0, 3).toString());
        assertTrue(lanesRefused.stream().allMatch(refusal -> refusal.reason().contains("is not a system")));
        assertEquals(2 + systems + systems * bodiesPerSystem + systems * bodiesPerSystem * 2 - catalog.size(),
                destinationsRefused.size(), "everything over the cap is named, nothing dropped silently");
        assertEquals(2_048, catalog.lanes().size() + lanesRefused.size());

        NavigationKnowledge knowledge = new NavigationKnowledge();
        NavigationSpace space = NavigationSpace.of(registry, NavigationFixtures.LAYOUT);
        RoutePlanner planner = new RoutePlanner(catalog, knowledge, space, RouteCostModel.standard());
        ShipKey ship = new ShipKey(1);
        int queries = 300;
        long[] micros = new long[queries];
        int maxExpansions = 0;
        int answered = 0;
        for (int q = 0; q < queries + 50; q++) {
            CelestialKey from = systemKeys.get(random.nextInt(systems));
            CelestialKey to = new CelestialKey("voidcraft", "s" + random.nextInt(systems) + "/b"
                    + random.nextInt(bodiesPerSystem));
            if (catalog.destination(to).isEmpty()) {
                to = systemKeys.get(random.nextInt(systems));
            }
            WorldPoint at = space.worldPositionOf(from, 0).orElseThrow();
            Optional<RouteOrigin> origin = Optional.of(new RouteOrigin.InSpace(from, at));
            long start = System.nanoTime();
            RoutePlanner.Result result = planner.plan(ship, origin, to, RoutePreference.SAFEST, 0L);
            long took = (System.nanoTime() - start) / 1_000;
            if (q >= 50) {
                micros[q - 50] = took;
                maxExpansions = Math.max(maxExpansions, result.expansions());
                answered += result.plan().isPresent() || result.fault().isPresent() ? 1 : 0;
            }
            assertTrue(result.expansions() <= RoutePlanner.MAX_EXPANSIONS + 1);
        }
        assertEquals(queries, answered);
        Arrays.sort(micros);
        System.out.printf("issue-42-route catalog=%d lanes=%d refused=%d buildMs=%d queries=%d p50Us=%d p95Us=%d "
                        + "maxUs=%d maxExpansions=%d%n", catalog.size(), catalog.lanes().size(),
                catalog.refusals().size(), buildMillis, queries, micros[queries / 2], micros[queries * 95 / 100],
                micros[queries - 1], maxExpansions);
        assertTrue(knowledge.levelOf(ship, catalog.destination(systemKeys.get(0)).orElseThrow())
                == ChartLevel.SURVEYED);
    }
}
