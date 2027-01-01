package dev.voidcraft.bootstrap.scenario;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.adapter.fake.FakeShipWorld;
import dev.voidcraft.application.damage.UnclaimedShips;
import dev.voidcraft.domain.sensor.SensorPowerPort;
import dev.voidcraft.domain.survey.SurveyInstrumentTypes;
import dev.voidcraft.domain.survey.WarpDestinationSurvey;
import dev.voidcraft.model.component.ComponentOperatingState;
import dev.voidcraft.model.component.ComponentRecord;
import dev.voidcraft.model.component.ComponentTypeId;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.survey.SurveyInstrument;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

/**
 * The live flight of 2026-12-30 17:53: the Kestrel, a Resolution, flew Sol to Alpha Centauri for over a minute and her
 * instruments read nothing ahead (ADR-0193), because her planet, far planet and solar system scanners and her space
 * sensor were never built. {@link ResolutionRefit} keeps a reserved cell's planned block only when the scenario's
 * discovery catalog knows it, and that catalog was a hand-kept copy of the server's that never learned the survey
 * instruments (plan 8.4), so every one became plating. A Resolution carries them, they are discovered as components,
 * and her power serves them, as on the server.
 */
class ResolutionSurveyInstrumentsTest {

    /** Her survey instruments by cell, as ResolutionHull fits them. */
    private static final Map<BlockCell, ComponentTypeId> FITTED = new LinkedHashMap<>();

    static {
        FITTED.put(ResolutionHull.c(-1, 3, ResolutionHull.BOW2), SurveyInstrumentTypes.DEEP_PLANET_SCANNER);
        FITTED.put(ResolutionHull.c(1, 3, ResolutionHull.BOW2), SurveyInstrumentTypes.PLANET_SCANNER);
        FITTED.put(ResolutionHull.c(0, 2, ResolutionHull.BOW2 + 1), SurveyInstrumentTypes.STELLAR_SCANNER);
        FITTED.put(ResolutionHull.c(0, 0, 11), SurveyInstrumentTypes.SPACE_SENSOR);
    }

    @ParameterizedTest
    @EnumSource(ResolutionRefit.class)
    void everyVersionIsBuiltWithHerSurveyInstruments(ResolutionRefit refit) {
        var blocks = refit.blueprint().blocks();
        FITTED.forEach((cell, type) -> {
            var placed = blocks.get(cell);
            assertTrue(placed != null, refit + ": a block at " + cell);
            var authored = OriginalHulls.catalog().find(placed.type());
            assertEquals(Optional.of(type), authored.map(entry -> entry.componentType()),
                    refit + ": the block at " + cell + " is " + placed.type() + ", which must author " + type);
        });
    }

    @ParameterizedTest
    @EnumSource(ResolutionRefit.class)
    void herChartingScannersAreDiscoveredAndPowered(ResolutionRefit refit) {
        var harness = new ScenarioHarness(UnclaimedShips.OPEN);
        var manager = new ScenarioManager(new ScenarioRegistry().register(new SandboxScenario()), harness.systems,
                new FakeScenarioStage(harness.world));
        harness.step(null);
        manager.start("sandbox", new ScenarioStartRequest(FakeShipWorld.OVERWORLD,
                new WorldPoint(0.5, FakeScenarioStage.SURFACE_Y + 1, 0.5), 0f,
                Optional.of(UUID.fromString("00000000-0000-0000-0000-00000000c193"))).withShip(refit.option.id()));
        var run = manager.active().orElseThrow();
        harness.runUntil(manager, 6_000,
                () -> run.lifecycle() == ScenarioLifecycle.RUNNING || run.lifecycle().ended());
        assertEquals(ScenarioLifecycle.RUNNING, run.lifecycle(), String.valueOf(run.failure()));
        var ship = run.context().ship(refit.option.name());
        harness.runUntil(manager, 200, () -> false);
        SensorPowerPort power = SensorPowerPort.ofAllocation(harness.systems.allocation());
        Set<SurveyInstrument> working = EnumSet.noneOf(SurveyInstrument.class);
        for (ComponentRecord record : harness.systems.registry().byCapability(ship.key(),
                SurveyInstrumentTypes.SURVEY_INSTRUMENT)) {
            var kind = WarpDestinationSurvey.instrumentOf(record.typeId());
            if (kind.isPresent() && record.operatingState() == ComponentOperatingState.OPERATIONAL
                    && power.powered(ship.key(), record.key())) {
                working.add(kind.get());
            }
        }
        System.out.printf("RESOLUTIONSURVEY %s working=%s%n", refit, working);
        assertEquals(Set.copyOf(WarpDestinationSurvey.CHARTING), working,
                refit + ": her planet, far planet and solar system scanners are discovered, intact and served");
    }
}
