package dev.voidcraft.domain.navigation;

import static dev.voidcraft.domain.navigation.NavigationFixtures.BARNARD;
import static dev.voidcraft.domain.navigation.NavigationFixtures.EARTH;
import static dev.voidcraft.domain.navigation.NavigationFixtures.LUNA_LOW;
import static dev.voidcraft.domain.navigation.NavigationFixtures.MARS;
import static dev.voidcraft.domain.navigation.NavigationFixtures.OTHER;
import static dev.voidcraft.domain.navigation.NavigationFixtures.REACH;
import static dev.voidcraft.domain.navigation.NavigationFixtures.SHIP;
import static dev.voidcraft.domain.navigation.NavigationFixtures.VAEL;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.celestial.CelestialKey;
import dev.voidcraft.model.navigation.ChartLevel;
import dev.voidcraft.model.navigation.Destination;
import dev.voidcraft.model.navigation.DisclosedFeature;
import dev.voidcraft.model.navigation.KnowledgeState;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** ADR-0169 D4: what each ship's charts disclose, and how they grow. */
class NavigationKnowledgeTest {

    private final NavigationFixtures.Rig rig = new NavigationFixtures.Rig();

    private Destination destination(CelestialKey key) {
        return rig.service.catalog().destination(key).orElseThrow();
    }

    private ChartLevel level(CelestialKey key) {
        return rig.service.knowledge().levelOf(SHIP, destination(key));
    }

    @Test
    @DisplayName("charted-only discloses no features at all; surveyed discloses known ones and suspects partial ones")
    void disclosureByLevel() {
        Destination mars = destination(MARS);
        assertEquals(List.of(), mars.details().disclosedFeatures(ChartLevel.CHARTED),
                "not even that something is suspected");
        List<DisclosedFeature> surveyed = mars.details().disclosedFeatures(ChartLevel.SURVEYED);
        assertEquals(1, surveyed.size());
        assertEquals(KnowledgeState.UNCERTAIN, surveyed.get(0).state());
        assertEquals("", surveyed.get(0).label(), "a suspected feature carries no label");
        assertEquals(0, surveyed.get(0).severity(), "and no severity");
        assertEquals(List.of(), destination(LUNA_LOW).details().disclosedFeatures(ChartLevel.SURVEYED),
                "a hidden feature is never disclosed");
    }

    @Test
    @DisplayName("a ship near Mars surveys it; another ship's charts are untouched")
    void surveyIsPerShip() {
        assertEquals(ChartLevel.CHARTED, level(MARS));
        rig.placeNear(SHIP, MARS, 10_000);
        assertTrue(rig.service.survey(SHIP) > 0);
        assertEquals(ChartLevel.SURVEYED, level(MARS));
        assertEquals(ChartLevel.CHARTED, rig.service.knowledge().levelOf(OTHER, destination(MARS)),
                "charts are the ship's own");
        assertEquals(0, rig.service.survey(SHIP), "a second pass raises nothing");
    }

    @Test
    @DisplayName("far from a body its subtree is charted, not surveyed; surveying Vael's neighbour charts its region")
    void farAndAncestors() {
        rig.placeNear(SHIP, EARTH, 0);
        rig.service.survey(SHIP);
        assertEquals(ChartLevel.CHARTED, level(MARS), "Mars is a long way from Earth");
        assertEquals(ChartLevel.CHARTED, level(VAEL), "the lane's far end is charted");
        assertEquals(ChartLevel.CHARTED, level(REACH), "and the region above it, so the map can browse to it");
        assertFalse(level(VAEL).atLeast(ChartLevel.SURVEYED));
        assertEquals(ChartLevel.CHARTED, level(BARNARD));
    }

    @Test
    @DisplayName("levels only rise, revisions count changes, and a save restores them")
    void raiseRestore() {
        NavigationKnowledge knowledge = new NavigationKnowledge();
        assertTrue(knowledge.raise(SHIP, VAEL, ChartLevel.SURVEYED));
        assertFalse(knowledge.raise(SHIP, VAEL, ChartLevel.CHARTED), "never lowered");
        assertEquals(1L, knowledge.revision(SHIP));
        assertEquals(0L, knowledge.revision(OTHER));
        NavigationKnowledge restored = new NavigationKnowledge();
        restored.restore(knowledge.snapshot());
        assertEquals(knowledge.snapshot(), restored.snapshot());
        assertEquals(ChartLevel.SURVEYED, restored.levelOf(SHIP, destination(VAEL)));
    }
}
