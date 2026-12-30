package dev.voidcraft.domain.sensor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.component.ComponentCause;
import dev.voidcraft.model.component.ComponentGrade;
import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.component.ComponentOperatingState;
import dev.voidcraft.model.component.ComponentPlacement;
import dev.voidcraft.model.sensor.EmissionProfile;
import dev.voidcraft.model.sensor.ObservationInput;
import dev.voidcraft.model.sensor.ScanProgression;
import dev.voidcraft.model.sensor.ScanThresholds;
import dev.voidcraft.model.sensor.ScanTier;
import dev.voidcraft.model.sensor.SensorArrayState;
import dev.voidcraft.model.sensor.SensorArrayTuning;
import dev.voidcraft.model.sensor.SensorCapability;
import dev.voidcraft.model.sensor.SensorContribution;
import dev.voidcraft.model.sensor.SensorExtension;
import dev.voidcraft.model.sensor.SensorMode;
import dev.voidcraft.model.sensor.SensorSuiteMath;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.time.TickStamp;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Plan 8.10 and 8.13: the long-range ship scanner only listens. A cold ship is not heard, a loud one is heard far
 * off and only at BASIC, a cloaked one never, and nothing in the warp corridor is heard or hears.
 */
class LongRangeArrayTest {

    private static final WorldPoint ORIGIN = new WorldPoint(0, 64, 0);
    private static final EmissionProfile LOUD = new EmissionProfile(true, 1000, 1000, 1000);
    private static final List<ComponentGrade> ORDER = List.of(ComponentGrade.LIGHT, ComponentGrade.STANDARD,
            ComponentGrade.CAPITAL, ComponentGrade.SUPERCAPITAL, ComponentGrade.STRATEGIC);

    private static void longRange(SweepFixtures.World fixture, SensorMode mode, ComponentGrade grade) {
        fixture.registry.registerGraded(SweepFixtures.OBSERVER_SHIP, SensorTypes.LONG_RANGE_ARRAY, grade,
                new ComponentPlacement(new BlockCell(0, 0, 3), new ModelVector(0, 0, -1)), grade.freshHealth(),
                ComponentOperatingState.OPERATIONAL,
                Optional.of(new SensorExtension(SensorTypes.LONG_RANGE_ARRAY, mode)),
                ComponentCause.EXPLICIT_MUTATION, new TickStamp(1L)).orElseThrow();
    }

    private static ObserverContext seat(SweepFixtures.World fixture) {
        ObserverContext context = SweepFixtures.observer(1L, SweepFixtures.OBSERVER_SHIP, SweepFixtures.science());
        fixture.ledger.register(context);
        return context;
    }

    private static Optional<ScanTier> heard(SweepFixtures.World fixture, ObserverContext seat) {
        return fixture.ledger.knowledgeOf(seat.id()).orElseThrow().of(SweepFixtures.TARGET_SHIP)
                .map(ContactRecord::tier);
    }

    @Test
    @DisplayName("its passive reach is the plan's table in every class, all round, BASIC only, 200 W standard")
    void reachTable() {
        long[] km = {50, 200, 1_000, 3_000, 6_000};
        for (int i = 0; i < ORDER.size(); i++) {
            SensorArrayTuning tuning = SensorTypes.tuningOf(SensorTypes.LONG_RANGE_ARRAY, ORDER.get(i)).orElseThrow();
            SensorContribution array = new SensorContribution(SweepFixtures.OBSERVER_SHIP, new ComponentKey(1),
                    new ComponentPlacement(new BlockCell(0, 0, 0), new ModelVector(0, 0, -1)), tuning,
                    SensorArrayState.idle(SensorMode.PASSIVE), 1000, true, ComponentOperatingState.OPERATIONAL);
            SensorCapability passive = SensorSuiteMath.arrayCapability(array).orElseThrow();
            assertEquals(km[i] * 1000, passive.rangeMetres(), ORDER.get(i).toString());
            assertEquals(360, passive.arcDegrees());
            assertEquals(ScanTier.BASIC, passive.bestTier());
        }
        assertEquals(200, SensorTypes.tuningOf(SensorTypes.LONG_RANGE_ARRAY, ComponentGrade.STANDARD).orElseThrow()
                .powerDrawWatts());
        assertEquals(2000, SensorTypes.tuningOf(SensorTypes.LONG_RANGE_ARRAY, ComponentGrade.STRATEGIC)
                .orElseThrow().powerDrawWatts());
        assertTrue(SensorTypes.isListener(SensorTypes.LONG_RANGE_ARRAY));
    }

    @Test
    @DisplayName("listening hears emission only: silence returns nothing, and a cloak's concealment drowns it")
    void listeningSignal() {
        SensorCapability capability = new SensorCapability(200_000, 360, ScanTier.BASIC, 40, 8, 400);
        int silent = ScanProgression.listeningSignalPermille(capability, 700,
                new ObservationInput(SweepFixtures.TARGET_SHIP, 1_000, 0, false, 0, 0, 0, new TickStamp(1)));
        assertEquals(0, silent);
        int loud = ScanProgression.listeningSignalPermille(capability, 700,
                new ObservationInput(SweepFixtures.TARGET_SHIP, 100_000, 170, false, 0, 800, 0, new TickStamp(1)));
        assertTrue(loud >= ScanThresholds.DEFAULT.basicFloorPermille(), "loud " + loud);
        int cloaked = ScanProgression.listeningSignalPermille(capability, 700,
                new ObservationInput(SweepFixtures.TARGET_SHIP, 1_000, 0, false, 999, 1000, 0, new TickStamp(1)));
        assertTrue(cloaked < ScanThresholds.DEFAULT.basicFloorPermille(), "cloaked " + cloaked);
    }

