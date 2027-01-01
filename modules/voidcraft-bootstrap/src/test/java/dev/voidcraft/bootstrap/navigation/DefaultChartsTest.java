package dev.voidcraft.bootstrap.navigation;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.bootstrap.space.SpaceContentFiles;
import dev.voidcraft.contract.navigation.NavMapCodec;
import dev.voidcraft.contract.navigation.NavMapRequest;
import dev.voidcraft.contract.navigation.NavMapView;
import dev.voidcraft.domain.navigation.NavigationCatalog;
import dev.voidcraft.domain.navigation.NavigationCharts;
import dev.voidcraft.domain.navigation.NavigationChartsParser;
import dev.voidcraft.domain.navigation.NavigationService;
import dev.voidcraft.domain.navigation.NavigationSpace;
import dev.voidcraft.domain.navigation.RouteCostModel;
import dev.voidcraft.domain.navigation.RouteOrigin;
import dev.voidcraft.domain.space.CelestialRegistry;
import dev.voidcraft.domain.space.RegistryLimits;
import dev.voidcraft.model.celestial.CelestialKey;
import dev.voidcraft.model.content.ContentContents;
import dev.voidcraft.model.navigation.ChartLevel;
import dev.voidcraft.model.navigation.DestinationTier;
import dev.voidcraft.model.navigation.KnowledgeState;
import dev.voidcraft.model.navigation.LegMode;
import dev.voidcraft.model.navigation.RoutePlan;
import dev.voidcraft.model.navigation.RoutePreference;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.SectorLayout;
import dev.voidcraft.model.space.WorldPoint;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Issue #42's golden case on the shipped data (ADR-0169): the jar's {@code charts.json} over the default space pack's
 * registry, the Sol system with Earth and its Moon nested, and the Helm map's projection of it, inspected as bytes.
 */
class DefaultChartsTest {

    private static final ShipKey SHIP = new ShipKey(3);
    private static final SectorLayout LAYOUT = SectorLayout.standard();
    private final Map<ShipKey, RouteOrigin> where = new HashMap<>();
    private final CelestialRegistry registry = registry();
    private final NavigationSpace space = NavigationSpace.of(registry, LAYOUT);
    private final NavigationService service = new NavigationService(space, RouteCostModel.standard(),
            (ship, tick) -> Optional.ofNullable(where.get(ship)), () -> 0L);

    private static CelestialKey key(String path) {
        return new CelestialKey("voidcraft", path);
    }

    private static CelestialRegistry registry() {
        ContentContents pack = SpaceContentFiles.defaultPack();
        CelestialRegistry registry = new CelestialRegistry(RegistryLimits.standard());
        assertTrue(registry.load(pack.systems(), pack.bodies()).isClean());
        return registry;
    }

    static NavigationCharts jarCharts() throws Exception {
        try (InputStream in = DefaultChartsTest.class.getResourceAsStream(NavigationRuntime.JAR_CHARTS)) {
            return NavigationChartsParser.parse(new String(in.readAllBytes(), StandardCharsets.UTF_8), "jar");
        }
    }

    private NavigationCatalog catalog() throws Exception {
        NavigationCharts charts = jarCharts();
        assertEquals(List.of(), charts.refusals());
        return service.rebuild(charts, registry);
    }

    @Test
    @DisplayName("the shipped charts build cleanly over the shipped registry, with Earth > Luna nested in Sol")
    void cleanAndNested() throws Exception {
        NavigationCatalog catalog = catalog();
        assertEquals(List.of(), catalog.refusals());
        assertEquals(List.of(key("milky_way"), key("orion_arm"), key("orion_arm/local_bubble"), key("sol"),
                key("sol/earth"), key("sol/earth/luna")), catalog.ancestorsOf(key("sol/earth/luna/orbit/low")));
        assertEquals(List.of(key("milky_way"), key("orion_arm"), key("orion_arm/local_bubble"), key("sol"),
                key("sol/earth"), key("sol/earth/orbit/low")), catalog.ancestorsOf(key("sol/earth/site/home")));
        for (DestinationTier tier : DestinationTier.values()) {
            assertTrue(catalog.destinations().stream().anyMatch(destination -> destination.tier() == tier),
                    "every tier is in the shipped charts: " + tier);
        }
        assertEquals(6, catalog.systems().size(), "Sol, Centauri, Barnard's, Vael, and Andromeda's two (ADR-0194)");
        assertEquals(7, catalog.lanes().size());
    }

