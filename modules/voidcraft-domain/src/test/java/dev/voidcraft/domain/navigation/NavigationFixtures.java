package dev.voidcraft.domain.navigation;

import dev.voidcraft.domain.space.CelestialRegistry;
import dev.voidcraft.domain.space.RegistryLimits;
import dev.voidcraft.model.celestial.CelestialBody;
import dev.voidcraft.model.celestial.CelestialKey;
import dev.voidcraft.model.celestial.CelestialKind;
import dev.voidcraft.model.celestial.CelestialPoint;
import dev.voidcraft.model.celestial.OrbitElements;
import dev.voidcraft.model.celestial.SystemDescriptor;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.SectorIndex;
import dev.voidcraft.model.space.SectorLayout;
import dev.voidcraft.model.space.WorldPoint;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;

/**
 * A Sol-like registry and charts for navigation tests: Sol with Earth, its Moon and Mars; Alpha Centauri with one
 * planet; Barnard's Star; and Vael, charted by nobody, behind a collapsed lane and a lane nobody has charted.
 */
public final class NavigationFixtures {

    public static final long LY = NavigationChartsParser.METRES_PER_LIGHT_YEAR;
    public static final SectorLayout LAYOUT = SectorLayout.standard();
    public static final ShipKey SHIP = new ShipKey(11);
    public static final ShipKey OTHER = new ShipKey(12);

    public static final CelestialKey SOL = key("sol");
    public static final CelestialKey EARTH = key("sol/earth");
    public static final CelestialKey LUNA = key("sol/earth/luna");
    public static final CelestialKey MARS = key("sol/mars");
    public static final CelestialKey EARTH_UPPER = key("sol/earth/orbit/upper");
    public static final CelestialKey EARTH_LOW = key("sol/earth/orbit/low");
    public static final CelestialKey HOME = key("sol/earth/site/home");
    public static final CelestialKey LUNA_LOW = key("sol/earth/luna/orbit/low");
    public static final CelestialKey CENTAURI = key("centauri");
    public static final CelestialKey TESSALY = key("centauri/tessaly");
    public static final CelestialKey BARNARD = key("barnard");
    public static final CelestialKey VAEL = key("vael");
    public static final CelestialKey GALAXY = key("milky_way");
    public static final CelestialKey BUBBLE = key("local_bubble");
    public static final CelestialKey REACH = key("vael_reach");
    public static final CelestialKey SOL_BARNARD = key("lane/sol-barnard");
    public static final CelestialKey SOL_CENTAURI = key("lane/sol-centauri");
    public static final CelestialKey CENTAURI_BARNARD = key("lane/centauri-barnard");
    public static final CelestialKey BARNARD_VAEL = key("lane/barnard-vael");

    public static final String CHARTS = """
            {
              "schema": 1,
              "default_region": "voidcraft:local_bubble",
              "survey_range_m": 60000,
              "destinations": [
                {"id": "voidcraft:milky_way", "tier": "galaxy", "name": "Milky Way", "centre_ly": [0, 0, 0],
                  "public": "charted"},
                {"id": "voidcraft:local_bubble", "tier": "region", "parent": "voidcraft:milky_way",
                  "name": "Local Bubble", "centre_ly": [0, 0, 1], "public": "charted"},
                {"id": "voidcraft:vael_reach", "tier": "region", "parent": "voidcraft:milky_way",
                  "name": "Vael Reach", "centre_ly": [8, 0.5, 2]},
                {"id": "voidcraft:sol", "tier": "system", "parent": "voidcraft:local_bubble", "name": "Sol",
                  "public": "surveyed", "security": "secure", "faction": "United Earth"},
                {"id": "voidcraft:sol/earth", "tier": "body", "parent": "voidcraft:sol", "name": "Earth",
                  "arrival_radius_m": 200000, "surface_radius_m": 145000, "public": "surveyed"},
                {"id": "voidcraft:sol/earth/orbit/upper", "tier": "orbit", "parent": "voidcraft:sol/earth",
                  "name": "Earth upper orbit", "band": "upper_orbit", "altitude_m": 34800, "public": "surveyed"},
                {"id": "voidcraft:sol/earth/orbit/low", "tier": "orbit", "parent": "voidcraft:sol/earth",
                  "name": "Earth low orbit", "band": "low_orbit", "altitude_m": 14500, "public": "surveyed"},
                {"id": "voidcraft:sol/earth/site/home", "tier": "surface_target",
                  "parent": "voidcraft:sol/earth/orbit/low", "name": "Home Chart",
                  "site": {"face": "pos_y", "u": 0, "v": 0}, "public": "surveyed"},
                {"id": "voidcraft:sol/earth/luna", "tier": "body", "parent": "voidcraft:sol/earth", "name": "Luna",
                  "arrival_radius_m": 45000, "surface_radius_m": 30000, "public": "surveyed"},
                {"id": "voidcraft:sol/earth/luna/orbit/low", "tier": "orbit", "parent": "voidcraft:sol/earth/luna",
                  "name": "Lunar orbit", "band": "low_orbit", "altitude_m": 6000, "public": "surveyed",
                  "features": [{"category": "hazard", "label": "derelict minefield", "severity": 4,
                    "concealment": "hidden"}]},
                {"id": "voidcraft:sol/mars", "tier": "body", "parent": "voidcraft:sol", "name": "Mars",
                  "arrival_radius_m": 130000, "surface_radius_m": 90000, "public": "charted",
                  "features": [{"category": "hazard", "label": "dust storms", "severity": 1,
                    "concealment": "partial"}]},
                {"id": "voidcraft:centauri", "tier": "system", "parent": "voidcraft:local_bubble",
                  "name": "Alpha Centauri", "public": "charted", "security": "patrolled"},
                {"id": "voidcraft:barnard", "tier": "system", "parent": "voidcraft:local_bubble",
                  "name": "Barnard's Star", "public": "charted", "security": "lawless"},
                {"id": "voidcraft:vael", "tier": "system", "parent": "voidcraft:vael_reach", "name": "Vael",
                  "security": "hostile", "faction": "Vael Remnant"}
              ],
              "lanes": [
                {"id": "voidcraft:lane/sol-centauri", "from": "voidcraft:sol", "to": "voidcraft:centauri",
                  "public": "surveyed", "features": [{"category": "hazard", "label": "radiation belt",
                  "severity": 2, "concealment": "partial"}]},
                {"id": "voidcraft:lane/sol-barnard", "from": "voidcraft:sol", "to": "voidcraft:barnard",
                  "public": "surveyed", "features": [{"category": "hazard", "label": "gravitational shear",
                  "severity": 4}]},
                {"id": "voidcraft:lane/centauri-barnard", "from": "voidcraft:centauri", "to": "voidcraft:barnard",
                  "public": "surveyed", "features": [{"category": "obstacle", "label": "debris field",
                  "severity": 2}]},
                {"id": "voidcraft:lane/sol-vael", "from": "voidcraft:sol", "to": "voidcraft:vael",
                  "public": "surveyed", "features": [{"category": "obstacle", "label": "collapsed corridor",
                  "severity": 5, "blocking": true}]},
                {"id": "voidcraft:lane/barnard-vael", "from": "voidcraft:barnard", "to": "voidcraft:vael",
                  "features": [{"category": "hazard", "label": "minefield", "severity": 5,
                    "concealment": "hidden"}]}
              ]
            }
            """;

