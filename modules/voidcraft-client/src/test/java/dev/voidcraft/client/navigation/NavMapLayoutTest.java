package dev.voidcraft.client.navigation;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.contract.navigation.NavMapView;
import dev.voidcraft.model.celestial.CelestialKey;
import dev.voidcraft.model.navigation.ChartLevel;
import dev.voidcraft.model.navigation.DestinationTier;
import dev.voidcraft.model.navigation.DisclosedFeature;
import dev.voidcraft.model.navigation.DistanceFrame;
import dev.voidcraft.model.navigation.FeatureCategory;
import dev.voidcraft.model.navigation.KnowledgeState;
import dev.voidcraft.model.navigation.LegMode;
import dev.voidcraft.model.navigation.RouteFault;
import dev.voidcraft.model.navigation.RoutePreference;
import dev.voidcraft.model.navigation.SecurityLevel;
import dev.voidcraft.model.planet.CubeFace;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.OptionalDouble;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** ADR-0169 D7: the map's geometry, its scale, and its text alternative, without a game. */
class NavMapLayoutTest {

    private static NavMapView.Place place(String path, DestinationTier tier, ChartLevel level) {
        return new NavMapView.Place(new CelestialKey("voidcraft", path), tier, path, level);
    }

    private static NavMapView system(int children, Optional<NavMapView.Selection> selection) {
        List<NavMapView.MapNode> nodes = new ArrayList<>();
        for (int i = 0; i < children; i++) {
            double radius = 500_000.0 * (i + 1);
            nodes.add(new NavMapView.MapNode(place("sol/p" + i, DestinationTier.BODY, i % 2 == 0
                    ? ChartLevel.SURVEYED : ChartLevel.CHARTED), new NavMapView.MapPoint(radius * Math.cos(i),
                    radius * Math.sin(i)), 0, Optional.empty(), i == 0, i == 2 ? 1 : 0, 0,
                    i == 0 ? Optional.of(SecurityLevel.SECURE) : Optional.empty()));
        }
        return new NavMapView(3, 1, place("sol", DestinationTier.SYSTEM, ChartLevel.SURVEYED),
                NavMapView.Frame.SPACE, 100_000, List.of(place("milky_way", DestinationTier.GALAXY,
                        ChartLevel.CHARTED)), nodes, 0, 1, Optional.of(new NavMapView.MapPoint(1_500_000, 0)),
                Optional.of(place("sol/p0", DestinationTier.BODY, ChartLevel.SURVEYED)), List.of(), selection,
                Optional.empty());
    }

    @Test
    @DisplayName("the farthest place fits inside the area at zoom 1, zoom scales about the centre, pan moves it")
    void fitsAndZooms() {
        NavMapView view = system(5, Optional.empty());
        NavMapLayout.Frame frame = NavMapLayout.layout(view, 0, 0, 400, 300, 1.0, 0, 0);
        for (NavMapLayout.Placed placed : frame.placed()) {
            assertTrue(placed.x() >= 0 && placed.x() < 400 && placed.y() >= 0 && placed.y() < 300, placed.toString());
        }
        NavMapLayout.Frame zoomed = NavMapLayout.layout(view, 0, 0, 400, 300, 2.0, 0, 0);
        assertEquals(frame.metresPerPixel() / 2.0, zoomed.metresPerPixel(), 1e-9);
        NavMapLayout.Frame panned = NavMapLayout.layout(view, 0, 0, 400, 300, 1.0, 30, -10);
        assertEquals(frame.placed().get(3).x() + 30, panned.placed().get(3).x());
        assertEquals(frame.placed().get(3).y() - 10, panned.placed().get(3).y());
        assertEquals(64.0, NavMapLayout.clampZoom(1e9));
        assertEquals(1.0, NavMapLayout.clampZoom(Double.NaN));
        NavMapLayout.Placed first = frame.placed().get(0);
        assertEquals(Optional.of(0), frame.hit(first.x() + 2, first.y() - 1, 8));
    }