    @Test
    @DisplayName("from beside Earth: home chart by descent, the Moon by sublight, Barnard's two ways, Vael none")
    void goldenRoutes() throws Exception {
        catalog();
        WorldPoint earth = space.worldPositionOf(key("sol/earth"), 0L).orElseThrow();
        where.put(SHIP, RouteOrigin.inSpace(service.catalog(), space, new WorldPoint(earth.x() + 199_000, earth.y(),
                earth.z()), 0L).orElseThrow());
        RoutePlan home = service.plan(SHIP, key("sol/earth/site/home"), RoutePreference.FASTEST).plan().orElseThrow();
        assertEquals(List.of(LegMode.ORBIT_INSERTION, LegMode.DESCENT),
                home.legs().stream().map(leg -> leg.mode()).toList(), "she is at Earth already");
        RoutePlan moon = service.plan(SHIP, key("sol/earth/luna"), RoutePreference.FASTEST).plan().orElseThrow();
        assertEquals(264_400.0 - 8_000.0, moon.legs().get(0).distanceMetres(), 1e-3,
                "Earth to the Moon: the 2.644e10 m orbit at 1:100,000, less the Moon's arrival radius");
        List<RoutePlan> barnard = service.compare(SHIP, key("barnard")).stream()
                .map(result -> result.plan().orElseThrow()).toList();
        assertEquals(1, barnard.get(0).legs().size(), "FASTEST: the direct lane, through the shear");
        assertEquals(2, barnard.get(1).legs().size(), "SAFEST: by Alpha Centauri");
        assertTrue(service.plan(SHIP, key("vael"), RoutePreference.FASTEST).fault().isPresent());
    }

    @Test
    @DisplayName("the owner's 2026-11-23 request: a planet of her own system is a warp jump, and goes on into orbit")
    void inSystemWarp() throws Exception {
        catalog();
        WorldPoint earth = space.worldPositionOf(key("sol/earth"), 0L).orElseThrow();
        where.put(SHIP, RouteOrigin.inSpace(service.catalog(), space, new WorldPoint(earth.x() + 199_000, earth.y(),
                earth.z()), 0L).orElseThrow());
        RoutePlan mars = service.plan(SHIP, key("sol/mars"), RoutePreference.FASTEST).plan().orElseThrow();
        assertEquals(List.of(LegMode.SYSTEM_WARP), mars.legs().stream().map(leg -> leg.mode()).toList(),
                "Earth to Mars is one jump, not five hours at sublight");
        assertTrue(mars.legs().get(0).warpRequired());
        assertTrue(mars.legs().get(0).lane().isEmpty(), "an in-system jump has no lane");
        assertTrue(mars.legs().get(0).estimatedSeconds() < 120, "seconds, not hours: "
                + mars.legs().get(0).estimatedSeconds());

        // From deep space in Sol, Earth's home chart: jump to Earth, insert, descend.
        where.put(SHIP, RouteOrigin.inSpace(service.catalog(), space, new WorldPoint(0, 0, -1_000_000), 0L)
                .orElseThrow());
        RoutePlan home = service.plan(SHIP, key("sol/earth/site/home"), RoutePreference.FASTEST).plan().orElseThrow();
        assertEquals(List.of(LegMode.SYSTEM_WARP, LegMode.ORBIT_INSERTION, LegMode.DESCENT),
                home.legs().stream().map(leg -> leg.mode()).toList());
        assertEquals(key("sol/earth"), home.legs().get(0).to());

        // Another star's planet: the lane, then a jump from its root to the planet.
        RoutePlan tessaly = service.plan(SHIP, key("centauri/tessaly"), RoutePreference.FASTEST).plan()
                .orElseThrow();
        assertEquals(List.of(LegMode.WARP, LegMode.SYSTEM_WARP),
                tessaly.legs().stream().map(leg -> leg.mode()).toList());

        // A body nearer than the jump's minimum is still flown.
        WorldPoint mercury = space.worldPositionOf(key("sol/mercury"), 0L).orElseThrow();
        where.put(SHIP, RouteOrigin.inSpace(service.catalog(), space, new WorldPoint(mercury.x() + 80_000,
                mercury.y(), mercury.z()), 0L).orElseThrow());
        RoutePlan near = service.plan(SHIP, key("sol/mercury"), RoutePreference.FASTEST).plan().orElseThrow();
        assertEquals(List.of(LegMode.SUBLIGHT), near.legs().stream().map(leg -> leg.mode()).toList(),
                "30 km beyond Mercury's approach is flown, not jumped");
    }

