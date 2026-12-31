package dev.voidcraft.bootstrap.navigation;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.bootstrap.space.SpaceContentFiles;
import dev.voidcraft.domain.navigation.NavigationCatalog;
import dev.voidcraft.domain.navigation.NavigationCharts;
import dev.voidcraft.domain.navigation.NavigationChartsParser;
import dev.voidcraft.domain.navigation.NavigationService;
import dev.voidcraft.domain.navigation.NavigationSpace;
import dev.voidcraft.domain.navigation.RouteCostModel;
import dev.voidcraft.domain.navigation.RouteOrigin;
import dev.voidcraft.domain.space.CelestialRegistry;
import dev.voidcraft.domain.space.RegistryLimits;
import dev.voidcraft.domain.warp.WarpDriveModel;
import dev.voidcraft.model.celestial.CelestialKey;
import dev.voidcraft.model.celestial.CelestialPoint;
import dev.voidcraft.model.celestial.SurfaceCategory;
import dev.voidcraft.model.component.ComponentGrade;
import dev.voidcraft.model.content.ContentContents;
import dev.voidcraft.model.navigation.ChartLevel;
import dev.voidcraft.model.navigation.Destination;
import dev.voidcraft.model.navigation.DestinationTier;
import dev.voidcraft.model.navigation.Lane;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.SectorLayout;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.warp.Warp;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * ADR-0194: the second galaxy on the shipped data. The jar's charts and the default space pack hold Andromeda, one
 * region, two systems and three procedural planets, all uncharted; the lane from Vael is 40 light-years long and only
 * Transwarp flies it. The plan's numbers are checked here from the drive model itself, so a change to either says so.
 */
class SecondGalaxyChartsTest {

    private static final ShipKey SHIP = new ShipKey(7);
    private static final SectorLayout LAYOUT = SectorLayout.standard();
    private static final double LIGHT_YEAR = NavigationChartsParser.METRES_PER_LIGHT_YEAR;
    private static final List<String> SYSTEMS = List.of("ilith", "veyra");
    private static final List<String> BODIES = List.of("ilith/aster", "ilith/morrow", "veyra/sable");

    private final Map<ShipKey, RouteOrigin> where = new HashMap<>();
    private final ContentContents pack = SpaceContentFiles.defaultPack();
    private final CelestialRegistry registry = registry(pack);
    private final NavigationSpace space = NavigationSpace.of(registry, LAYOUT);
    private final NavigationService service = new NavigationService(space, RouteCostModel.standard(),
            (ship, tick) -> Optional.ofNullable(where.get(ship)), () -> 0L);

    private static CelestialKey key(String path) {
        return new CelestialKey("voidcraft", path);
    }

    private static CelestialRegistry registry(ContentContents pack) {
        CelestialRegistry registry = new CelestialRegistry(RegistryLimits.standard());
        assertTrue(registry.load(pack.systems(), pack.bodies()).isClean());
        return registry;
    }

    private NavigationCatalog catalog() throws Exception {
        NavigationCharts charts = DefaultChartsTest.jarCharts();
        assertEquals(List.of(), charts.refusals(), "the jar's charts read with nothing refused");
        NavigationCatalog catalog = service.rebuild(charts, registry);
        assertEquals(List.of(), catalog.refusals(), "and build over the registry with nothing refused");
        return catalog;
    }

