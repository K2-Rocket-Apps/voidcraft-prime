package dev.voidcraft.domain.navigation;

import static dev.voidcraft.domain.navigation.NavigationFixtures.BARNARD;
import static dev.voidcraft.domain.navigation.NavigationFixtures.CENTAURI;
import static dev.voidcraft.domain.navigation.NavigationFixtures.EARTH;
import static dev.voidcraft.domain.navigation.NavigationFixtures.MARS;
import static dev.voidcraft.domain.navigation.NavigationFixtures.SHIP;
import static dev.voidcraft.domain.navigation.NavigationFixtures.VAEL;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.navigation.ChartLevel;
import dev.voidcraft.model.navigation.Destination;
import dev.voidcraft.model.navigation.DisclosedFeature;
import dev.voidcraft.model.navigation.KnowledgeState;
import dev.voidcraft.model.celestial.CelestialKey;
import dev.voidcraft.model.space.WorldPoint;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** ADR-0184 D5: what the planet, far planet and solar system scanners add to a ship's charts. */
class InstrumentChartingTest {

    private final NavigationFixtures.Rig rig = new NavigationFixtures.Rig();

    private Destination destination(CelestialKey key) {
        return rig.service.catalog().destination(key).orElseThrow();
    }

    private ChartLevel level(CelestialKey key) {
        return rig.service.knowledge().levelOf(SHIP, destination(key));
    }

    @Test
    @DisplayName("a planet scanner surveys a body beyond the plain survey range but within its own reach")
    void planetScannerReach() {
        rig.placeNear(SHIP, MARS, 90_000);
        rig.service.survey(SHIP);
        assertEquals(ChartLevel.CHARTED, level(MARS), "90 km out is past the 60 km survey range");
        rig.service.survey(SHIP, InstrumentReach.NONE.withBodySurvey(100_000, false));
        assertEquals(ChartLevel.SURVEYED, level(MARS));
    }

    @Test
    @DisplayName("a resolving planet scanner names a partly concealed feature; a hidden one stays hidden")
    void resolvesPartialFeatures() {
        rig.placeNear(SHIP, MARS, 10_000);
        rig.service.survey(SHIP, InstrumentReach.NONE.withBodySurvey(400_000, true));
        assertEquals(ChartLevel.RESOLVED, level(MARS));
        List<DisclosedFeature> features = destination(MARS).details().disclosedFeatures(level(MARS));
        assertEquals(1, features.size());
        assertEquals(KnowledgeState.KNOWN, features.get(0).state());
        assertEquals("dust storms", features.get(0).label());
        assertEquals(List.of(), destination(NavigationFixtures.LUNA_LOW).details()
                .disclosedFeatures(ChartLevel.RESOLVED), "hidden is never disclosed");
    }

    @Test
    @DisplayName("a far planet scanner that reads the whole system surveys Mars from Earth")
    void wholeSystem() {
        rig.placeNear(SHIP, EARTH, 0);
        rig.service.survey(SHIP, InstrumentReach.NONE.withWholeSystem());
        assertEquals(ChartLevel.SURVEYED, level(MARS));
    }

    @Test
    @DisplayName("charting two lanes out reaches a system no lane from here touches")
    void twoLanes() {
        rig.placeInSpace(SHIP, star(CENTAURI));
        rig.service.survey(SHIP);
        assertEquals(ChartLevel.UNCHARTED, level(VAEL), "no lane from Alpha Centauri reaches Vael");
        rig.service.survey(SHIP, InstrumentReach.NONE.withLanes(1, 0, false));
        assertEquals(ChartLevel.UNCHARTED, level(VAEL), "one lane is not enough");
        assertTrue(rig.service.survey(SHIP, InstrumentReach.NONE.withLanes(2, 0, false)) > 0);
        assertEquals(ChartLevel.CHARTED, level(VAEL));
    }

    @Test
    @DisplayName("a solar system scanner surveys the stars at the ends of the lanes, then their systems")
    void laneStars() {
        rig.placeNear(SHIP, EARTH, 0);
        rig.service.survey(SHIP);
        assertEquals(ChartLevel.CHARTED, level(BARNARD));
        rig.service.survey(SHIP, InstrumentReach.NONE.withLanes(0, 1, true));
        assertEquals(ChartLevel.SURVEYED, level(BARNARD));
        assertEquals(ChartLevel.SURVEYED, level(CENTAURI));
    }

    @Test
    @DisplayName("reaches combine by taking the larger of each")
    void combine() {
        InstrumentReach a = InstrumentReach.NONE.withBodySurvey(100_000, false).withLanes(1, 0, false);
        InstrumentReach b = InstrumentReach.NONE.withBodySurvey(50_000, true).withWholeSystem().withLanes(0, 2, true);
        InstrumentReach both = a.max(b);
        assertEquals(new InstrumentReach(100_000, true, true, 1, 2, true), both);
    }

    private WorldPoint star(CelestialKey system) {
        return rig.space.worldPositionOf(system, rig.tick).orElseThrow();
    }
}
