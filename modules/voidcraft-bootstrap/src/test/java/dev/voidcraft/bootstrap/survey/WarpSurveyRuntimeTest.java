package dev.voidcraft.bootstrap.survey;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.bootstrap.navigation.NavigationRuntime;
import dev.voidcraft.bootstrap.space.SpaceContentFiles;
import dev.voidcraft.contract.warp.WarpSurveyCodec;
import dev.voidcraft.contract.warp.WarpSurveyProjection;
import dev.voidcraft.domain.navigation.NavigationChartsParser;
import dev.voidcraft.domain.navigation.NavigationService;
import dev.voidcraft.domain.navigation.NavigationSpace;
import dev.voidcraft.domain.navigation.RouteCostModel;
import dev.voidcraft.domain.space.CelestialRegistry;
import dev.voidcraft.domain.space.RegistryLimits;
import dev.voidcraft.domain.survey.SpaceSurveyLog;
import dev.voidcraft.domain.survey.WarpSurveyPass;
import dev.voidcraft.model.celestial.CelestialKey;
import dev.voidcraft.model.component.ComponentGrade;
import dev.voidcraft.model.content.ContentContents;
import dev.voidcraft.model.navigation.ChartLevel;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.SectorLayout;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.survey.ChartFind;
import dev.voidcraft.model.survey.SurveyAheadStatus;
import dev.voidcraft.model.survey.SurveyInstrument;
import dev.voidcraft.persistence.survey.FileSpaceSurveyStore;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * ADR-0193 over the shipped charts: a ship flying Sol to Alpha Centauri surveys Centauri from the corridor, her crew
 * are told on {@code voidcraft:warp_survey} by name and only when it changes, and what she read is saved in
 * {@code space-survey.dat} and goes on after a restart and a resume.
 */
class WarpSurveyRuntimeTest {

    private static final ShipKey SHIP = new ShipKey(41);
    private static final UUID PILOT = new UUID(0, 1);
    private static final UUID GUEST = new UUID(0, 2);
    private static final CelestialKey LANE = key("lane/sol-centauri");
    private static final CelestialKey CENTAURI = key("centauri");
    private static final CelestialKey TESSALY = key("centauri/tessaly");
    private static final CelestialKey BARNARD = key("barnard");

    @TempDir
    Path voidcraft;

    private final CelestialRegistry registry = registry();
    private final NavigationSpace space = NavigationSpace.of(registry, SectorLayout.standard());
    private final Map<ShipKey, Integer> reached = new HashMap<>();
    private final Map<UUID, List<WarpSurveyProjection>> told = new HashMap<>();
    private final WarpSurveyCodec codec = new WarpSurveyCodec();

    private static CelestialKey key(String path) {
        return new CelestialKey("voidcraft", path);
    }

    private static CelestialRegistry registry() {
        ContentContents pack = SpaceContentFiles.defaultPack();
        CelestialRegistry registry = new CelestialRegistry(RegistryLimits.standard());
        assertTrue(registry.load(pack.systems(), pack.bodies()).isClean());
        return registry;
    }

    private NavigationService navigation() throws Exception {
        NavigationService service = new NavigationService(space, RouteCostModel.standard(),
                (ship, tick) -> Optional.empty(), () -> 0L);
        try (InputStream in = WarpSurveyRuntimeTest.class.getResourceAsStream(NavigationRuntime.JAR_CHARTS)) {
            service.rebuild(NavigationChartsParser.parse(new String(in.readAllBytes(), StandardCharsets.UTF_8), "jar"),
                    registry);
        }
        return service;
    }

    private WarpSurveyPass pass(SpaceSurveyLog log) {
        return pass(log, ship -> Map.of(SurveyInstrument.PLANET_SCANNER, ComponentGrade.STRATEGIC,
                SurveyInstrument.STELLAR_SCANNER, ComponentGrade.CAPITAL));
    }

    private WarpSurveyPass pass(SpaceSurveyLog log, WarpSurveyPass.Instruments instruments) {
        WorldPoint tessaly = space.worldPositionOf(TESSALY, 0).orElseThrow();
        WorldPoint arrival = new WorldPoint(tessaly.x() + 400_000, tessaly.y(), tessaly.z());
        return new WarpSurveyPass(log, new WarpSurveyPass.Warps() {
            @Override
            public Collection<ShipKey> ships() {
                return List.copyOf(reached.keySet());
            }

            @Override
            public Optional<WarpSurveyPass.Underway> underway(ShipKey ship) {
                return Optional.ofNullable(reached.get(ship))
                        .map(permille -> new WarpSurveyPass.Underway(LANE, CENTAURI, arrival, permille));
            }
        }, instruments);
    }

