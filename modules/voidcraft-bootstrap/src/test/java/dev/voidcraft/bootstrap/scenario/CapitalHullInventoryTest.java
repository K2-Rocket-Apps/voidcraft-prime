package dev.voidcraft.bootstrap.scenario;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.bootstrap.devcommand.DevCascadeHull;
import dev.voidcraft.bootstrap.scenario.cosco.CoscoHull;
import dev.voidcraft.bootstrap.scenario.cosco.CoscoSpec;
import dev.voidcraft.bootstrap.scenario.cosco.HullProfile;
import dev.voidcraft.bootstrap.scenario.cosco.ScaleProbeHull;
import dev.voidcraft.model.ship.CapitalHullBound;
import dev.voidcraft.model.space.BlockRegion;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import org.junit.jupiter.api.Test;

/**
 * ADR-0082's capital cutoff, checked against every hull the project generates (Issue #337).
 *
 * <p>The cutoff ({@link CapitalHullBound#CELLS}) is a performance cutoff on a hull's voxel bound, applied to
 * every ship alike, so lowering it for the Tempest also moves every other hull whose bound lies between the
 * old value and the new. This test lists those hulls so the move is a stated fact and not a side effect: the
 * hulls below, the hulls above, and the gap the value was chosen from.
 */
class CapitalHullInventoryTest {

    /** The cutoff the previous revision of ADR-0082 used. */
    private static final long PREVIOUS_CELLS = 4_000_000L;

    /** The thousand-block sizes {@code scenario scaleprobe} offers (its size option: 25 to 1,500). */
    private static final List<Integer> PROBE_SIZES = List.of(25, 50, 100, 150, 200, 250, 500, 1_000, 1_500);

    private static final ScenarioHulls.RaiderLayout LAYOUT = new ScenarioHulls.RaiderLayout(4, 0);

    private record Hull(String name, long x, long y, long z) {

        long cells() {
            return x * y * z;
        }

        boolean capital() {
            return CapitalHullBound.reaches(x, y, z);
        }

        boolean capitalBefore() {
            return cells() >= PREVIOUS_CELLS;
        }
    }

    private static Hull of(String name, BlockRegion bounds) {
        return new Hull(name, bounds.max().x() - bounds.min().x() + 1L, bounds.max().y() - bounds.min().y() + 1L,
                bounds.max().z() - bounds.min().z() + 1L);
    }

    private static Hull of(String name, Blueprint blueprint) {
        return of(name, blueprint.asSource().bounds());
    }

    /**
     * Every hull a scenario, a spawn command, a hangar or a probe builds, with the scale probe at each of its
     * offered sizes. The cascade fixture is a box of its published extent.
     */
    private static synchronized List<Hull> inventory() {
        if (inventory == null) {
            inventory = List.copyOf(build());
        }
        return inventory;
    }

    /** The inventory, made once: regenerating both capital plans costs about twenty seconds each. */
    private static List<Hull> inventory;

    private static synchronized List<Hull> build() {
        List<Hull> hulls = new ArrayList<>();
        hulls.add(of("Endeavour", EndeavourHull.blueprint()));
        hulls.add(of("USS Strake", StrakeHull.blueprint()));
        hulls.add(of("target drone", EndeavourHull.targetDrone()));
        hulls.add(of("Tender", TenderHull.blueprint()));
        hulls.add(of("shuttle", ShuttleHull.blueprint()));
        hulls.add(of("escape pod", EscapePodHull.blueprint()));
        hulls.add(of("raider", ScenarioHulls.raider(LAYOUT)));
        hulls.add(of("gunboat", ScenarioHulls.gunboat(LAYOUT)));
        hulls.add(of("corvette", ScenarioHulls.corvette(LAYOUT)));
        hulls.add(of("torpedo boat", ScenarioHulls.torpedoBoat(LAYOUT)));
        hulls.add(of("warship", ScenarioHulls.warship()));
        hulls.add(of("bastion", ScenarioHulls.bastion()));
        hulls.add(of("capture corvette", CaptureScenario.corvette()));
        hulls.add(of("capture Endeavour", CaptureScenario.endeavour()));
        hulls.add(of("tow corvette", TowScenario.corvette()));
        hulls.add(of("tow tug", TowScenario.tug()));
        hulls.add(of("tow drone", TowScenario.drone()));
        hulls.add(new Hull("cascade fixture", DevCascadeHull.MAX_X + 1L, DevCascadeHull.MAX_Y + 1L,
                DevCascadeHull.MAX_Z + 1L));
        hulls.add(new Hull("assembler fixture plate", 32, 1, 32));
        for (int thousand : PROBE_SIZES) {
            int length = ScaleProbeScenario.lengthFor(thousand);
            hulls.add(of("scale probe " + thousand + "k (length " + length + ")", new ScaleProbeHull(length).bounds()));
        }
        for (HullProfile profile : HullProfile.values()) {
            // The bound Valkyrien Skies keeps is the extent of the blocks the generator emits, so this is the
            // hull's own bounds, not the silhouette's.
            hulls.add(of(profile.shipKey(), new CoscoHull(profile).bounds()));
        }
        return hulls;
    }