    @Test
    @DisplayName("the scale bar is a round number of the frame's unit and no wider than a fifth of the area")
    void scaleBar() {
        NavMapLayout.Frame frame = NavMapLayout.layout(system(5, Optional.empty()), 0, 0, 500, 300, 1.0, 0, 0);
        assertTrue(frame.scaleBarPixels() <= 100 && frame.scaleBarPixels() > 0, "" + frame.scaleBarPixels());
        assertTrue(frame.scaleBarLabel().endsWith(" km"), frame.scaleBarLabel());
        String digits = frame.scaleBarLabel().replace(" km", "").replace(",", "");
        assertTrue(digits.startsWith("1") || digits.startsWith("2") || digits.startsWith("5"), digits);
    }

    @Test
    @DisplayName("a surface chart is ADR-0163's 3 by 2 atlas, each site inside its own face")
    void atlas() {
        List<NavMapView.MapNode> sites = List.of(
                new NavMapView.MapNode(place("site/a", DestinationTier.SURFACE_TARGET, ChartLevel.SURVEYED),
                        new NavMapView.MapPoint(0, 0), 0, Optional.of(CubeFace.POS_Y), false, 0, 0, Optional.empty()),
                new NavMapView.MapNode(place("site/b", DestinationTier.SURFACE_TARGET, ChartLevel.CHARTED),
                        new NavMapView.MapPoint(60_000, -60_000), 0, Optional.of(CubeFace.NEG_Z), false, 0, 0,
                        Optional.empty()));
        NavMapView view = new NavMapView(1, 1, place("orbit/low", DestinationTier.ORBIT, ChartLevel.SURVEYED),
                NavMapView.Frame.SURFACE_CHART, 0, List.of(), sites, 0, 1, Optional.empty(), Optional.empty(),
                List.of(), Optional.empty(), Optional.empty());
        NavMapLayout.Frame frame = NavMapLayout.layout(view, 0, 0, 300, 200, 1.0, 0, 0);
        assertEquals(6, frame.faceCells().size());
        for (int i = 0; i < sites.size(); i++) {
            int[] cell = frame.faceCells().get(sites.get(i).face().orElseThrow().ordinal());
            NavMapLayout.Placed placed = frame.placed().get(i);
            assertTrue(placed.x() >= cell[0] && placed.x() <= cell[0] + cell[2] && placed.y() >= cell[1]
                    && placed.y() <= cell[1] + cell[2], Arrays.toString(cell) + " " + placed);
        }
    }

    @Test
    @DisplayName("the text alternative names the frame, every place and its knowledge, and says unknown as unknown")
    void textAlternative() {
        NavMapView.Leg leg = new NavMapView.Leg(place("barnard", DestinationTier.SYSTEM, ChartLevel.CHARTED),
                LegMode.WARP, DistanceFrame.CELESTIAL_METRES, 5.96 * NavText.METRES_PER_LIGHT_YEAR, 199, true, 1, 0);
        NavMapView.Selection selection = new NavMapView.Selection(place("barnard", DestinationTier.SYSTEM,
                ChartLevel.CHARTED), List.of(DisclosedFeature.suspected(FeatureCategory.HAZARD)),
                KnowledgeState.UNKNOWN, Optional.empty(), KnowledgeState.UNKNOWN, Optional.empty(), true,
                List.of(new NavMapView.RouteOption(RoutePreference.FASTEST, Optional.empty(), List.of(leg), 199,
                        OptionalDouble.of(1.19e10), true, 42), new NavMapView.RouteOption(RoutePreference.SAFEST,
                        Optional.of(RouteFault.NO_ROUTE), List.of(), 0, OptionalDouble.empty(), false, 0)));
        List<String> lines = NavText.lines(system(4, Optional.of(selection)));
        String all = String.join("\n", lines);
        assertTrue(lines.get(0).startsWith("milky_way > sol (system)"), lines.get(0));
        assertTrue(all.contains("frame: voidcraft:space world metres from the focus, 1 world m = 100,000 m"), all);
        for (int i = 0; i < 4; i++) {
            assertTrue(all.contains("- sol/p" + i + " (body)"), all);
        }
        assertTrue(all.contains("sol/p1 (body), charted, not surveyed"), all);
        assertTrue(all.contains("hazards unknown"), "a charted-only place says its hazards are unknown");
        assertTrue(all.contains("security: unknown; faction: unknown"), all);
        assertTrue(all.contains("suspected hazard (unidentified)"), all);
        assertTrue(all.contains("fastest: 1 legs, 3 min 19 s, warp required, 11.90 GJ"), all);
        assertTrue(all.contains("warp to barnard, 5.96 ly, 3 min 19 s, unsurveyed, 1 known hazard"), all);
        assertTrue(all.contains("safest: no route: no charted way there, or every way is blocked"), all);
        assertFalse(all.contains("null"));
    }