    @Test
    @DisplayName("Andromeda: a galaxy, one region, two systems and three bodies, every one in the registry, uncharted")
    void andromedaLoadsUncharted() throws Exception {
        NavigationCatalog catalog = catalog();
        assertEquals(List.of(key("milky_way"), key("andromeda")), catalog.roots(), "two galaxies");
        Destination andromeda = catalog.destination(key("andromeda")).orElseThrow();
        assertEquals(DestinationTier.GALAXY, andromeda.tier());
        assertEquals(List.of(key("andromeda"), key("andromeda/threshold"), key("ilith")),
                catalog.ancestorsOf(key("ilith/aster")));
        assertEquals(List.of(key("andromeda"), key("andromeda/threshold")), catalog.ancestorsOf(key("veyra")));
        for (String path : List.of("andromeda", "andromeda/threshold", "ilith", "veyra", "ilith/aster",
                "ilith/morrow", "veyra/sable")) {
            assertEquals(ChartLevel.UNCHARTED, catalog.destination(key(path)).orElseThrow().publicLevel(),
                    path + " is not in anyone's charts until they get there");
        }
        for (String path : SYSTEMS) {
            assertTrue(registry.system(key(path)).isPresent(), path + " is a registry system");
            assertEquals(DestinationTier.SYSTEM, catalog.destination(key(path)).orElseThrow().tier());
            assertFalse(catalog.ancestorsOf(key(path)).contains(key("milky_way")),
                    "named in the charts, so never derived under the Milky Way's default region");
        }
        for (String path : BODIES) {
            assertTrue(registry.body(key(path)).isPresent(), path + " is a registry body");
            assertEquals(DestinationTier.BODY, catalog.destination(key(path)).orElseThrow().tier());
            assertTrue(registry.worldPositionOf(key(path), 0L, LAYOUT).isAvailable(), path + " has a world place");
            SurfaceCategory look = pack.looks().get(key(path)).category();
            assertTrue(look != SurfaceCategory.STELLAR, path + " is drawn as a procedural planet");
        }
        assertEquals(Optional.of(key("orion_arm/local_bubble")), DefaultChartsTest.jarCharts().defaultRegion(),
                "the default region stays the Milky Way's: a system the charts do not name is still filed there");
    }

    @Test
    @DisplayName("the lane from Vael is 40 light-years, needs Transwarp both ways; Ilith to Veyra is ordinary")
    void theLaneToAndromeda() throws Exception {
        NavigationCatalog catalog = catalog();
        Lane far = catalog.lane(key("lane/vael-ilith")).orElseThrow();
        assertEquals(Optional.of(Warp.Kind.TRANSWARP), far.requiredDrive());
        assertEquals(key("vael"), far.from());
        assertEquals(key("ilith"), far.to());
        assertEquals(ChartLevel.UNCHARTED, far.publicLevel());
        CelestialPoint vael = registry.system(key("vael")).orElseThrow().origin();
        CelestialPoint ilith = registry.system(key("ilith")).orElseThrow().origin();
        assertEquals(40.0 * LIGHT_YEAR, distance(vael, ilith), 1.0, "40 ly of transit, not the real 2.5 million");
        Lane near = catalog.lane(key("lane/ilith-veyra")).orElseThrow();
        assertEquals(Optional.empty(), near.requiredDrive(), "inside Andromeda any drive flies");
        assertEquals(List.of(far), catalog.lanesOf(key("vael")).stream()
                .filter(lane -> lane.requiredDrive().isPresent()).toList(), "Vael's one way out of the galaxy");
    }

    @Test
    @DisplayName("the plan's numbers: 600 s at standard, 429 at capital, 300 at strategic; a 252 s charge")
    void tripNumbers() throws Exception {
        catalog();
        double lane = distance(registry.system(key("vael")).orElseThrow().origin(),
                registry.system(key("ilith")).orElseThrow().origin());
        assertEquals(600 * 20, drive(ComponentGrade.STANDARD, 5).transitTicks(lane), 2);
        assertEquals(Math.round(600 / 1.4 * 20), drive(ComponentGrade.CAPITAL, 7).transitTicks(lane), 2);
        assertEquals(300 * 20, drive(ComponentGrade.STRATEGIC, 9).transitTicks(lane), 2);
        WarpDriveModel standard = drive(ComponentGrade.STANDARD, 5);
        assertEquals(1_000L * 252 * 20, standard.requiredWattTicks(lane), 1_000 * 20,
                "(6 + 3 x 40) x 2 s of rated draw at the Endeavour's mass");
        assertTrue(standard.heatMicroAtRated(true) < standard.coolingMicroPerTick(false),
                "charging Transwarp never outruns healthy coolant, however long the field takes");
    }

    @Test
    @DisplayName("at Vael her survey charts the lane and Ilith, and Andromeda by ancestry; its planets stay unknown")
    void surveyedFromVael() throws Exception {
        NavigationCatalog catalog = catalog();
        service.knowledge().raise(SHIP, key("vael"), ChartLevel.CHARTED);
        WorldPoint vael = space.worldPositionOf(key("vael"), 0L).orElseThrow();
        where.put(SHIP, RouteOrigin.inSpace(catalog, space, vael, 0L).orElseThrow());
        service.survey(SHIP);
        Lane far = catalog.lane(key("lane/vael-ilith")).orElseThrow();
        assertEquals(ChartLevel.CHARTED, service.knowledge().levelOf(SHIP, far, catalog));
        assertEquals(ChartLevel.CHARTED, level(catalog, "ilith"));
        assertEquals(ChartLevel.CHARTED, level(catalog, "andromeda"));
        for (String path : List.of("veyra", "ilith/aster", "ilith/morrow", "veyra/sable")) {
            assertEquals(ChartLevel.UNCHARTED, level(catalog, path), path + " is found only by going there");
        }
    }

