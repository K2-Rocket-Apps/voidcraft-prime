package dev.voidcraft.domain.navigation;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.navigation.Concealment;
import dev.voidcraft.model.navigation.DestinationTier;
import dev.voidcraft.model.navigation.FeatureCategory;
import dev.voidcraft.model.navigation.NavFeature;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** ADR-0169 D2: strict, element by element, never fatal. */
class NavigationChartsParserTest {

    @Test
    @DisplayName("the fixture reads whole: tiers, light-year centres, features and concealment")
    void readsTheFixture() {
        NavigationCharts charts = NavigationFixtures.charts();
        assertEquals(java.util.List.of(), charts.refusals());
        assertEquals(14, charts.destinations().size());
        assertEquals(5, charts.lanes().size());
        assertEquals(DestinationTier.GALAXY, charts.destinations().get(0).tier());
        assertEquals(NavigationChartsParser.METRES_PER_LIGHT_YEAR,
                charts.destinations().get(1).centre().orElseThrow().z(), "1 ly is the IAU light-year in metres");
        NavFeature minefield = charts.lanes().get(4).details().features().get(0);
        assertEquals(FeatureCategory.HAZARD, minefield.category());
        assertEquals(Concealment.HIDDEN, minefield.concealment());
    }

    @Test
    @DisplayName("one bad element is refused by itself and the rest stand")
    void oneBadElement() {
        NavigationCharts charts = NavigationChartsParser.parse(NavigationFixtures.CHARTS
                .replace("\"name\": \"Mars\",", "\"name\": \"Mars\", \"colour\": \"red\",")
                .replace("\"severity\": 4}]},", "\"severity\": 9}]},"), "typo");
        assertEquals(13, charts.destinations().size());
        assertEquals(2, charts.refusals().size(), charts.refusals().toString());
        assertTrue(charts.refusals().get(0).contains("unknown member \"colour\""), charts.refusals().toString());
        assertTrue(charts.refusals().get(1).contains("severity"), charts.refusals().toString());
    }

    @Test
    @DisplayName("a newer schema, or not JSON at all, is refused whole and used for nothing")
    void refusedWhole() {
        NavigationCharts newer = NavigationChartsParser.parse(NavigationFixtures.CHARTS
                .replace("\"schema\": 1", "\"schema\": 2"), "newer");
        assertTrue(newer.destinations().isEmpty() && newer.lanes().isEmpty());
        assertTrue(newer.refusals().get(0).contains("schema 2 is not 1"), newer.refusals().toString());
        NavigationCharts garbage = NavigationChartsParser.parse("{ not json", "garbage");
        assertTrue(garbage.destinations().isEmpty());
        assertTrue(garbage.refusals().get(0).startsWith("garbage: not JSON"));
    }

    @Test
    @DisplayName("ADR-0194: a lane may need Transwarp; no other drive gates a lane, and a bad one refuses that lane")
    void requiresDrive() {
        NavigationCharts charts = NavigationChartsParser.parse("""
                {"schema": 1, "lanes": [
                  {"id": "voidcraft:lane/far", "from": "voidcraft:a", "to": "voidcraft:b",
                    "requires_drive": "transwarp"},
                  {"id": "voidcraft:lane/near", "from": "voidcraft:a", "to": "voidcraft:c"},
                  {"id": "voidcraft:lane/riptide", "from": "voidcraft:b", "to": "voidcraft:c",
                    "requires_drive": "riptide"},
                  {"id": "voidcraft:lane/plain", "from": "voidcraft:b", "to": "voidcraft:d",
                    "requires_drive": "normal"},
                  {"id": "voidcraft:lane/typo", "from": "voidcraft:c", "to": "voidcraft:d",
                    "requires_drive": "transwrap"}]}
                """, "drives");
        assertEquals(2, charts.lanes().size(), charts.refusals().toString());
        assertEquals(java.util.Optional.of(dev.voidcraft.model.warp.Warp.Kind.TRANSWARP),
                charts.lanes().get(0).requiredDrive());
        assertEquals(java.util.Optional.empty(), charts.lanes().get(1).requiredDrive(),
                "a lane that names none is flown by any drive, as every lane was");
        assertEquals(3, charts.refusals().size(), charts.refusals().toString());
        assertTrue(charts.refusals().get(0).contains("lanes[2]") && charts.refusals().get(0).contains("transwarp"),
                charts.refusals().toString());
        assertTrue(charts.refusals().get(2).contains("lanes[4]"), charts.refusals().toString());
    }

    @Test
    @DisplayName("an operator's charts lay over the jar's by key, and keep what they do not change")
    void overlay() {
        NavigationCharts jar = NavigationFixtures.charts();
        NavigationCharts operator = NavigationChartsParser.parse("""
                {"schema": 1, "destinations": [
                  {"id": "voidcraft:vael", "tier": "system", "parent": "voidcraft:vael_reach", "name": "Vael",
                    "public": "charted"}]}
                """, "operator");
        NavigationCharts merged = jar.overlaidWith(operator);
        assertEquals(jar.destinations().size(), merged.destinations().size());
        assertEquals(jar.surveyRangeMetres(), merged.surveyRangeMetres());
        assertEquals(jar.defaultRegion(), merged.defaultRegion());
        assertTrue(merged.destinations().stream().anyMatch(destination -> destination.key()
                .equals(NavigationFixtures.VAEL) && destination.publicLevel()
                .equals(dev.voidcraft.model.navigation.ChartLevel.CHARTED)));
    }
}
