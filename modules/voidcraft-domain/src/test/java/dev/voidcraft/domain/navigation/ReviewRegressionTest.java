package dev.voidcraft.domain.navigation;

import static dev.voidcraft.domain.navigation.NavigationFixtures.EARTH;
import static dev.voidcraft.domain.navigation.NavigationFixtures.SHIP;
import static dev.voidcraft.domain.navigation.NavigationFixtures.SOL;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.navigation.ChartLevel;
import dev.voidcraft.model.navigation.LegMode;
import dev.voidcraft.model.navigation.RouteFault;
import dev.voidcraft.model.navigation.RoutePreference;
import dev.voidcraft.model.space.WorldPoint;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** The independent review's findings on Issue #42, each pinned by execution. */
class ReviewRegressionTest {

    private final NavigationFixtures.Rig rig = new NavigationFixtures.Rig();

    @Test
    @DisplayName("a survey stores nothing the public charts already say, and a retired ship's book is forgotten")
    void surveysStoreOnlyWhatIsNew() {
        rig.placeNear(SHIP, EARTH, 0);
        rig.service.survey(SHIP);
        NavigationKnowledge knowledge = rig.service.knowledge();
        assertTrue(knowledge.snapshot().stream().noneMatch(entry -> entry.key().equals(SOL)
                || entry.key().equals(EARTH)), "Sol and Earth are public SURVEYED: " + knowledge.snapshot());
        assertTrue(knowledge.entries() > 0, "Vael and the Reach were learned");
        long revision = knowledge.revision(SHIP);
        rig.service.survey(SHIP);
        assertEquals(revision, knowledge.revision(SHIP), "a second pass changes nothing");
        rig.service.forget(SHIP);
        assertEquals(0, knowledge.entries());
        assertEquals(0, knowledge.knowers());
    }

    @Test
    @DisplayName("a seeded revision never goes back: unchanged content keeps it, changed content passes it")
    void revisionSurvivesARestart() {
        NavigationCatalog first = rig.service.catalog();
        NavigationFixtures.Rig rebooted = new NavigationFixtures.Rig(rig.registry);
        // A fresh rig built at revision 1; seed as a save at revision 7 of the same content would.
        NavigationService fresh = new NavigationService(rig.space, RouteCostModel.standard(),
                (ship, tick) -> java.util.Optional.empty(), () -> 0L);
        fresh.seedRevision(7, first.fingerprint());
        assertEquals(7, fresh.rebuild(NavigationFixtures.charts(), rig.registry).revision());
        NavigationService changed = new NavigationService(rig.space, RouteCostModel.standard(),
                (ship, tick) -> java.util.Optional.empty(), () -> 0L);
        changed.seedRevision(7, first.fingerprint() + 1);
        assertEquals(8, changed.rebuild(NavigationFixtures.charts(), rig.registry).revision());
        assertEquals(1, rebooted.service.catalog().revision(), "unseeded, a first build is revision 1");
    }

    @Test
    @DisplayName("on a planet of the system asked for she is ALREADY_THERE, not without a route")
    void surfaceToItsOwnSystem() {
        rig.where.put(SHIP, new RouteOrigin.OnSurface(EARTH));
        assertEquals(RouteFault.ALREADY_THERE,
                rig.service.plan(SHIP, SOL, RoutePreference.FASTEST).fault().orElseThrow());
    }

    @Test
    @DisplayName("inside an uncharted body's arrival radius, a route starts from her position, not from that body")
    void unchartedBodyIsNotAnOrigin() {
        WorldPoint tessaly = rig.position(NavigationFixtures.TESSALY);
        rig.service.knowledge().raise(SHIP, NavigationFixtures.CENTAURI, ChartLevel.SURVEYED);
        rig.placeInSpace(SHIP, tessaly);
        var plan = rig.service.plan(SHIP, NavigationFixtures.BARNARD, RoutePreference.FASTEST).plan().orElseThrow();
        assertEquals(LegMode.WARP, plan.legs().get(0).mode());
        assertTrue(plan.legs().get(0).from().isEmpty());
    }
}
