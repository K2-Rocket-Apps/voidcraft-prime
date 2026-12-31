package dev.voidcraft.domain.survey;

import static dev.voidcraft.domain.navigation.NavigationFixtures.BARNARD;
import static dev.voidcraft.domain.navigation.NavigationFixtures.EARTH;
import static dev.voidcraft.domain.navigation.NavigationFixtures.LUNA;
import static dev.voidcraft.domain.navigation.NavigationFixtures.LUNA_LOW;
import static dev.voidcraft.domain.navigation.NavigationFixtures.MARS;
import static dev.voidcraft.domain.navigation.NavigationFixtures.SHIP;
import static dev.voidcraft.domain.navigation.NavigationFixtures.SOL;
import static dev.voidcraft.domain.navigation.NavigationFixtures.SOL_CENTAURI;
import static dev.voidcraft.domain.navigation.NavigationFixtures.CENTAURI;
import static dev.voidcraft.domain.navigation.NavigationFixtures.SOL_BARNARD;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.navigation.NavigationFixtures;
import dev.voidcraft.model.celestial.CelestialKey;
import dev.voidcraft.model.component.ComponentGrade;
import dev.voidcraft.model.navigation.ChartLevel;
import dev.voidcraft.model.navigation.DisclosedFeature;
import dev.voidcraft.model.navigation.KnowledgeState;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.survey.ChartFind;
import dev.voidcraft.model.survey.SurveyInstrument;
import dev.voidcraft.model.survey.WarpSurvey;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Master plan R10 and Q13 ("survey the destination during warp: yes, charts only"): a ship in warp whose planet, far
 * planet or solar system scanner works learns from the charts what is at the end of her lane before she is there, by
 * the class tables (B9), in a time set by the trip and the class, and keeps it if she drops out.
 */
class WarpDestinationSurveyTest {

    private final NavigationFixtures.Rig rig = new NavigationFixtures.Rig();
    private final SpaceSurveyLog log = new SpaceSurveyLog();
    private final WarpDestinationSurvey survey = new WarpDestinationSurvey(log);

    private ChartLevel level(CelestialKey key) {
        return rig.service.knowledge().levelOf(SHIP, rig.service.catalog().destination(key).orElseThrow());
    }

    /** Where she comes out: so far beyond a body's arrival radius, on the side away from its parent. */
    private WorldPoint near(CelestialKey body, double beyond) {
        WorldPoint at = rig.position(body);
        double arrival = rig.service.catalog().destination(body).orElseThrow().arrivalRadiusMetres();
        return new WorldPoint(at.x() + arrival + beyond, at.y(), at.z());
    }

    private WarpDestinationSurvey.Transit toSol(WorldPoint arrival, int reached) {
        return new WarpDestinationSurvey.Transit(SOL_CENTAURI, SOL, arrival, reached);
    }

    private List<ChartFind> step(WarpDestinationSurvey.Transit transit, SurveyInstrument instrument,
            ComponentGrade grade, long tick) {
        return survey.step(rig.service, SHIP, transit, Map.of(instrument, grade), tick);
    }

    @Test
    @DisplayName("a far planet scanner from CAPITAL reads her whole destination system before she arrives")
    void wholeSystemAhead() {
        WorldPoint arrival = near(EARTH, 50_000);
        assertEquals(ChartLevel.CHARTED, level(MARS), "Mars starts charted");
        step(toSol(arrival, 0), SurveyInstrument.DEEP_PLANET_SCANNER, ComponentGrade.CAPITAL, 100);
        List<ChartFind> finds = step(toSol(arrival, 700), SurveyInstrument.DEEP_PLANET_SCANNER,
                ComponentGrade.CAPITAL, 120);
        assertEquals(ChartLevel.SURVEYED, level(MARS), "surveyed from the corridor");
        ChartFind mars = finds.stream().filter(find -> find.destination().equals(MARS)).findFirst().orElseThrow();
        assertEquals(new ChartFind(MARS, ChartLevel.SURVEYED, SurveyInstrument.DEEP_PLANET_SCANNER,
                ComponentGrade.CAPITAL, 120, SOL_CENTAURI, SOL), mars, "which sensor found it, and when");
        assertEquals(finds, log.finds(SHIP).subList(log.finds(SHIP).size() - finds.size(), log.finds(SHIP).size()),
                "saved in her survey log");
        assertTrue(log.entries(SHIP).isEmpty(), "charts only: no space object is read from the corridor");
    }