    @Test
    @DisplayName("the star map's Known Space level: both galaxies once both are charted, and the lane between them")
    void knownSpace() throws Exception {
        NavigationCatalog catalog = catalog();
        var projector = new dev.voidcraft.replication.navigation.NavMapProjector(service);
        service.knowledge().raise(SHIP, key("vael"), ChartLevel.CHARTED);
        WorldPoint vael = space.worldPositionOf(key("vael"), 0L).orElseThrow();
        where.put(SHIP, RouteOrigin.inSpace(catalog, space, vael, 0L).orElseThrow());
        dev.voidcraft.contract.navigation.NavMapRequest knownSpace = dev.voidcraft.contract.navigation.NavMapRequest
                .knownSpace();
        assertEquals(dev.voidcraft.contract.navigation.NavMapRequest.KNOWN_SPACE, knownSpace.focus().orElseThrow());

        // One galaxy charted: no level above it, and asking for one is answered as if not asked.
        dev.voidcraft.contract.navigation.NavMapView home = projector.project(SHIP, knownSpace);
        assertEquals(key("vael"), home.focus().key());
        assertTrue(home.breadcrumb().stream().noneMatch(place -> place.key().equals(
                dev.voidcraft.contract.navigation.NavMapRequest.KNOWN_SPACE)));

        service.survey(SHIP);
        dev.voidcraft.contract.navigation.NavMapView galaxy = projector.project(SHIP,
                new dev.voidcraft.contract.navigation.NavMapRequest(Optional.of(key("milky_way")), Optional.empty(),
                        0));
        assertEquals(dev.voidcraft.contract.navigation.NavMapRequest.KNOWN_SPACE, galaxy.breadcrumb().get(0).key(),
                "with two galaxies charted the breadcrumb starts at Known Space");
        dev.voidcraft.contract.navigation.NavMapView both = projector.project(SHIP, knownSpace);
        assertEquals(dev.voidcraft.contract.navigation.NavMapRequest.KNOWN_SPACE, both.focus().key());
        assertEquals(dev.voidcraft.contract.navigation.NavMapView.Frame.CELESTIAL, both.frame());
        assertEquals(List.of(), both.breadcrumb());
        assertEquals(List.of("milky_way", "andromeda"), both.children().stream()
                .map(node -> node.place().key().path()).toList());
        assertTrue(both.children().stream().allMatch(node -> node.browsable()));
        var andromeda = both.children().get(1);
        assertEquals(49 * LIGHT_YEAR, andromeda.at().x(), LIGHT_YEAR * 1e-6, "placed at its centre, in metres");
        assertEquals(1, both.lanes().size(), "the one charted lane between the galaxies, once");
        var lane = both.lanes().get(0);
        assertEquals(java.util.Set.of(0, 1), java.util.Set.of(lane.from(), lane.to()));
        assertEquals(Optional.of(dev.voidcraft.model.warp.Warp.Kind.TRANSWARP), lane.requiredDrive());
        assertEquals(ChartLevel.CHARTED, lane.level());
        byte[] bytes = dev.voidcraft.contract.navigation.NavMapCodec.encodeView(both);
        assertEquals(both, dev.voidcraft.contract.navigation.NavMapCodec.decodeView(bytes));
        String text = new String(bytes, java.nio.charset.StandardCharsets.ISO_8859_1);
        for (String hidden : List.of("Veyra", "veyra", "Aster", "Sable")) {
            assertFalse(text.contains(hidden), "Known Space never names what she has not charted: " + hidden);
        }

        // The Vael Reach map, where the lane leaves: its far end is in another galaxy and is not on that page.
        dev.voidcraft.contract.navigation.NavMapView ilith = projector.project(SHIP,
                new dev.voidcraft.contract.navigation.NavMapRequest(Optional.of(key("andromeda")), Optional.empty(),
                        0));
        assertEquals(List.of(dev.voidcraft.contract.navigation.NavMapRequest.KNOWN_SPACE, key("andromeda")),
                java.util.stream.Stream.concat(ilith.breadcrumb().stream().map(place -> place.key()),
                        java.util.stream.Stream.of(ilith.focus().key())).toList());
    }

