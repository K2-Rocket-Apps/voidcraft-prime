package dev.voidcraft.bootstrap.navigation;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.bootstrap.space.SpaceContentFiles;
import dev.voidcraft.domain.navigation.NavigationCatalog;
import dev.voidcraft.domain.navigation.NavigationService;
import dev.voidcraft.domain.navigation.NavigationSpace;
import dev.voidcraft.domain.navigation.RouteCostModel;
import dev.voidcraft.domain.navigation.RouteOrigin;
import dev.voidcraft.domain.navigation.RoutePlanner;
import dev.voidcraft.domain.space.CelestialRegistry;
import dev.voidcraft.domain.space.RegistryLimits;
import dev.voidcraft.domain.warp.WarpDriveModel;
import dev.voidcraft.domain.warp.WarpRouteCosts;
import dev.voidcraft.model.celestial.CelestialKey;
import dev.voidcraft.model.component.ComponentGrade;
import dev.voidcraft.model.content.ContentContents;
import dev.voidcraft.model.navigation.ChartLevel;
import dev.voidcraft.model.navigation.LegMode;
import dev.voidcraft.model.navigation.RouteFault;
import dev.voidcraft.model.navigation.RouteLeg;
import dev.voidcraft.model.navigation.RoutePlan;
import dev.voidcraft.model.navigation.RoutePreference;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.SectorLayout;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.warp.Warp;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * ADR-0194: the planner refuses the lane to Andromeda to any ship without a working Transwarp core, and says why, both
 * ways; a Transwarp ship gets it, with her Transwarp ETA. The ship's drives come from her cost model, as her ETA does.
 */
class GalaxyLaneRouteTest {

    private static final ShipKey SHIP = new ShipKey(11);
    private static final SectorLayout LAYOUT = SectorLayout.standard();

    private final Map<ShipKey, RouteOrigin> where = new HashMap<>();
    private final Map<ShipKey, RouteCostModel> costs = new HashMap<>();
    private final CelestialRegistry registry = registry();
    private final NavigationSpace space = NavigationSpace.of(registry, LAYOUT);
    private final NavigationService service = new NavigationService(space, RouteCostModel.standard(),
            (ship, tick) -> Optional.ofNullable(where.get(ship)), () -> 0L);

    GalaxyLaneRouteTest() {
        service.useShipCosts(ship -> costs.get(ship));
    }

    private static CelestialKey key(String path) {
        return new CelestialKey("voidcraft", path);
    }

    private static CelestialRegistry registry() {
        ContentContents pack = SpaceContentFiles.defaultPack();
        CelestialRegistry registry = new CelestialRegistry(RegistryLimits.standard());
        assertTrue(registry.load(pack.systems(), pack.bodies()).isClean());
        return registry;
    }

    private NavigationCatalog at(String system) throws Exception {
        NavigationCatalog catalog = service.rebuild(DefaultChartsTest.jarCharts(), registry);
        service.knowledge().raise(SHIP, key(system), ChartLevel.CHARTED);
        WorldPoint root = space.worldPositionOf(key(system), 0L).orElseThrow();
        where.put(SHIP, RouteOrigin.inSpace(catalog, space, new WorldPoint(root.x() + 600, 64, root.z() + 40_000), 0L)
                .orElseThrow());
        service.survey(SHIP);
        return catalog;
    }

    private static WarpRouteCosts flying(Set<Warp.Kind> drives) {
        WarpDriveModel coils = new WarpDriveModel(4, 0, 1_000L, 100L, Optional.of(ComponentGrade.STANDARD),
                WarpDriveModel.REFERENCE_MASS_KILOGRAMS, 30.0, Warp.Kind.NORMAL, 5);
        return new WarpRouteCosts(coils, drives);
    }