    @Test
    @DisplayName("in a sweep a cold ship 20 km off is not heard, and a loud one 150 km behind is heard at BASIC")
    void sweepHearsOnlyTheLoud() {
        SweepFixtures.World cold = new SweepFixtures.World();
        longRange(cold, SensorMode.PASSIVE, ComponentGrade.STANDARD);
        cold.world.at(SweepFixtures.OBSERVER_SHIP, ORIGIN);
        cold.world.present(SweepFixtures.candidate(SweepFixtures.TARGET_SHIP, new WorldPoint(0, 64, -20_000),
                EmissionProfile.SILENT));
        ObserverContext coldSeat = seat(cold);
        cold.run(1, 200);
        assertTrue(heard(cold, coldSeat).isEmpty(), "a cold, dark ship is not heard");

        SweepFixtures.World loud = new SweepFixtures.World();
        longRange(loud, SensorMode.PASSIVE, ComponentGrade.STANDARD);
        loud.world.at(SweepFixtures.OBSERVER_SHIP, ORIGIN);
        loud.world.present(SweepFixtures.candidate(SweepFixtures.TARGET_SHIP, new WorldPoint(0, 64, 150_000),
                LOUD));
        ObserverContext loudSeat = seat(loud);
        loud.run(1, 400);
        assertEquals(Optional.of(ScanTier.BASIC), heard(loud, loudSeat), "behind her, all round, and BASIC only");
    }

    @Test
    @DisplayName("it always listens: set FOCUSED, it is resolved passive and reaches only its passive range")
    void alwaysPassive() {
        SweepFixtures.World fixture = new SweepFixtures.World();
        longRange(fixture, SensorMode.FOCUSED, ComponentGrade.STANDARD);
        fixture.world.at(SweepFixtures.OBSERVER_SHIP, ORIGIN);
        fixture.world.present(SweepFixtures.candidate(SweepFixtures.TARGET_SHIP, new WorldPoint(0, 64, -250_000),
                LOUD));
        ObserverContext seat = seat(fixture);
        fixture.run(1, 200);
        assertTrue(heard(fixture, seat).isEmpty());
        List<SensorContribution> arrays =
                fixture.suites.contributionsOf(SweepFixtures.OBSERVER_SHIP, fixture.sweep.runtime());
        assertEquals(1, arrays.size());
        assertTrue(arrays.get(0).listening());
        assertEquals(SensorMode.PASSIVE, arrays.get(0).state().mode());
    }

    @Test
    @DisplayName("the warp corridor is blind: a ship inside is never offered, and a ship inside is offered nothing")
    void corridorBlind() {
        SensorWorldView base = new SweepFixtures.ScriptedWorld()
                .at(SweepFixtures.OBSERVER_SHIP, ORIGIN)
                .present(SweepFixtures.candidate(SweepFixtures.TARGET_SHIP, new WorldPoint(10_000, 64, 0), LOUD));
        SensorWorldView blind = new BlindSensorWorldView(base, point -> point.x() > 9_000);
        assertTrue(blind.candidatesNear(SweepFixtures.OBSERVER_SHIP, ORIGIN, 200_000, 8).isEmpty());
        SensorWorldView open = new BlindSensorWorldView(base, point -> false);
        assertEquals(1, open.candidatesNear(SweepFixtures.OBSERVER_SHIP, ORIGIN, 200_000, 8).size());
        assertTrue(blind.candidatesNear(SweepFixtures.ALLY_SHIP, new WorldPoint(9_500, 64, 0), 200_000, 8)
                .isEmpty(), "an observer inside hears nothing");
        assertTrue(blind.frameOf(SweepFixtures.OBSERVER_SHIP).isPresent(), "frames are not hidden");
    }

    @Test
    @DisplayName("a blind region with an opening: the pair decides, so two ships in one bubble still sense each other")
    void corridorBlindExceptBetweenMates() {
        SensorWorldView base = new SweepFixtures.ScriptedWorld()
                .at(SweepFixtures.OBSERVER_SHIP, ORIGIN)
                .present(SweepFixtures.candidate(SweepFixtures.TARGET_SHIP, new WorldPoint(10_000, 64, 0), LOUD));
        // Two "bubbles": x 9,000 to 11,000 and beyond 11,000. Mates are in the same one.
        java.util.function.Function<WorldPoint, Integer> bubble =
                point -> point.x() <= 9_000 ? 0 : point.x() <= 11_000 ? 1 : 2;
        SensorWorldView corridor = new BlindSensorWorldView(base,
                (from, to) -> (bubble.apply(from) != 0 || bubble.apply(to) != 0)
                        && !bubble.apply(from).equals(bubble.apply(to)));
        assertEquals(1, corridor.candidatesNear(SweepFixtures.ALLY_SHIP, new WorldPoint(9_800, 64, 0), 200_000, 8)
                .size(), "a mate in the same bubble is offered");
        assertTrue(corridor.candidatesNear(SweepFixtures.ALLY_SHIP, new WorldPoint(12_000, 64, 0), 200_000, 8)
                .isEmpty(), "another bubble is not");
        assertTrue(corridor.candidatesNear(SweepFixtures.OBSERVER_SHIP, ORIGIN, 200_000, 8).isEmpty(),
                "nor is normal space");
    }
}