    private boolean send(UUID player, byte[] bytes) {
        told.computeIfAbsent(player, ignored -> new ArrayList<>()).add(codec.decode(bytes));
        return true;
    }

    private static Map<ShipKey, List<UUID>> aboard(UUID... players) {
        return Map.of(SHIP, List.of(players));
    }

    @Test
    @DisplayName("her crew are told her survey ahead by name, only when it changes, and let go of it once off her")
    void crewTold() throws Exception {
        NavigationService navigation = navigation();
        SpaceSurveyLog log = new SpaceSurveyLog();
        WarpSurveyRuntime runtime = new WarpSurveyRuntime(pass(log));
        reached.put(SHIP, 0);
        runtime.tick(navigation, 20, true, aboard(PILOT), this::send);
        reached.put(SHIP, 200);
        runtime.tick(navigation, 40, true, aboard(PILOT), this::send);
        WarpSurveyProjection last = told.get(PILOT).get(told.get(PILOT).size() - 1);
        WarpSurveyProjection.Toward toward = last.survey().orElseThrow();
        assertEquals("Alpha Centauri", toward.toward().name());
        assertEquals("Sol", toward.from().name());
        assertEquals(LANE, toward.lane());
        assertTrue(toward.underway());
        assertEquals(List.of(SurveyInstrument.PLANET_SCANNER, SurveyInstrument.STELLAR_SCANNER),
                toward.instruments().stream().map(WarpSurveyProjection.Progress::instrument).toList());
        assertTrue(toward.instruments().stream().allMatch(WarpSurveyProjection.Progress::reading));
        assertEquals(666, toward.instruments().get(0).donePermille(), "200 of the 300 a STRATEGIC class needs");
        assertEquals(40, last.asOfTick());
        assertEquals(SurveyAheadStatus.READING, last.status());
        assertFalse(last.finds().isEmpty(), "two thirds of the way through it has found something");
        assertTrue(last.finds().stream().allMatch(find -> find.tick() <= 40 && find.current()));
        assertEquals(log.finds(SHIP).size(), last.finds().size() + last.omittedFinds());
        assertTrue(log.entries(SHIP).isEmpty(), "charts only: no space object read from the corridor");

        int sent = told.get(PILOT).size();
        runtime.tick(navigation, 60, true, aboard(PILOT), this::send);
        assertEquals(sent, told.get(PILOT).size(), "nothing changed: nothing sent");

        runtime.tick(navigation, 80, true, aboard(PILOT, GUEST), this::send);
        assertEquals(sent, told.get(PILOT).size());
        assertEquals(80, told.get(GUEST).get(0).asOfTick(), "one who joins is told it as of now, so ages are right");

        reached.put(SHIP, 1000);
        runtime.tick(navigation, 100, true, aboard(PILOT), this::send);
        WarpSurveyProjection done = told.get(PILOT).get(told.get(PILOT).size() - 1);
        assertEquals(1000, done.survey().orElseThrow().instruments().get(0).donePermille());
        assertEquals(SurveyAheadStatus.READ_ALL, done.status(), "both have read all they can of Centauri");
        List<WarpSurveyProjection.Place> found = done.finds().stream().map(WarpSurveyProjection.Find::destination)
                .toList();
        assertTrue(found.contains(new WarpSurveyProjection.Place(TESSALY, "Tessaly")), found.toString());
        assertTrue(found.contains(new WarpSurveyProjection.Place(BARNARD, "Barnard's Star")),
                "a CAPITAL solar system scanner surveys the stars at the ends of Centauri's lanes: " + found);
        assertEquals(List.of(WarpSurveyProjection.NONE), told.get(GUEST).subList(1, told.get(GUEST).size()),
                "off her crew, told once to let go");

        reached.remove(SHIP); // dropped out: what she read is kept, nothing reads
        runtime.tick(navigation, 120, true, aboard(PILOT), this::send);
        WarpSurveyProjection held = told.get(PILOT).get(told.get(PILOT).size() - 1);
        assertFalse(held.survey().orElseThrow().underway());
        assertTrue(held.survey().orElseThrow().instruments().stream()
                .noneMatch(WarpSurveyProjection.Progress::reading));
        assertEquals(done.finds(), held.finds(), "kept");
        assertEquals(SurveyAheadStatus.IDLE, held.status());
    }