    @Test
    @DisplayName("from Vael: Warp, Riptide and no drive model are refused in words; a Transwarp core gets the lane")
    void outbound() throws Exception {
        at("vael");
        for (RouteCostModel model : List.of(RouteCostModel.standard(), flying(EnumSet.of(Warp.Kind.NORMAL)),
                flying(EnumSet.of(Warp.Kind.NORMAL, Warp.Kind.RIPTIDE)))) {
            costs.put(SHIP, model);
            RoutePlanner.Result refused = service.plan(SHIP, key("ilith"), RoutePreference.FASTEST);
            assertEquals(Optional.of(RouteFault.NEEDS_TRANSWARP), refused.fault(), model.toString());
            assertTrue(service.compare(SHIP, key("ilith")).stream()
                    .allMatch(result -> result.fault().equals(Optional.of(RouteFault.NEEDS_TRANSWARP))));
        }
        costs.put(SHIP, flying(EnumSet.of(Warp.Kind.NORMAL, Warp.Kind.TRANSWARP)));
        RoutePlan plan = service.plan(SHIP, key("ilith"), RoutePreference.FASTEST).plan().orElseThrow();
        assertEquals(List.of(LegMode.WARP), plan.legs().stream().map(RouteLeg::mode).toList());
        assertEquals(Optional.of(key("lane/vael-ilith")), plan.legs().get(0).lane());
        long seconds = plan.legs().get(0).estimatedSeconds();
        assertTrue(seconds >= 840 && seconds <= 870,
                "planned by Transwarp: 600 s of transit and a 252 s charge, whatever drive she is set to: " + seconds);
        assertTrue(service.plan(SHIP, key("barnard"), RoutePreference.FASTEST).plan().isPresent(),
                "a lane that needs no drive is flown as before");
    }

    @Test
    @DisplayName("home from Ilith: the same rule; a core destroyed there is refused, and repaired it is not")
    void homebound() throws Exception {
        at("ilith");
        costs.put(SHIP, flying(EnumSet.of(Warp.Kind.NORMAL, Warp.Kind.TRANSWARP)));
        assertTrue(service.plan(SHIP, key("vael"), RoutePreference.FASTEST).plan().isPresent());
        costs.put(SHIP, flying(EnumSet.of(Warp.Kind.NORMAL)));
        assertEquals(Optional.of(RouteFault.NEEDS_TRANSWARP),
                service.plan(SHIP, key("vael"), RoutePreference.FASTEST).fault(), "her core died on the far side");
        RoutePlan veyra = service.plan(SHIP, key("veyra"), RoutePreference.FASTEST).plan().orElseThrow();
        assertEquals(Optional.of(key("lane/ilith-veyra")), veyra.legs().get(0).lane(),
                "inside Andromeda plain Warp still flies");
        costs.put(SHIP, flying(EnumSet.of(Warp.Kind.NORMAL, Warp.Kind.TRANSWARP)));
        assertTrue(service.plan(SHIP, key("vael"), RoutePreference.FASTEST).plan().isPresent(),
                "a repaired or replaced core takes her home");
        assertTrue(service.plan(SHIP, key("sol"), RoutePreference.FASTEST).fault().isPresent(),
                "Sol is not charted from Andromeda (her charts hold only the far end of the lane)");
    }

    @Test
    @DisplayName("an uncharted Andromeda is not named by the refusal: from Sol the fault is the ordinary one")
    void refusalDisclosesNothing() throws Exception {
        at("sol");
        costs.put(SHIP, flying(EnumSet.of(Warp.Kind.NORMAL)));
        assertEquals(Optional.of(RouteFault.UNKNOWN_DESTINATION),
                service.plan(SHIP, key("ilith"), RoutePreference.FASTEST).fault());
    }

    @Test
    @DisplayName("the A* estimate never overstates: a Transwarp ship's fastest lane speed bounds every leg")
    void estimateNeverOverstates() {
        WarpRouteCosts transwarp = flying(EnumSet.of(Warp.Kind.NORMAL, Warp.Kind.TRANSWARP));
        double lane = 40 * dev.voidcraft.domain.navigation.NavigationChartsParser.METRES_PER_LIGHT_YEAR;
        assertTrue(transwarp.fastestWarpCelestialMetresPerSecond()
                >= transwarp.laneWarpCelestialMetresPerSecond(lane, Optional.of(Warp.Kind.TRANSWARP)));
        assertTrue(transwarp.fastestWarpCelestialMetresPerSecond()
                >= transwarp.laneWarpCelestialMetresPerSecond(lane, Optional.empty()));
        assertTrue(transwarp.flies(Warp.Kind.TRANSWARP) && transwarp.flies(Warp.Kind.NORMAL)
                && !transwarp.flies(Warp.Kind.RIPTIDE));
        assertTrue(RouteCostModel.standard().flies(Warp.Kind.NORMAL)
                && !RouteCostModel.standard().flies(Warp.Kind.TRANSWARP));
    }
}