    private NavigationFixtures() {
    }

    public static CelestialKey key(String path) {
        return new CelestialKey("voidcraft", path);
    }

    public static NavigationCharts charts() {
        return NavigationChartsParser.parse(CHARTS, "fixture");
    }

    /** The registry: every key the charts name, and Tessaly, which the charts do not. */
    public static CelestialRegistry registry(boolean withLuna) {
        CelestialRegistry registry = new CelestialRegistry(RegistryLimits.standard());
        system(registry, SOL, new CelestialPoint(0, 0, 0), new SectorIndex(0, 0, 0));
        registry.addBody(CelestialBody.orbiting(EARTH, CelestialKind.PLANET, SOL,
                OrbitElements.flat(SOL, 149_597_870_700L, 24_000, 0), 6_371_000)).orElseThrow();
        if (withLuna) {
            registry.addBody(CelestialBody.orbiting(LUNA, CelestialKind.MOON, SOL,
                    OrbitElements.flat(EARTH, 26_000_000_000L, 3_600, 900), 1_737_400)).orElseThrow();
        }
        registry.addBody(CelestialBody.orbiting(MARS, CelestialKind.PLANET, SOL,
                OrbitElements.flat(SOL, 227_939_200_000L, 45_000, 12_000), 3_389_500)).orElseThrow();
        system(registry, CENTAURI, ly(-2.0, -1.0, -3.75), new SectorIndex(5, 0, -5));
        registry.addBody(CelestialBody.orbiting(TESSALY, CelestialKind.PLANET, CENTAURI,
                OrbitElements.flat(CENTAURI, 40_000_000_000L, 12_000, 3_000), 5_800_000)).orElseThrow();
        system(registry, BARNARD, ly(-0.06, 1.5, 5.77), new SectorIndex(-5, 0, 5));
        system(registry, VAEL, ly(8.0, 0.5, 2.0), new SectorIndex(-5, 0, -5));
        return registry;
    }

    public static CelestialPoint ly(double x, double y, double z) {
        return new CelestialPoint(Math.round(x * LY), Math.round(y * LY), Math.round(z * LY));
    }

    private static void system(CelestialRegistry registry, CelestialKey key, CelestialPoint origin,
            SectorIndex sector) {
        registry.defineSystem(new SystemDescriptor(key, origin, sector, 100_000L)).orElseThrow();
        registry.addBody(CelestialBody.anchored(key, CelestialKind.STAR, key, origin, 696_000_000L)).orElseThrow();
    }

    /** A running navigation over the fixture, with ships placed wherever a test puts them. */
    public static final class Rig {
        public final CelestialRegistry registry;
        public final NavigationSpace space;
        public final Map<ShipKey, RouteOrigin> where = new HashMap<>();
        public long tick;
        public final NavigationService service;

        public Rig() {
            this(registry(true));
        }

        public Rig(CelestialRegistry registry) {
            this.registry = registry;
            this.space = NavigationSpace.of(registry, LAYOUT);
            this.service = new NavigationService(space, RouteCostModel.standard(),
                    (ship, at) -> Optional.ofNullable(where.get(ship)), () -> tick);
            service.rebuild(charts(), registry);
        }

        /** Puts a ship in space at a world point, in whichever system the catalog says it is. */
        public void placeInSpace(ShipKey ship, WorldPoint at) {
            where.put(ship, RouteOrigin.inSpace(service.catalog(), space, at, tick).orElseThrow());
        }

        /** Puts a ship near a body: a little outside its arrival radius, on the side away from its parent. */
        public void placeNear(ShipKey ship, CelestialKey body, double beyondArrival) {
            WorldPoint at = space.worldPositionOf(body, tick).orElseThrow();
            double arrival = service.catalog().destination(body).orElseThrow().arrivalRadiusMetres();
            placeInSpace(ship, new WorldPoint(at.x() + arrival + beyondArrival, at.y(), at.z()));
        }

        public WorldPoint position(CelestialKey body) {
            return space.worldPositionOf(body, tick).orElseThrow();
        }
    }
}