    @Test
    void theInventoryOfEveryGeneratedHull() {
        Map<String, Hull> byName = new LinkedHashMap<>();
        for (Hull hull : inventory()) {
            assertTrue(byName.put(hull.name(), hull) == null, "a hull listed once: " + hull.name());
            System.out.printf("HULLBOUND %-44s %5d x %4d x %5d = %,12d cells  before=%s now=%s%n", hull.name(),
                    hull.x(), hull.y(), hull.z(), hull.cells(), hull.capitalBefore() ? "capital" : "-",
                    hull.capital() ? "capital" : "-");
        }
    }

    @Test
    void theCutoffDoesNotMoveAnyHullThatIsNotAnIntendedCapitalOrProbe() {
        List<String> moved = new ArrayList<>();
        for (Hull hull : inventory()) {
            if (hull.capital() != hull.capitalBefore()) {
                moved.add(hull.name());
            }
        }
        // The only hulls the move reaches are the Tempest and the scale probes whose bounds lie in the band the
        // cutoff crossed: the probe is a measuring tool for exactly this cost, and each one's size is named below.
        System.out.println("HULLMOVED " + moved);
        for (String name : moved) {
            assertTrue(name.equals(HullProfile.TEMPEST.shipKey()) || name.startsWith("scale probe "),
                    name + " changed class when the cutoff moved from " + PREVIOUS_CELLS + " to "
                            + CapitalHullBound.CELLS);
        }
        assertTrue(moved.contains(HullProfile.TEMPEST.shipKey()), "the cutoff exists to take the Tempest in");
    }

    @Test
    void everyHullBelowTheCapitalClassIsFarBelowTheCutoff() {
        Map<String, Long> below = new TreeMap<>();
        long largest = 0;
        String largestName = "";
        for (Hull hull : inventory()) {
            if (!hull.capital() && !hull.name().startsWith("scale probe ")) {
                below.put(hull.name(), hull.cells());
                if (hull.cells() > largest) {
                    largest = hull.cells();
                    largestName = hull.name();
                }
            }
        }
        System.out.println("HULLGAP largest non-capital gameplay hull: " + largestName + " " + largest + " cells");
        assertTrue(largest * 10 <= CapitalHullBound.CELLS, "the largest hull below the class (" + largestName + ", "
                + largest + " cells) is at least ten times under the cutoff " + CapitalHullBound.CELLS);
    }

    @Test
    void bothCapitalHullsAreAboveTheCutoffWithRoom() {
        for (HullProfile profile : HullProfile.values()) {
            Hull hull = inventory().stream().filter(each -> each.name().equals(profile.shipKey())).findFirst()
                    .orElseThrow();
            assertTrue(hull.capital(), profile.shipKey() + " is a capital hull: " + hull);
            assertTrue(hull.cells() >= CapitalHullBound.CELLS + CapitalHullBound.CELLS / 4,
                    profile.shipKey() + " is a quarter above the cutoff or more, so a trimmed plate cannot drop her"
                            + " out of the class: " + hull.cells() + " vs " + CapitalHullBound.CELLS);
        }
    }

    @Test
    void theEndeavourAndEverySmallHullKeepValkyrienSkiesAerodynamics() {
        for (Hull hull : inventory()) {
            if (hull.name().startsWith("scale probe ") || hull.name().startsWith("USS ")) {
                continue;
            }
            assertFalse(hull.capital(), hull.name() + " flies with Valkyrien Skies' aerodynamics: " + hull);
        }
    }

    @Test
    void theCoscoIsStillTheHullAdr0082Measured() {
        // The ADR recorded her bound as 266 x 156 x 523, about 21.7 million cells; the generator's block extents
        // are within a few cells of that, and she is the capital class's upper end by an order of magnitude.
        Hull cosco = inventory().stream().filter(each -> each.name().equals(HullProfile.COSCO.shipKey())).findFirst()
                .orElseThrow();
        assertTrue(cosco.cells() > 20_000_000L && cosco.cells() < 23_000_000L, cosco.toString());
    }

    @Test
    void theMovedProbeSizesAreExactlyTheOnesInTheBand() {
        // The probe is the one tool whose hulls straddle the cutoff, so each size's class is a stated fact: sizes
        // up to 100k keep Valkyrien Skies' aerodynamics, 150k moves into the capital class with this change, and
        // 200k and up were already capital.
        Map<Integer, Boolean> capital = new TreeMap<>();
        for (int thousand : PROBE_SIZES) {
            int length = ScaleProbeScenario.lengthFor(thousand);
            Hull hull = of("probe", new ScaleProbeHull(length).bounds());
            capital.put(thousand, hull.capital());
            assertEquals(thousand >= 200, hull.capitalBefore(), thousand + "k before");
        }
        assertEquals(Map.of(25, false, 50, false, 100, false, 150, true, 200, true, 250, true, 500, true,
                1_000, true, 1_500, true), capital);
    }
}
