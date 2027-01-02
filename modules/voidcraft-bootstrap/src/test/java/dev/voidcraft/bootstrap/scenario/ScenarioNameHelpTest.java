package dev.voidcraft.bootstrap.scenario;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.adapter.fake.FakeShipWorld;
import dev.voidcraft.model.space.WorldPoint;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * The owner, 2027-01-02: he typed {@code scenario tractor} three times and {@code scenario bringintractor} once, and
 * got an incomplete command and a bare refusal. A name that is not a scenario is answered with the closest real
 * ones, and never starts one of them; the tractor films are named where he looks for them.
 */
class ScenarioNameHelpTest {

    private static final UUID PLAYER = UUID.fromString("00000000-0000-0000-0000-000000001102");

    private ScenarioHarness harness;
    private ScenarioManager manager;

    @BeforeEach
    void setUp() {
        harness = new ScenarioHarness();
        manager = new ScenarioManager(ScenarioCatalog.builtIn(), harness.systems,
                new FakeScenarioStage(harness.world));
    }

    @Test
    void whatHeTypedPointsToTheFilmHeMeant() {
        Map<String, String> meant = Map.of("bringintractor", "bringin", "tractorbringin", "bringin",
                "tractor-towline", "towline", "bring-in", "bringin", "tow-line", "towline", "push", "pushoff");
        List<String> ids = manager.names();
        meant.forEach((typed, film) -> {
            List<String> closest = ScenarioNames.closest(typed, ids);
            assertTrue(!closest.isEmpty() && closest.get(0).equals(film), typed + " -> " + closest);
        });
    }

    @Test
    void theRefusalSaysDidYouMeanAndStartsNothing() {
        ScenarioException refused = assertThrows(ScenarioException.class,
                () -> manager.start("bringintractor", request()));
        assertTrue(refused.getMessage().startsWith("no scenario called bringintractor; did you mean: bringin"),
                refused.getMessage());
        assertTrue(manager.active().isEmpty(), "nothing the player did not name was started");
        String asked = manager.startRefusal("tow-line").orElseThrow();
        assertTrue(asked.startsWith("no scenario called tow-line; did you mean: towline"), asked);
    }

    @Test
    void theRefusalGivesTheExactLineToType() {
        Map<String, String> lines = Map.of("bringintractor", "/voidcraftdev scenario tractor bringin",
                "tractorbringin", "/voidcraftdev scenario tractor bringin",
                "tow-line", "/voidcraftdev scenario tractor towline",
                "bringinwatch", "/voidcraftdev scenario tractor bringin watch",
                "dogfigt", "/voidcraftdev scenario dogfight");
        lines.forEach((typed, line) -> {
            String refusal = manager.startRefusal(typed).orElseThrow();
            assertTrue(refusal.endsWith("; type " + line), typed + ": " + refusal);
        });
        ScenarioException refused = assertThrows(ScenarioException.class,
                () -> manager.start("bringintractor", request()));
        assertTrue(refused.getMessage().endsWith("; type /voidcraftdev scenario tractor bringin"),
                refused.getMessage());
    }

    @Test
    void bringinAloneIsTheFilmItself() {
        assertTrue(manager.startRefusal("bringin").isEmpty(), "scenario bringin starts the film it names");
    }

    @Test
    void aNameNothingIsNearStillPointsToTheList() {
        String refusal = manager.startRefusal("qqqqqqqq").orElseThrow();
        assertEquals("no scenario called qqqqqqqq; /voidcraftdev scenario list", refusal);
    }

    @Test
    void theTractorFilmsAreAnsweredWithTheExactLinesToType() {
        List<String> lines = manager.tractorFilms();
        for (String film : List.of("towline", "pushoff", "bringin")) {
            assertTrue(lines.stream().anyMatch(line -> line.trim().startsWith("/voidcraftdev scenario tractor " + film
                    + " ")), film + ": " + lines);
        }
        assertTrue(lines.stream().anyMatch(line -> line.trim().startsWith("/voidcraftdev scenario tow ")),
                lines::toString);
        assertTrue(lines.stream().anyMatch(line -> line.contains(" watch")), "the watch half is named too");
    }

    @Test
    void theListNamesTheTractorFilms() {
        List<String> list = manager.list();
        assertTrue(list.stream().anyMatch(line -> line.contains("/voidcraftdev scenario tractor towline")),
                list::toString);
        assertTrue(list.containsAll(manager.tractorFilms()), list::toString);
    }

    private static ScenarioStartRequest request() {
        return new ScenarioStartRequest(FakeShipWorld.OVERWORLD, new WorldPoint(0.5, 64, 0.5), 0f,
                Optional.of(PLAYER));
    }
}
