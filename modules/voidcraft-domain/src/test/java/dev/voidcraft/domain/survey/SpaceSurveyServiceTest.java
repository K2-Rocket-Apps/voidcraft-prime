package dev.voidcraft.domain.survey;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.component.ComponentRegistry;
import dev.voidcraft.domain.component.ComponentTypeCatalog;
import dev.voidcraft.domain.sensor.SensorArrayRuntime;
import dev.voidcraft.domain.sensor.SensorSuiteIndex;
import dev.voidcraft.domain.sensor.SensorTypes;
import dev.voidcraft.model.actor.ActorKey;
import dev.voidcraft.model.celestial.CelestialKey;
import dev.voidcraft.model.component.ComponentCause;
import dev.voidcraft.model.component.ComponentGrade;
import dev.voidcraft.model.component.ComponentHealth;
import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.component.ComponentOperatingState;
import dev.voidcraft.model.component.ComponentPlacement;
import dev.voidcraft.model.content.ContentClass;
import dev.voidcraft.model.content.SpaceObject;
import dev.voidcraft.model.sensor.ScanThresholds;
import dev.voidcraft.model.sensor.SensorExtension;
import dev.voidcraft.model.sensor.SensorMode;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.space.Rotation;
import dev.voidcraft.model.space.ShipFrame;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.survey.SurveyFact;
import dev.voidcraft.model.survey.SurveyAheadStatus;
import dev.voidcraft.model.survey.SurveyInstrument;
import dev.voidcraft.model.survey.SurveyState;
import dev.voidcraft.model.time.TickStamp;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Plan 8.2 and 8.9 on a ship's own hardware: the service builds each working instrument's look from the component
 * registry, her frame and her power, records what the pass reads in her log, tells the crew aboard of an anomaly
 * the moment it is found (Q5's default), and costs a bounded number of ships a pass.
 */
class SpaceSurveyServiceTest {

    private static final ShipKey SHIP = new ShipKey(7);
    private static final ShipKey OTHER = new ShipKey(8);
    private static final WorldPoint HERE = new WorldPoint(0, 100, 0);
    private static final ActorKey PILOT = new ActorKey(21);

    private final ComponentRegistry registry;
    private final Set<ComponentKey> unpowered = new HashSet<>();
    private final Map<ShipKey, ShipFrame> frames = new HashMap<>();
    private final List<SpaceObject> sky = new ArrayList<>();
    private final List<String> told = new ArrayList<>();
    private final SensorArrayRuntime runtime = new SensorArrayRuntime();
    private final SpaceSurveyLog log = new SpaceSurveyLog();
    private boolean anomalies = true;

    SpaceSurveyServiceTest() {
        ComponentTypeCatalog types = new ComponentTypeCatalog();
        SensorTypes.registerInto(types);
        SurveyInstrumentTypes.registerInto(types);
        registry = new ComponentRegistry(types);
        frames.put(SHIP, new ShipFrame(new DimensionKey("voidcraft", "space"), ModelPoint.ORIGIN, HERE,
                Rotation.IDENTITY, 1.0));
    }

    private SpaceSurveyService service(int shipsPerPass) {
        SensorSuiteIndex suites = new SensorSuiteIndex(registry, (ship, key) -> !unpowered.contains(key));
        return new SpaceSurveyService(registry, suites, () -> runtime, (ship, key) -> !unpowered.contains(key),
                ship -> Optional.ofNullable(frames.get(ship)), (at, radius, limit) -> List.copyOf(sky),
                new SpaceSurveyPass.Facts() {
                    @Override
                    public SurveyFact realized(SpaceObject object) {
                        return SurveyFact.YES;
                    }

                    @Override
                    public SurveyFact lifeSigns(SpaceObject object) {
                        return SurveyFact.NO;
                    }
                }, ship -> ship.equals(SHIP) ? List.of(PILOT) : List.of(),
                (actor, key) -> told.add(actor.value() + ":" + key.path()), log,
                new SpaceSurveyService.Settings(ScanThresholds.DEFAULT, point -> point.x() > 5_000_000,
                        () -> anomalies, shipsPerPass, 64));
    }

    private ComponentKey spaceSensor(ComponentGrade grade) {
        return registry.registerGraded(SHIP, SurveyInstrumentTypes.SPACE_SENSOR, grade,
                new ComponentPlacement(new BlockCell(0, 0, 0), new ModelVector(0, 0, -1)), grade.freshHealth(),
                ComponentOperatingState.OPERATIONAL, Optional.empty(), ComponentCause.EXPLICIT_MUTATION,
                new TickStamp(1)).orElseThrow().key();
    }

    private void searchArray() {
        registry.registerGraded(SHIP, SensorTypes.SEARCH_ARRAY, ComponentGrade.STANDARD,
                new ComponentPlacement(new BlockCell(0, 0, 2), new ModelVector(0, 0, -1)),
                ComponentGrade.STANDARD.freshHealth(), ComponentOperatingState.OPERATIONAL,
                Optional.of(new SensorExtension(SensorTypes.SEARCH_ARRAY, SensorMode.ACTIVE)),
                ComponentCause.EXPLICIT_MUTATION, new TickStamp(1)).orElseThrow();
    }

    private static SpaceObject object(String path, ContentClass type, double z, long radius) {
        return new SpaceObject(new CelestialKey("voidcraft", path), new CelestialKey("voidcraft", "t"), type,
                new WorldPoint(0, 100, z), radius, 1L, 0);
    }

    @Test
    @DisplayName("no instrument, no reading: a ship with nothing fitted logs nothing")
    void nothingFitted() {
        sky.add(object("rock", ContentClass.ASTEROID, -600, 20));
        service(8).pass(List.of(SHIP), 20);
        assertTrue(log.entries(SHIP).isEmpty());
    }

    @Test
    @DisplayName("a search array ahead of her detects a rock; the space sensor surveys it and finds the current")
    void instrumentsRead() {
        sky.add(object("rock", ContentClass.ASTEROID, -600, 20));
        sky.add(object("current", ContentClass.ANOMALY, 300, 96));
        searchArray();
        SpaceSurveyService service = service(8);
        service.pass(List.of(SHIP), 20);
        assertEquals(SurveyState.DETECTED, log.entry(SHIP, new CelestialKey("voidcraft", "rock")).orElseThrow()
                .reading().state());
        assertTrue(log.entry(SHIP, new CelestialKey("voidcraft", "current")).isEmpty(), "an array finds none");

        spaceSensor(ComponentGrade.STANDARD);
        service.pass(List.of(SHIP), 40);
        var rock = log.entry(SHIP, new CelestialKey("voidcraft", "rock")).orElseThrow().reading();
        assertEquals(SurveyState.SURVEYED, rock.state());
        assertEquals(SurveyInstrument.SPACE_SENSOR, rock.instrument());
        assertTrue(log.entry(SHIP, new CelestialKey("voidcraft", "current")).isPresent());
        assertEquals(List.of("21:current"), told, "the crew aboard learn the current, once");
        service.pass(List.of(SHIP), 60);
        assertEquals(1, told.size());

        SurveyReport report = service.report(SHIP, 8);
        assertEquals(2, report.rows().size());
        assertEquals(new CelestialKey("voidcraft", "current"), report.rows().get(0).object(), "nearest first");
        assertEquals(300, report.rows().get(0).distanceMetres(), "measured from where the server holds her");
        assertEquals(-1, service.report(OTHER, 8).rows().stream().mapToLong(SurveyReport.Row::distanceMetres)
                .findFirst().orElse(-1));
    }

    @Test
    @DisplayName("an unpowered sensor reads nothing, and the operator's switch keeps anomalies hidden")
    void powerAndSwitch() {
        sky.add(object("current", ContentClass.ANOMALY, 300, 96));
        ComponentKey sensor = spaceSensor(ComponentGrade.STANDARD);
        unpowered.add(sensor);
        service(8).pass(List.of(SHIP), 20);
        assertTrue(log.entries(SHIP).isEmpty());
        unpowered.clear();
        anomalies = false;
        service(8).pass(List.of(SHIP), 40);
        assertTrue(log.entries(SHIP).isEmpty());
        assertTrue(told.isEmpty());
    }

    @Test
    @DisplayName("a pass costs at most its ship budget, and the next pass carries on where it stopped")
    void bounded() {
        frames.put(OTHER, frames.get(SHIP));
        registry.registerGraded(OTHER, SurveyInstrumentTypes.SPACE_SENSOR, ComponentGrade.LIGHT,
                new ComponentPlacement(new BlockCell(0, 0, 0), new ModelVector(0, 0, -1)),
                ComponentGrade.LIGHT.freshHealth(), ComponentOperatingState.OPERATIONAL, Optional.empty(),
                ComponentCause.EXPLICIT_MUTATION, new TickStamp(1)).orElseThrow();
        spaceSensor(ComponentGrade.LIGHT);
        sky.add(object("rock", ContentClass.ASTEROID, -300, 20));
        SpaceSurveyService service = service(1);
        SpaceSurveyService.PassReport first = service.pass(List.of(SHIP, OTHER), 20);
        assertEquals(1, first.shipsSurveyed());
        assertEquals(1, log.ships());
        service.pass(List.of(SHIP, OTHER), 40);
        assertEquals(2, log.ships(), "the second ship is surveyed on the next pass");
    }

    @Test
    @DisplayName("a ship's charting reach and flare horizon are the best of her working instruments")
    void reachAndHorizon() {
        SpaceSurveyService service = service(8);
        assertTrue(service.reachOf(SHIP).isNone());
        assertEquals(0, service.flareHorizonTicks(SHIP));
        instrument(SurveyInstrumentTypes.PLANET_SCANNER, ComponentGrade.LIGHT);
        ComponentKey capital = instrument(SurveyInstrumentTypes.PLANET_SCANNER, ComponentGrade.CAPITAL);
        ComponentKey stellar = instrument(SurveyInstrumentTypes.STELLAR_SCANNER, ComponentGrade.STANDARD);
        assertEquals(dev.voidcraft.domain.navigation.InstrumentReach.NONE.withBodySurvey(400_000, true),
                service.reachOf(SHIP));
        assertEquals(10 * 60 * 20, service.flareHorizonTicks(SHIP));
        unpowered.add(capital);
        unpowered.add(stellar);
        assertEquals(dev.voidcraft.domain.navigation.InstrumentReach.NONE.withBodySurvey(100_000, false),
                service.reachOf(SHIP), "an unpowered instrument reaches nothing");
        assertEquals(0, service.flareHorizonTicks(SHIP));
    }

    @Test
    @DisplayName("what surveys ahead in warp is each charting kind's best working class; a space sensor is not one")
    void chartingGrades() {
        SpaceSurveyService service = service(8);
        assertEquals(Map.of(), service.chartingGrades(SHIP));
        instrument(SurveyInstrumentTypes.PLANET_SCANNER, ComponentGrade.LIGHT);
        ComponentKey capital = instrument(SurveyInstrumentTypes.PLANET_SCANNER, ComponentGrade.CAPITAL);
        instrument(SurveyInstrumentTypes.STELLAR_SCANNER, ComponentGrade.STANDARD);
        spaceSensor(ComponentGrade.STRATEGIC);
        assertEquals(Map.of(SurveyInstrument.PLANET_SCANNER, ComponentGrade.CAPITAL, SurveyInstrument.STELLAR_SCANNER,
                ComponentGrade.STANDARD), service.chartingGrades(SHIP));
        unpowered.add(capital);
        assertEquals(Map.of(SurveyInstrument.PLANET_SCANNER, ComponentGrade.LIGHT, SurveyInstrument.STELLAR_SCANNER,
                ComponentGrade.STANDARD), service.chartingGrades(SHIP), "an unpowered one does not read");
        assertEquals(Map.of(), service.chartingGrades(OTHER));
    }

    private void wreck(ComponentKey key, int health, ComponentOperatingState state) {
        var live = registry.get(key, SHIP).orElseThrow();
        registry.update(key, SHIP, live.revision(), new ComponentHealth(health, live.health().maximum()), state,
                live.extension(), ComponentCause.DAMAGE, new TickStamp(2)).orElseThrow();
    }

    @Test
    @DisplayName("when no charting scanner works her crew are told the reason nearest to working, not merely none")
    void chartingBlindness() {
        SpaceSurveyService service = service(8);
        assertEquals(SurveyAheadStatus.NO_SCANNER, service.chartingBlindness(SHIP));
        spaceSensor(ComponentGrade.STRATEGIC);
        assertEquals(SurveyAheadStatus.NO_SCANNER, service.chartingBlindness(SHIP), "a space sensor does not chart");
        ComponentKey planet = instrument(SurveyInstrumentTypes.PLANET_SCANNER, ComponentGrade.CAPITAL);
        assertEquals(SurveyAheadStatus.READING, service.chartingBlindness(SHIP));
        unpowered.add(planet);
        assertEquals(SurveyAheadStatus.UNPOWERED, service.chartingBlindness(SHIP));
        ComponentKey stellar = instrument(SurveyInstrumentTypes.STELLAR_SCANNER, ComponentGrade.STANDARD);
        wreck(stellar, 0, ComponentOperatingState.DESTROYED);
        assertEquals(SurveyAheadStatus.UNPOWERED, service.chartingBlindness(SHIP), "the unpowered one is nearest");
        unpowered.clear();
        wreck(planet, 1, ComponentOperatingState.INOPERATIVE);
        assertEquals(SurveyAheadStatus.DAMAGED, service.chartingBlindness(SHIP));
        wreck(planet, 0, ComponentOperatingState.DESTROYED);
        assertEquals(SurveyAheadStatus.DESTROYED, service.chartingBlindness(SHIP));
        assertEquals(SurveyAheadStatus.NO_SCANNER, service.chartingBlindness(OTHER));
    }

    @Test
    @DisplayName("her report carries her survey ahead in warp and her chart finds from her log, newest first")
    void reportCarriesWhatSheReadAhead() {
        SpaceSurveyService service = service(8);
        assertEquals(SurveyReport.Ahead.NONE, service.report(SHIP, 8).ahead());
        CelestialKey lane = new CelestialKey("voidcraft", "lane/sol-centauri");
        CelestialKey sol = new CelestialKey("voidcraft", "sol");
        log.putWarpSurvey(SHIP, new dev.voidcraft.model.survey.WarpSurvey(lane, sol, 10, 200, List.of(
                new dev.voidcraft.model.survey.WarpSurvey.Track(SurveyInstrument.STELLAR_SCANNER,
                        ComponentGrade.LIGHT, 450))));
        for (String body : List.of("sol/earth", "sol/mars")) {
            log.recordFind(SHIP, new dev.voidcraft.model.survey.ChartFind(new CelestialKey("voidcraft", body),
                    dev.voidcraft.model.navigation.ChartLevel.SURVEYED, SurveyInstrument.STELLAR_SCANNER,
                    ComponentGrade.LIGHT, body.length(), lane, sol));
        }
        SurveyReport.Ahead ahead = service.report(SHIP, 8).ahead();
        assertEquals(List.of(new SurveyReport.Progress(SurveyInstrument.STELLAR_SCANNER, ComponentGrade.LIGHT, 500)),
                ahead.survey().orElseThrow().instruments());
        assertEquals("sol/mars", ahead.finds().get(0).destination().path());
        assertEquals(1, service.report(SHIP, 1).ahead().omittedFinds());
        assertEquals(SurveyReport.Ahead.NONE, service.report(OTHER, 8).ahead(), "another ship read nothing ahead");
    }

    private ComponentKey instrument(dev.voidcraft.model.component.ComponentTypeId type, ComponentGrade grade) {
        return registry.registerGraded(SHIP, type, grade,
                new ComponentPlacement(new BlockCell(0, 0, 0), new ModelVector(0, 0, -1)), grade.freshHealth(),
                ComponentOperatingState.OPERATIONAL, Optional.empty(), ComponentCause.EXPLICIT_MUTATION,
                new TickStamp(1)).orElseThrow().key();
    }
}