    @Test
    @DisplayName("a full page lays out and lists well inside a frame's budget")
    void fullPageBudget() {
        NavMapView view = system(NavMapView.MAX_CHILDREN, Optional.empty());
        for (int warm = 0; warm < 2_000; warm++) {
            NavMapLayout.layout(view, 0, 0, 640, 360, 1.0 + warm % 3, 0, 0);
            NavText.lines(view);
        }
        long[] micros = new long[500];
        for (int i = 0; i < micros.length; i++) {
            long start = System.nanoTime();
            NavMapLayout.layout(view, 0, 0, 640, 360, 1.0 + i % 3, i % 7, 0);
            NavText.lines(view);
            micros[i] = (System.nanoTime() - start) / 1_000;
        }
        Arrays.sort(micros);
        System.out.printf("issue-42-map children=%d p50Us=%d p95Us=%d maxUs=%d%n", NavMapView.MAX_CHILDREN,
                micros[250], micros[475], micros[499]);
        assertTrue(micros[475] < 16_000, "the p95 of layout and text for a full page stays under one 60 Hz frame");
    }

    private static Optional<NavMapView.Selection> selected(String path, Optional<RouteFault> fault) {
        return selected(path, fault, 1_000);
    }

    private static Optional<NavMapView.Selection> selected(String path, Optional<RouteFault> fault, double metres) {
        List<NavMapView.Leg> legs = fault.isPresent() ? List.of() : List.of(new NavMapView.Leg(
                place(path, DestinationTier.BODY, ChartLevel.SURVEYED), LegMode.SUBLIGHT, DistanceFrame.WORLD_METRES,
                metres, 10, false, 0, 0));
        return Optional.of(new NavMapView.Selection(place(path, DestinationTier.BODY, ChartLevel.SURVEYED), List.of(),
                KnowledgeState.UNKNOWN, Optional.empty(), KnowledgeState.UNKNOWN, Optional.empty(), true,
                List.of(new NavMapView.RouteOption(RoutePreference.FASTEST, fault, legs, 0, OptionalDouble.empty(),
                        false, 1))));
    }

    @Test
    @DisplayName("beside the planet that is selected, with an orbit charted, the map offers its orbit")
    void offersTheOrbitOfThePlanetSheIsAt() {
        assertTrue(NavMapLayout.offersOrbitHere(system(3, selected("sol/p0", Optional.of(RouteFault.ALREADY_THERE)))),
                "she is at p0, which has charts under it: ENTER ORBIT is offered, not a dead end");
        assertFalse(NavMapLayout.offersOrbitHere(system(3, selected("sol/p1", Optional.of(RouteFault.NO_ROUTE)))),
                "she is not at p1");
        assertTrue(NavMapLayout.offersOrbitHere(system(3, selected("sol/p0", Optional.empty(), 49_000))),
                "p0 moved past its arrival radius, still within reach: a live run lost the key in 12 s");
        assertFalse(NavMapLayout.offersOrbitHere(system(3, selected("sol/p0", Optional.empty(), 51_000))),
                "farther off the route's own key is drawn");
        assertFalse(NavMapLayout.offersOrbitHere(system(3, selected("sol/p1", Optional.empty(), 1_000))),
                "p1 is near, but nothing is charted under it");
        assertFalse(NavMapLayout.offersOrbitHere(system(3, Optional.empty())), "nothing is selected");
        assertTrue(NavMapLayout.offersOrbitHere(system(3, selected("sol/p0/moon",
                Optional.of(RouteFault.ALREADY_THERE)))), "a moon sighted in the sky is not among this level's places");
        assertFalse(NavMapLayout.offersOrbitHere(system(3, selected("sol/p1", Optional.of(RouteFault.ALREADY_THERE)))),
                "p1 has nothing charted under it: no orbit to enter");
    }
}