    @Test
    @DisplayName("the galaxy a point is in: the chart root of the nearest system, for the sky and stars")
    void galaxyOfAPoint() throws Exception {
        catalog();
        CelestialKey milkyWay = key("milky_way");
        CelestialKey andromeda = key("andromeda");
        for (String path : List.of("sol", "vael", "barnard")) {
            WorldPoint root = space.worldPositionOf(key(path), 0L).orElseThrow();
            assertEquals(Optional.of(milkyWay), service.galaxyAt(new WorldPoint(root.x() + 600, 64, root.z() + 40_000),
                    0L), path);
        }
        for (String path : SYSTEMS) {
            WorldPoint root = space.worldPositionOf(key(path), 0L).orElseThrow();
            assertEquals(Optional.of(andromeda), service.galaxyAt(root, 0L), path);
        }
        WorldPoint vael = space.worldPositionOf(key("vael"), 0L).orElseThrow();
        WorldPoint ilith = space.worldPositionOf(key("ilith"), 0L).orElseThrow();
        WorldPoint nearIlith = new WorldPoint(vael.x() + (ilith.x() - vael.x()) * 0.7, 128,
                vael.z() + (ilith.z() - vael.z()) * 0.7);
        assertEquals(Optional.of(andromeda), service.galaxyAt(nearIlith, 0L),
                "dropped out 70% of the way across: the nearer galaxy's sky");
    }

    @Test
    @DisplayName("Andromeda's systems are in sectors of their own, and every lane point is in the envelope")
    void placedInSpace() throws Exception {
        catalog();
        for (String path : SYSTEMS) {
            WorldPoint root = space.worldPositionOf(key(path), 0L).orElseThrow();
            assertTrue(LAYOUT.containsPoint(root), path);
            for (String other : List.of("sol", "centauri", "barnard", "vael")) {
                WorldPoint them = space.worldPositionOf(key(other), 0L).orElseThrow();
                assertTrue(Math.hypot(root.x() - them.x(), root.z() - them.z()) > 2_000_000,
                        path + " is far from " + other);
            }
        }
        WorldPoint corridor = new WorldPoint(dev.voidcraft.model.warp.WarpCorridor.X, 0,
                dev.voidcraft.model.warp.WarpCorridor.Z);
        for (String path : SYSTEMS) {
            WorldPoint root = space.worldPositionOf(key(path), 0L).orElseThrow();
            assertTrue(Math.hypot(root.x() - corridor.x(), root.z() - corridor.z()) > 2_000_000,
                    path + " is far from the warp corridor");
        }
    }

    @Test
    @DisplayName("ADR-0126 D1 admits every look of the pack, Andromeda's planets drawn at their visual radii")
    void looksAdmitted() {
        dev.voidcraft.domain.content.ContentCatalog content = dev.voidcraft.domain.content.ContentCatalog.admit(pack,
                LAYOUT, dev.voidcraft.model.content.SlabBand.G1).catalog();
        dev.voidcraft.domain.content.VisualClearance.Admission admission =
                dev.voidcraft.domain.content.VisualClearance.admit(pack.looks(), registry, LAYOUT, content.regions(),
                        content.curated(), List.of(new dev.voidcraft.domain.content.VisualClearance.KeepClear(
                                "the match arena", new WorldPoint(40_000.0, 128.0, 40_000.0), 5_000.0)));
        assertEquals(List.of(), admission.refusals());
        for (String path : BODIES) {
            assertTrue(admission.looks().get(key(path)).visualRadiusMetres() > 0, path + " keeps its visual radius");
        }
    }

    private ChartLevel level(NavigationCatalog catalog, String path) {
        return service.knowledge().levelOf(SHIP, catalog.destination(key(path)).orElseThrow());
    }

    private static WarpDriveModel drive(ComponentGrade grade, int factor) {
        return new WarpDriveModel(4, 0, 1_000L, 100L, Optional.of(grade), WarpDriveModel.REFERENCE_MASS_KILOGRAMS,
                30.0, Warp.Kind.TRANSWARP, factor);
    }

    private static double distance(CelestialPoint a, CelestialPoint b) {
        double dx = (double) a.x() - b.x();
        double dy = (double) a.y() - b.y();
        double dz = (double) a.z() - b.z();
        return Math.sqrt(dx * dx + dy * dy + dz * dz);
    }
}
