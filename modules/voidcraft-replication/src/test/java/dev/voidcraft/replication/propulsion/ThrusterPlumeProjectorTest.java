package dev.voidcraft.replication.propulsion;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.propulsion.ActuatorClass;
import dev.voidcraft.model.propulsion.ActuatorExclusionReason;
import dev.voidcraft.model.propulsion.ActuatorPlumeSample;
import dev.voidcraft.model.propulsion.PropulsionSolution;
import dev.voidcraft.model.propulsion.ThrusterPlumeStyle;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.replication.propulsion.ThrusterPlumeFixtures.Actuator;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class ThrusterPlumeProjectorTest {

    private final ThrusterPlumeProjector projector = new ThrusterPlumeProjector();

    @Test
    @DisplayName("a firing actuator becomes one plume at its own position and direction")
    void firingActuatorBecomesAPlume() {
        PropulsionSolution solution =
                ThrusterPlumeFixtures.solution(List.of(Actuator.engine(1L, 2.0, 1.0)));

        List<ActuatorPlumeSample> plumes = projector.project(solution);

        assertEquals(1, plumes.size());
        ActuatorPlumeSample plume = plumes.get(0);
        assertEquals(new ModelPoint(2.0, 0.0, -8.0), plume.position());
        assertEquals(new ModelVector(0.0, 0.0, 1.0), plume.thrustDirection());
        assertEquals(ActuatorClass.MAIN_ENGINE, plume.actuatorClass());
        assertEquals(1.0, plume.magnitude(), 1e-9);
        assertFalse(plume.impaired());
    }

    @Test
    @DisplayName("the magnitude is the applied force over the rating, not the commanded throttle")
    void magnitudeIsAppliedForceOverTheRating() {
        PropulsionSolution solution = ThrusterPlumeFixtures.solution(
                List.of(Actuator.engine(1L, 0.0, 1.0).degraded(0.5, 1.0)));

        List<ActuatorPlumeSample> plumes = projector.project(solution);

        assertEquals(1, plumes.size());
        assertEquals(0.5, plumes.get(0).magnitude(), 1.0 / ActuatorPlumeSample.MAGNITUDE_STEPS);
        assertTrue(plumes.get(0).impaired(), "a health-limited actuator is impaired");
    }

    @Test
    @DisplayName("a power-starved actuator is impaired too, and burns weaker for it")
    void powerStarvedActuatorIsImpaired() {
        PropulsionSolution solution = ThrusterPlumeFixtures.solution(
                List.of(Actuator.engine(1L, 0.0, 1.0).degraded(1.0, 0.25)));

        List<ActuatorPlumeSample> plumes = projector.project(solution);

        assertTrue(plumes.get(0).impaired());
        assertEquals(0.25, plumes.get(0).magnitude(), 1.0 / ActuatorPlumeSample.MAGNITUDE_STEPS);
    }

    @Test
    @DisplayName("an idle actuator is not published at all: a dark nozzle discloses nothing")
    void idleActuatorIsNotPublished() {
        PropulsionSolution solution = ThrusterPlumeFixtures.solution(List.of(
                Actuator.engine(1L, 0.0, 0.0),
                Actuator.engine(2L, 1.0, 0.0005)));

        assertTrue(projector.project(solution).isEmpty());
    }

    @Test
    @DisplayName("an excluded actuator contributes nothing, and its reason never leaves the server")
    void excludedActuatorIsNotPublished() {
        PropulsionSolution solution = ThrusterPlumeFixtures.solution(
                List.of(Actuator.engine(1L, 0.0, 1.0)),
                Map.of(2L, ActuatorExclusionReason.HEAT_LOCKED));

        List<ActuatorPlumeSample> plumes = projector.project(solution);

        assertEquals(1, plumes.size());
        assertEquals(new ModelPoint(0.0, 0.0, -8.0), plumes.get(0).position());
    }

    @Test
    @DisplayName("a ship over the per-ship cap publishes its hardest-burning actuators")
    void overTheCapTheHardestBurningWin() {
        List<Actuator> actuators = new ArrayList<>();
        int count = ThrusterPlumeStyle.MAX_PLUMES_PER_SHIP * 3;
        for (int index = 0; index < count; index++) {
            actuators.add(Actuator.engine(index + 1L, index, (index + 1.0) / count));
        }

        List<ActuatorPlumeSample> plumes = projector.project(
                ThrusterPlumeFixtures.solution(actuators));

        assertEquals(ThrusterPlumeStyle.MAX_PLUMES_PER_SHIP, plumes.size());
        double weakestPublished = plumes.stream()
                .mapToDouble(ActuatorPlumeSample::magnitude)
                .min()
                .orElseThrow();
        double weakestExpected =
                (count - ThrusterPlumeStyle.MAX_PLUMES_PER_SHIP + 1.0) / count;
        assertEquals(
                weakestExpected, weakestPublished, 1.0 / ActuatorPlumeSample.MAGNITUDE_STEPS);
    }

    @Test
    @DisplayName("the selection is emitted in a stable order, so an unchanged burn compares equal")
    void selectionOrderIsStable() {
        List<Actuator> actuators = List.of(
                Actuator.engine(3L, 3.0, 0.9),
                Actuator.engine(1L, 1.0, 0.4),
                Actuator.engine(2L, 2.0, 0.7));

        List<ActuatorPlumeSample> first = projector.project(
                ThrusterPlumeFixtures.solution(actuators));
        List<Actuator> reversed = new ArrayList<>(actuators);
        Collections.reverse(reversed);
        List<ActuatorPlumeSample> second = projector.project(
                ThrusterPlumeFixtures.solution(reversed));

        assertEquals(first, second);
        assertEquals(1.0, first.get(0).position().x(), 1e-9);
        assertEquals(3.0, first.get(2).position().x(), 1e-9);
    }

    @Test
    @DisplayName("a ship with no committed solution publishes nothing rather than guessing")
    void noActuatorsPublishesNothing() {
        assertTrue(projector.project(ThrusterPlumeFixtures.solution(List.of())).isEmpty());
    }

    @Test
    @DisplayName("cutting the throttle empties the set on the very next projection")
    void cuttingThrottleEmptiesTheSet() {
        Actuator burning = Actuator.engine(1L, 0.0, 1.0);

        assertEquals(
                1, projector.project(ThrusterPlumeFixtures.solution(List.of(burning))).size());
        assertTrue(projector.project(
                ThrusterPlumeFixtures.solution(List.of(burning.withThrottle(0.0)))).isEmpty());
    }
}