    @Test
    @DisplayName("a crew whose scanners read nothing in warp are told why, once, and let go of it when she drops out")
    void crewToldWhyNothingReads() throws Exception {
        NavigationService navigation = navigation();
        SpaceSurveyLog log = new SpaceSurveyLog();
        WarpSurveyRuntime runtime = new WarpSurveyRuntime(pass(log, new WarpSurveyPass.Instruments() {
            @Override
            public Map<SurveyInstrument, ComponentGrade> working(ShipKey ship) {
                return Map.of();
            }

            @Override
            public SurveyAheadStatus blindness(ShipKey ship) {
                return SurveyAheadStatus.UNPOWERED;
            }
        }));
        reached.put(SHIP, 0);
        runtime.tick(navigation, 20, true, aboard(PILOT), this::send);
        reached.put(SHIP, 400);
        runtime.tick(navigation, 40, true, aboard(PILOT), this::send);
        assertEquals(1, told.get(PILOT).size(), "told once: nothing changed after");
        WarpSurveyProjection why = told.get(PILOT).get(0);
        assertEquals(SurveyAheadStatus.UNPOWERED, why.status());
        assertEquals(Optional.empty(), why.survey(), "she holds no survey: nothing has been read");
        assertEquals(List.of(), why.finds());
        assertEquals(Optional.empty(), log.warpSurvey(SHIP));

        reached.remove(SHIP);
        runtime.tick(navigation, 60, true, aboard(PILOT), this::send);
        assertEquals(List.of(why, WarpSurveyProjection.NONE), told.get(PILOT), "out of warp: let go once");
    }

    @Test
    @DisplayName("with scanning in space or the survey from afar off, nothing is surveyed and nobody is told")
    void off() throws Exception {
        NavigationService navigation = navigation();
        SpaceSurveyLog log = new SpaceSurveyLog();
        WarpSurveyRuntime runtime = new WarpSurveyRuntime(pass(log));
        reached.put(SHIP, 0);
        runtime.tick(navigation, 20, false, aboard(PILOT), this::send);
        reached.put(SHIP, 1000);
        runtime.tick(navigation, 40, false, aboard(PILOT), this::send);
        assertEquals(Optional.empty(), log.warpSurvey(SHIP));
        assertEquals(List.of(), log.finds(SHIP));
        assertFalse(told.containsKey(PILOT));
        assertEquals(ChartLevel.CHARTED, navigation.knowledge().levelOf(SHIP,
                navigation.catalog().destination(TESSALY).orElseThrow()), "her charts are as the public has them");
    }

    @Test
    @DisplayName("what she read is saved; after a restart her survey goes on from where it was when she resumes")
    void savedAndResumedAfterARestart() throws Exception {
        SpaceSurveyRuntime first = new SpaceSurveyRuntime(voidcraft);
        first.start();
        NavigationService navigation = navigation();
        WarpSurveyRuntime runtime = new WarpSurveyRuntime(pass(first.log()));
        reached.put(SHIP, 0);
        runtime.tick(navigation, 20, true, aboard(PILOT), this::send);
        reached.put(SHIP, 150);
        runtime.tick(navigation, 40, true, aboard(PILOT), this::send);
        List<ChartFind> before = first.log().finds(SHIP);
        int travelled = first.log().warpSurvey(SHIP).orElseThrow().tracks().get(0).travelledPermille();
        assertEquals(150, travelled);
        first.stop();

        SpaceSurveyRuntime second = new SpaceSurveyRuntime(voidcraft);
        assertEquals(FileSpaceSurveyStore.Outcome.LOADED, second.start());
        assertEquals(before, second.log().finds(SHIP), "every find, with its sensor and its tick");
        assertEquals(first.log().warpSurvey(SHIP), second.log().warpSurvey(SHIP));

        NavigationService restarted = navigation(); // her charts come back from their own save; here, fresh
        WarpSurveyRuntime again = new WarpSurveyRuntime(pass(second.log()));
        reached.put(SHIP, 250); // resumed down the same lane, further on
        again.tick(restarted, 20, true, aboard(PILOT), this::send);
        assertEquals(250, second.log().warpSurvey(SHIP).orElseThrow().tracks().get(0).travelledPermille(),
                "it went on: 150 kept, 100 more");
        second.stop();
    }
}