    @Test
    @DisplayName("the Helm map's bytes hold what the charts disclose and nothing hidden")
    void mapDisclosesOnlyCharts() throws Exception {
        catalog();
        WorldPoint earth = space.worldPositionOf(key("sol/earth"), 0L).orElseThrow();
        where.put(SHIP, RouteOrigin.inSpace(service.catalog(), space, earth, 0L).orElseThrow());
        var projector = new dev.voidcraft.replication.navigation.NavMapProjector(service);

        NavMapView system = projector.project(SHIP, NavMapRequest.here());
        assertEquals(key("sol"), system.focus().key(), "the map opens on her own system");
        assertEquals(NavMapView.Frame.SPACE, system.frame());
        assertEquals(100_000L, system.worldScale());
        assertTrue(system.shipAt().isPresent());
        assertEquals(key("sol/earth"), system.shipPlace().orElseThrow().key());
        assertFalse(system.children().stream().anyMatch(node -> node.place().key().equals(key("sol/earth/luna"))),
                "a moon is shown under its planet, one level down");

        NavMapView region = projector.project(SHIP, new NavMapRequest(Optional.of(key("orion_arm/local_bubble")),
                Optional.of(key("sol/mars")), 0));
        assertEquals(List.of("sol", "centauri", "barnard"), region.children().stream()
                .map(node -> node.place().key().path()).toList(), "Vael is in another region and uncharted");
        NavMapView.Selection mars = region.selection().orElseThrow();
        assertEquals(ChartLevel.CHARTED, mars.place().level());
        assertTrue(mars.features().isEmpty(), "Mars is only charted: not even a suspicion is disclosed");
        assertEquals(KnowledgeState.UNKNOWN, mars.securityState());
        assertEquals(2, mars.options().size());

        byte[] bytes = NavMapCodec.encodeView(region);
        assertTrue(bytes.length < NavMapCodec.MAX_VIEW_BYTES, "a region with a route comparison fits: " + bytes.length);
        String text = new String(bytes, StandardCharsets.ISO_8859_1);
        for (String hidden : List.of("dust storms", "minefield", "derelict minefield", "Vael", "vael",
                "Remnant", "subspace echo", "radiation belt")) {
            assertFalse(text.contains(hidden), "the bytes never hold \"" + hidden + "\"");
        }
        assertEquals(region, NavMapCodec.decodeView(bytes));

        NavMapView bogus = projector.project(SHIP, new NavMapRequest(Optional.of(key("vael")),
                Optional.of(key("vael")), 0));
        assertEquals(key("sol"), bogus.focus().key(), "an uncharted focus is answered as if not asked");
        assertTrue(bogus.selection().isEmpty(), "and an uncharted selection is dropped");
    }

    @Test
    @DisplayName("review finding 1: a charted, childless system under an uncharted region projects once, never loops")
    void childlessSystemUnderAnUnchartedRegion() throws Exception {
        catalog();
        // Vael has no bodies and Vael Reach no public level: raise the system alone, as `nav chart` can.
        service.knowledge().raise(SHIP, key("vael"), ChartLevel.CHARTED);
        WorldPoint vael = space.worldPositionOf(key("vael"), 0L).orElseThrow();
        where.put(SHIP, RouteOrigin.inSpace(service.catalog(), space, vael, 0L).orElseThrow());
        var projector = new dev.voidcraft.replication.navigation.NavMapProjector(service);
        NavMapView view = projector.project(SHIP, NavMapRequest.here());
        assertTrue(view.breadcrumb().stream().noneMatch(place -> place.key().equals(key("orion_arm/vael_reach"))),
                "the uncharted region is not disclosed by the breadcrumb");
        assertEquals(key("vael"), view.shipPlace().orElseThrow().key());
    }