    @Test
    @DisplayName("the class tables: a LIGHT far planet scanner reads only the bodies near where she comes out")
    void lightFarPlanetNearBodiesOnly() {
        step(toSol(near(EARTH, 50_000), 0), SurveyInstrument.DEEP_PLANET_SCANNER, ComponentGrade.LIGHT, 100);
        step(toSol(near(EARTH, 50_000), 1000), SurveyInstrument.DEEP_PLANET_SCANNER, ComponentGrade.LIGHT, 120);
        assertEquals(ChartLevel.CHARTED, level(MARS), "Mars is an AU away from Earth: out of a LIGHT scanner's reach");

        NavigationFixtures.Rig other = new NavigationFixtures.Rig();
        WarpDestinationSurvey second = new WarpDestinationSurvey(new SpaceSurveyLog());
        WorldPoint byMars = new WorldPoint(other.position(MARS).x() + 130_000 + 500_000, other.position(MARS).y(),
                other.position(MARS).z());
        second.step(other.service, SHIP, toSol(byMars, 0), Map.of(SurveyInstrument.DEEP_PLANET_SCANNER,
                ComponentGrade.LIGHT), 100);
        second.step(other.service, SHIP, toSol(byMars, 1000), Map.of(SurveyInstrument.DEEP_PLANET_SCANNER,
                ComponentGrade.LIGHT), 120);
        assertEquals(ChartLevel.SURVEYED, other.service.knowledge().levelOf(SHIP,
                other.service.catalog().destination(MARS).orElseThrow()), "500 km out is within 1,000 km");
    }

    @Test
    @DisplayName("a resolving planet scanner names a partly hidden feature ahead; a hidden one is never shown")
    void resolvesButNeverHidden() {
        step(toSol(near(MARS, 10_000), 0), SurveyInstrument.PLANET_SCANNER, ComponentGrade.STRATEGIC, 100);
        step(toSol(near(MARS, 10_000), 1000), SurveyInstrument.PLANET_SCANNER, ComponentGrade.STRATEGIC, 120);
        assertEquals(ChartLevel.RESOLVED, level(MARS));
        List<DisclosedFeature> features = rig.service.catalog().destination(MARS).orElseThrow().details()
                .disclosedFeatures(level(MARS));
        assertEquals(KnowledgeState.KNOWN, features.get(0).state());

        survey.step(rig.service, SHIP, new WarpDestinationSurvey.Transit(SOL_BARNARD, SOL, near(LUNA, 1_000), 0),
                Map.of(SurveyInstrument.PLANET_SCANNER, ComponentGrade.STRATEGIC), 200);
        survey.step(rig.service, SHIP, new WarpDestinationSurvey.Transit(SOL_BARNARD, SOL, near(LUNA, 1_000), 1000),
                Map.of(SurveyInstrument.PLANET_SCANNER, ComponentGrade.STRATEGIC), 220);
        assertTrue(level(LUNA_LOW).atLeast(ChartLevel.RESOLVED));
        assertEquals(List.of(), rig.service.catalog().destination(LUNA_LOW).orElseThrow().details()
                .disclosedFeatures(level(LUNA_LOW)), "the hidden minefield stays hidden");
    }

    @Test
    @DisplayName("a solar system scanner from CAPITAL surveys the stars at the ends of her destination's lanes")
    void laneStarsAhead() {
        assertEquals(ChartLevel.CHARTED, level(BARNARD));
        step(toSol(near(EARTH, 50_000), 0), SurveyInstrument.STELLAR_SCANNER, ComponentGrade.CAPITAL, 100);
        step(toSol(near(EARTH, 50_000), 1000), SurveyInstrument.STELLAR_SCANNER, ComponentGrade.CAPITAL, 120);
        assertEquals(ChartLevel.SURVEYED, level(BARNARD), "Barnard's Star is one lane out of Sol");
        assertEquals(ChartLevel.SURVEYED, level(CENTAURI));
    }

