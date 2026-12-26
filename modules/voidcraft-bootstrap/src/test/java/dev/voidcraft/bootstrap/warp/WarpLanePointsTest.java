package dev.voidcraft.bootstrap.warp;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.bootstrap.navigation.NavigationRuntime;
import dev.voidcraft.bootstrap.space.SpaceContentFiles;
import dev.voidcraft.domain.navigation.NavigationChartsParser;
import dev.voidcraft.domain.navigation.NavigationService;
import dev.voidcraft.domain.navigation.NavigationSpace;
import dev.voidcraft.domain.navigation.RouteCostModel;
import dev.voidcraft.domain.planet.PlanetIntercept;
import dev.voidcraft.domain.space.CelestialRegistry;
import dev.voidcraft.domain.space.RegistryLimits;
import dev.voidcraft.domain.warp.WarpLeg;
import dev.voidcraft.model.celestial.CelestialKey;
import dev.voidcraft.model.content.ContentContents;
import dev.voidcraft.model.planet.PlanetBinding;
import dev.voidcraft.model.planet.PlanetProfile;
import dev.voidcraft.model.planet.PlanetProfiles;
import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.space.SectorLayout;
import dev.voidcraft.model.space.WorldPoint;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalDouble;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * Where a jump beside a planet ends (ADR-0171 Amendment 9 and ADR-0181 D6 together), on the shipped charts and the
 * shipped Sol: a planet moves some 40 to 85 metres every tick, so the answer is another one every tick.
 */
class WarpLanePointsTest {

    private static final CelestialKey SOL = key("sol");
    private static final CelestialKey EARTH = key("sol/earth");
    /** What each planet with a surface world is bound at: its capture line lies as far out as in the game. */
    private static final Map<CelestialKey, PlanetBinding> BOUND = Map.of(
            EARTH, new PlanetBinding(EARTH, 1, new DimensionKey("minecraft", "overworld"), 145_000, 5_800, 0, 0),
            PlanetProfiles.LUNA.body(), binding(PlanetProfiles.LUNA),
            PlanetProfiles.MARS.body(), binding(PlanetProfiles.MARS));
    private static final long NOW = 5_000;
    /** Where she went to warp: 40 km from the middle of Sol. */
    private static final Optional<WorldPoint> LEFT = Optional.of(new WorldPoint(600, 120, 40_000));

    private final CelestialRegistry registry = new CelestialRegistry(RegistryLimits.standard());
    private final NavigationSpace space = NavigationSpace.of(registry, SectorLayout.standard());
    private final NavigationService nav = new NavigationService(space, RouteCostModel.standard(),
            (ship, tick) -> Optional.empty(), () -> NOW);
    private final WarpLanePoints lanes = new WarpLanePoints(nav, WarpLanePointsTest::captureOf, 120_000);

    WarpLanePointsTest() throws IOException {
        ContentContents pack = SpaceContentFiles.defaultPack();
        assertTrue(registry.load(pack.systems(), pack.bodies()).isClean());
        try (InputStream in = NavigationRuntime.class.getResourceAsStream(NavigationRuntime.JAR_CHARTS)) {
            nav.rebuild(NavigationChartsParser.parse(new String(in.readAllBytes(), StandardCharsets.UTF_8), "jar"),
                    registry);
        }
    }

    private static CelestialKey key(String path) {
        return new CelestialKey("voidcraft", path);
    }

    private static PlanetBinding binding(PlanetProfile profile) {
        return new PlanetBinding(profile.body(), 1, profile.surface(), profile.radiusBlocks(), 0, 0, 0);
    }

    private static OptionalDouble captureOf(CelestialKey body) {
        PlanetBinding binding = BOUND.get(body);
        return binding == null ? OptionalDouble.empty() : OptionalDouble.of(PlanetIntercept.captureRadius(binding));
    }

    private static WarpLeg jumpTo(CelestialKey body) {
        return new WarpLeg(WarpLeg.IN_SYSTEM_LANE, SOL, body, 1, 1e9, 0, "Sol", body.path());
    }

    private WorldPoint centre(CelestialKey body, long tick) {
        return space.worldPositionOf(body, tick).orElseThrow();
    }

    /** On the plane every body moves in: a ship comes out at the corridor's height, whatever theirs is. */
    private static double apart(WorldPoint a, WorldPoint b) {
        return Math.hypot(a.x() - b.x(), a.z() - b.z());
    }

    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = {"sol/earth", "sol/earth/luna", "sol/mars"})
    @DisplayName("a jump ends on the track the planet will fly once she is there, and not on it before or behind it")
    void endsAheadOfThePlanetAsItWillBe(String path) {
        CelestialKey body = key(path);
        long there = NOW + 60;
        WorldPoint out = lanes.end(jumpTo(body), LEFT, there).orElseThrow();

        double aTick = apart(centre(body, there), centre(body, there + 1));
        assertTrue(aTick > 25, path + " is a body that moves: " + aTick + " m a tick");
        double ahead = WarpRuntime.captureDropDistance(0.9 * nav.catalog().destination(body).orElseThrow()
                .arrivalRadiusMetres(), captureOf(body).orElseThrow(), 20 * aTick);
        long lead = Math.round(ahead / aTick);
        assertTrue(lead > 300, path + " is still " + lead + " ticks off when she drops out");
        assertEquals(0, apart(centre(body, there + lead), out), 1.5 * aTick,
                path + "'s centre comes over her that many ticks after she has dropped out");
    }

    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = {"sol/earth", "sol/earth/luna", "sol/mars", "sol/venus"})
    @DisplayName("whoever is outside is shown her door, three seconds before she comes, where she then comes out of it")
    void theDoorOpensWhereSheComesOut(String path) {
        CelestialKey body = key(path);
        for (long left : new long[] {60, 25, 1}) {
            WarpLanePoints.Out told = lanes.comingOut(jumpTo(body), LEFT, NOW, left).orElseThrow();
            // What the runtime places her at on the tick she gets there, by the same leg.
            WorldPoint out = lanes.at(jumpTo(body), LEFT, 1000, true, NOW + left).orElseThrow();
            assertEquals(0, apart(out, told.point()), 0.01, "metres between her door and her, " + left
                    + " ticks before she comes out ahead of " + path);
            assertEquals(lanes.direction(jumpTo(body), LEFT, NOW + left), told.along(), "she lies as she will then");
        }
    }

    @Test
    @DisplayName("a lane between two stars ends short of the far one, whenever she gets there")
    void aLaneEndsShortOfTheFarStar() {
        CelestialKey centauri = key("centauri");
        WarpLeg leg = new WarpLeg(nav.catalog().lanes().iterator().next().key(), SOL, centauri, 1, 4e16, 0, "Sol",
                "Alpha Centauri");
        WarpLanePoints.Out out = lanes.comingOut(leg, LEFT, NOW, 60).orElseThrow();
        assertEquals(120_000, apart(centre(centauri, NOW), out.point()), 1e-3);
        assertEquals(apart(centre(SOL, NOW), centre(centauri, NOW)) - 120_000,
                apart(centre(SOL, NOW), out.point()), 1e-3, "and on the straight way there");
    }
}