    @Test
    @DisplayName("the warp layer: a scanner's traces lie on their lanes among the stars, at their places in a system")
    void warpTracesLieOnTheirLanesAndAtTheirPlaces() throws Exception {
        catalog();
        WorldPoint earth = space.worldPositionOf(key("sol/earth"), 0L).orElseThrow();
        where.put(SHIP, RouteOrigin.inSpace(service.catalog(), space, earth, 0L).orElseThrow());
        var projector = new dev.voidcraft.replication.navigation.NavMapProjector(service);
        WorldPoint near = new WorldPoint(earth.x() + 3_000, earth.y(), earth.z() - 4_000);
        projector.useWarpTraces(ship -> List.of(
                new dev.voidcraft.replication.navigation.NavMapProjector.WarpTrace(
                        NavMapView.WarpTraceKind.DEPARTED, near, Optional.of(key("lane/sol-centauri")),
                        Optional.of(key("centauri")), 1_200, dev.voidcraft.model.component.ComponentGrade.SUPERCAPITAL,
                        Optional.of(dev.voidcraft.model.warp.Warp.Kind.NORMAL)),
                new dev.voidcraft.replication.navigation.NavMapProjector.WarpTrace(
                        NavMapView.WarpTraceKind.FIELD, near, Optional.empty(), Optional.empty(), 0,
                        dev.voidcraft.model.component.ComponentGrade.STANDARD, Optional.empty())));
        NavMapRequest region = new NavMapRequest(Optional.of(key("orion_arm/local_bubble")), Optional.empty(), 0);
        NavMapView stars = projector.project(SHIP, region);
        NavMapView.MapPoint sol = stars.children().stream().filter(n -> n.place().key().equals(key("sol")))
                .findFirst().orElseThrow().at();
        NavMapView.MapPoint centauri = stars.children().stream()
                .filter(n -> n.place().key().equals(key("centauri"))).findFirst().orElseThrow().at();
        assertEquals(1, stars.warp().size(), "a field whose lane is not read has no place among the stars");
        NavMapView.MapWarpTrace wake = stars.warp().get(0);
        double f = dev.voidcraft.replication.navigation.NavMapProjector.ON_LANE;
        assertEquals(sol.x() + (centauri.x() - sol.x()) * f, wake.at().x(), 1e-6, "on her lane, at Sol's end");
        assertEquals(sol.z() + (centauri.z() - sol.z()) * f, wake.at().z(), 1e-6);
        assertEquals(1_200, wake.ageTicks());
        assertEquals(dev.voidcraft.model.component.ComponentGrade.SUPERCAPITAL, wake.sensor());
        if (wake.lane() >= 0) {
            NavMapView.MapLane lane = stars.lanes().get(wake.lane());
            java.util.Set<String> ends = java.util.Set.of(stars.children().get(lane.from()).place().key().path(),
                    stars.children().get(lane.to()).place().key().path());
            assertEquals(java.util.Set.of("sol", "centauri"), ends, "the lane it lies on");
        }

        NavMapView system = projector.project(SHIP, NavMapRequest.here());
        assertEquals(2, system.warp().size(), "in her own system, every trace at its place");
        NavMapView.MapPoint ship = system.shipAt().orElseThrow();
        for (NavMapView.MapWarpTrace trace : system.warp()) {
            assertEquals(ship.x() + 3_000, trace.at().x(), 1e-6);
            assertEquals(ship.z() - 4_000, trace.at().z(), 1e-6);
            assertEquals(-1, trace.lane());
        }
    }

    @Test
    @DisplayName("Issue #43 review: a man-overboard marker is measured from the system the warp left, either way")
    void overboardMarkerFollowsTheWarpsDirection() throws Exception {
        catalog();
        WorldPoint earth = space.worldPositionOf(key("sol/earth"), 0L).orElseThrow();
        where.put(SHIP, RouteOrigin.inSpace(service.catalog(), space, earth, 0L).orElseThrow());
        var projector = new dev.voidcraft.replication.navigation.NavMapProjector(service);
        NavMapRequest region = new NavMapRequest(Optional.of(key("orion_arm/local_bubble")), Optional.empty(), 0);
        NavMapView plain = projector.project(SHIP, region);
        NavMapView.MapPoint sol = plain.children().stream().filter(n -> n.place().key().equals(key("sol")))
                .findFirst().orElseThrow().at();
        NavMapView.MapPoint centauri = plain.children().stream()
                .filter(n -> n.place().key().equals(key("centauri"))).findFirst().orElseThrow().at();

        projector.useOverboard(ship -> List.of(new dev.voidcraft.replication.navigation.NavMapProjector.Overboard(
                key("lane/sol-centauri"), key("sol"), 200, "Outbound")));
        NavMapView.MapPoint outbound = projector.project(SHIP, region).markers().get(0).at();
        assertEquals(sol.x() + (centauri.x() - sol.x()) * 0.2, outbound.x(), 1e-6, "20% out from Sol");
        assertEquals(sol.z() + (centauri.z() - sol.z()) * 0.2, outbound.z(), 1e-6);

        projector.useOverboard(ship -> List.of(new dev.voidcraft.replication.navigation.NavMapProjector.Overboard(
                key("lane/sol-centauri"), key("centauri"), 200, "Homebound")));
        NavMapView.MapPoint homebound = projector.project(SHIP, region).markers().get(0).at();
        assertEquals(centauri.x() + (sol.x() - centauri.x()) * 0.2, homebound.x(), 1e-6,
                "a warp flown Centauri to Sol fell 20% out from Centauri, not from Sol");
        assertEquals(centauri.z() + (sol.z() - centauri.z()) * 0.2, homebound.z(), 1e-6);
    }
}