    @Test
    @DisplayName("it takes the share of the trip her class needs: LIGHT 90%, STRATEGIC 30%")
    void timeByClass() {
        assertEquals(900, WarpDestinationSurvey.shareOfTripPermille(ComponentGrade.LIGHT));
        assertEquals(750, WarpDestinationSurvey.shareOfTripPermille(ComponentGrade.STANDARD));
        assertEquals(600, WarpDestinationSurvey.shareOfTripPermille(ComponentGrade.CAPITAL));
        assertEquals(450, WarpDestinationSurvey.shareOfTripPermille(ComponentGrade.SUPERCAPITAL));
        assertEquals(300, WarpDestinationSurvey.shareOfTripPermille(ComponentGrade.STRATEGIC));
        WorldPoint byMars = near(MARS, 50_000);
        step(toSol(byMars, 0), SurveyInstrument.PLANET_SCANNER, ComponentGrade.LIGHT, 100);
        step(toSol(byMars, 600), SurveyInstrument.PLANET_SCANNER, ComponentGrade.LIGHT, 120);
        assertEquals(ChartLevel.CHARTED, level(MARS), "60% of the trip is not enough for a LIGHT scanner");
        assertEquals(666, WarpDestinationSurvey.donePermille(log.warpSurvey(SHIP).orElseThrow().tracks().get(0)));
        step(toSol(byMars, 600), SurveyInstrument.PLANET_SCANNER, ComponentGrade.LIGHT, 140);
        assertEquals(ChartLevel.CHARTED, level(MARS), "standing passes add nothing: the trip is what counts");
        step(toSol(byMars, 900), SurveyInstrument.PLANET_SCANNER, ComponentGrade.LIGHT, 160);
        assertEquals(ChartLevel.SURVEYED, level(MARS), "done at 90%, before she is there");

        NavigationFixtures.Rig fast = new NavigationFixtures.Rig();
        WarpDestinationSurvey strategic = new WarpDestinationSurvey(new SpaceSurveyLog());
        strategic.step(fast.service, SHIP, toSol(byMars, 0), Map.of(SurveyInstrument.PLANET_SCANNER,
                ComponentGrade.STRATEGIC), 100);
        strategic.step(fast.service, SHIP, toSol(byMars, 300), Map.of(SurveyInstrument.PLANET_SCANNER,
                ComponentGrade.STRATEGIC), 120);
        assertEquals(ChartLevel.RESOLVED, fast.service.knowledge().levelOf(SHIP,
                fast.service.catalog().destination(MARS).orElseThrow()), "a STRATEGIC scanner is done at 30%");
    }

    @Test
    @DisplayName("an instrument that stops working pauses; with none working nothing is learned at all")
    void pausedAndNone() {
        WorldPoint byMars = near(MARS, 50_000);
        step(toSol(byMars, 0), SurveyInstrument.PLANET_SCANNER, ComponentGrade.STANDARD, 100);
        step(toSol(byMars, 400), SurveyInstrument.PLANET_SCANNER, ComponentGrade.STANDARD, 120);
        survey.step(rig.service, SHIP, toSol(byMars, 800), Map.of(), 140);
        assertEquals(400, log.warpSurvey(SHIP).orElseThrow().tracks().get(0).travelledPermille(),
                "unpowered while she flew from 400 to 800: that stretch does not count");
        assertEquals(ChartLevel.CHARTED, level(MARS));
        step(toSol(byMars, 1000), SurveyInstrument.PLANET_SCANNER, ComponentGrade.STANDARD, 160);
        assertEquals(ChartLevel.CHARTED, level(MARS), "600 of the 750 it needs");

        NavigationFixtures.Rig bare = new NavigationFixtures.Rig();
        SpaceSurveyLog empty = new SpaceSurveyLog();
        WarpDestinationSurvey none = new WarpDestinationSurvey(empty);
        none.step(bare.service, SHIP, toSol(byMars, 0), Map.of(), 100);
        none.step(bare.service, SHIP, toSol(byMars, 1000), Map.of(), 120);
        assertTrue(empty.finds(SHIP).isEmpty());
        assertTrue(empty.warpSurvey(SHIP).isEmpty(), "no survey without an instrument that reads");
    }

    @Test
    @DisplayName("a ship that drops out keeps what she had; a RESUME down the same lane goes on from there")
    void dropOutKeepsAndResumeGoesOn() {
        WorldPoint byMars = near(MARS, 50_000);
        Map<SurveyInstrument, ComponentGrade> both = Map.of(SurveyInstrument.PLANET_SCANNER, ComponentGrade.STRATEGIC,
                SurveyInstrument.DEEP_PLANET_SCANNER, ComponentGrade.CAPITAL);
        survey.step(rig.service, SHIP, toSol(byMars, 0), both, 100);
        survey.step(rig.service, SHIP, toSol(byMars, 400), both, 120);
        assertEquals(ChartLevel.RESOLVED, level(MARS), "the STRATEGIC planet scanner was done at 300");
        List<ChartFind> had = log.finds(SHIP);
        assertFalse(had.isEmpty());
        // She drops out at 400: nothing steps her while she is out of warp, and nothing is taken from her.
        assertEquals(ChartLevel.RESOLVED, level(MARS));
        assertEquals(had, log.finds(SHIP));
        assertEquals(400, track(SurveyInstrument.DEEP_PLANET_SCANNER).travelledPermille());
        assertEquals(666, WarpDestinationSurvey.donePermille(track(SurveyInstrument.DEEP_PLANET_SCANNER)));
        // RESUME: the same lane on from 400.
        survey.step(rig.service, SHIP, toSol(byMars, 400), both, 400);
        survey.step(rig.service, SHIP, toSol(byMars, 700), both, 420);
        assertEquals(600, track(SurveyInstrument.DEEP_PLANET_SCANNER).travelledPermille(),
                "400 before the drop-out and 300 after, up to the 600 a CAPITAL scanner needs");
        assertEquals(1000, WarpDestinationSurvey.donePermille(track(SurveyInstrument.DEEP_PLANET_SCANNER)));
        assertTrue(log.finds(SHIP).containsAll(had));
    }

    private WarpSurvey.Track track(SurveyInstrument instrument) {
        return log.warpSurvey(SHIP).orElseThrow().tracks().stream().filter(t -> t.instrument() == instrument)
                .findFirst().orElseThrow();
    }

    @Test
    @DisplayName("a warp to somewhere else is a new survey; the old finds stay in her log")
    void newDestination() {
        WorldPoint byMars = near(MARS, 50_000);
        step(toSol(byMars, 0), SurveyInstrument.PLANET_SCANNER, ComponentGrade.STRATEGIC, 100);
        step(toSol(byMars, 1000), SurveyInstrument.PLANET_SCANNER, ComponentGrade.STRATEGIC, 120);
        int found = log.finds(SHIP).size();
        assertTrue(found > 0);
        WorldPoint centauri = rig.position(CENTAURI);
        survey.step(rig.service, SHIP, new WarpDestinationSurvey.Transit(SOL_CENTAURI, CENTAURI, centauri, 0),
                Map.of(SurveyInstrument.PLANET_SCANNER, ComponentGrade.STRATEGIC), 300);
        WarpSurvey now = log.warpSurvey(SHIP).orElseThrow();
        assertEquals(CENTAURI, now.toward());
        assertEquals(0, now.tracks().get(0).travelledPermille());
        assertEquals(found, log.finds(SHIP).size());
        assertFalse(log.finds(SHIP).isEmpty());
    }

    @Test
    @DisplayName("a later trip down the same lane to the same end goes on with that survey from where she is then")
    void sameLaneAgain() {
        WorldPoint byMars = near(MARS, 50_000);
        // First trip: the planet scanner works only for the first 100 permille, then is off to the end.
        step(toSol(byMars, 0), SurveyInstrument.PLANET_SCANNER, ComponentGrade.STRATEGIC, 100);
        step(toSol(byMars, 100), SurveyInstrument.PLANET_SCANNER, ComponentGrade.STRATEGIC, 120);
        survey.step(rig.service, SHIP, toSol(byMars, 1000), Map.of(), 140);
        assertEquals(100, log.warpSurvey(SHIP).orElseThrow().tracks().get(0).travelledPermille());
        // A second trip down the same lane, from its start: her lane clock starts again where she is.
        step(toSol(byMars, 0), SurveyInstrument.PLANET_SCANNER, ComponentGrade.STRATEGIC, 200);
        step(toSol(byMars, 150), SurveyInstrument.PLANET_SCANNER, ComponentGrade.STRATEGIC, 220);
        WarpSurvey again = log.warpSurvey(SHIP).orElseThrow();
        assertEquals(250, again.tracks().get(0).travelledPermille(), "100 from the first trip, 150 on this one");
        assertEquals(150, again.lastReachedPermille());
        assertEquals(100, again.startedTick(), "the same survey");
    }
}
