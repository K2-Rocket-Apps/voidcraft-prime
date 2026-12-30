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
import java.lang.reflect.RecordComponent;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class ThrusterPlumeProjectorTest {

    private final ThrusterPlumeProjector projector = new ThrusterPlumeProjector();

    @Test
    void actualShipyardActuatorIsPublishedRelativeToItsExplicitAnchor() {
        ModelPoint anchor = new ModelPoint(-28700000.25, 128.25, 12300000.25);
        ModelPoint physicalCell = anchor.plus(new ModelVector(2.25, 1.25, -8.75));
        Actuator actuator = new Actuator(1, ActuatorClass.MAIN_ENGINE, physicalCell,
                new ModelVector(0, 0, 1), 1, 1, 1);
        List<ActuatorPlumeSample> plumes = projector.project(
                ThrusterPlumeFixtures.solution(List.of(actuator)), List.of(), anchor);
        assertEquals(1, plumes.size(), "a real shipyard placement must survive the bounded wire");
        assertEquals(new ModelPoint(2.25, 1.25, -8.75), plumes.get(0).position());
        assertEquals(physicalCell, anchor.plus(new ModelVector(plumes.get(0).position().x(),
                plumes.get(0).position().y(), plumes.get(0).position().z())));
        assertEquals(actuator.thrustDirection(), plumes.get(0).thrustDirection());
    }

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
    @DisplayName("the impaired bit is the only thing that separates two equal magnitudes")
    void impairedIsWhatSeparatesEqualMagnitudes() {
        // This is the disclosure ADR-0042 D3 records: a healthy actuator at half throttle and a
        // half-health actuator at full throttle publish the same magnitude, so the bit is
        // genuinely extra information rather than something the magnitude already implies.
        List<ActuatorPlumeSample> throttled = projector.project(
                ThrusterPlumeFixtures.solution(List.of(Actuator.engine(1L, 0.0, 0.5))));
        List<ActuatorPlumeSample> damaged = projector.project(
                ThrusterPlumeFixtures.solution(
                        List.of(Actuator.engine(1L, 0.0, 1.0).degraded(0.5, 1.0))));

        assertEquals(throttled.get(0).magnitude(), damaged.get(0).magnitude(), 1e-9);
        assertFalse(throttled.get(0).impaired());
        assertTrue(damaged.get(0).impaired());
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
    @DisplayName("an excluded actuator has no descriptor to publish, and no reason to publish it with")
    void anExcludedActuatorHasNothingToPublish() {
        // ActuatorFeasibility.exclusions() is a key-to-reason map: it carries no descriptor, so an
        // excluded actuator has no position in the solution at all. What this asserts is the other
        // half — that the reason itself has no way onto the wire, now or after a later edit.
        PropulsionSolution solution = ThrusterPlumeFixtures.solution(
                List.of(Actuator.engine(1L, 0.0, 1.0)),
                Map.of(2L, ActuatorExclusionReason.HEAT_LOCKED));

        List<ActuatorPlumeSample> plumes = projector.project(solution);

        assertEquals(1, plumes.size());
        assertEquals(new ModelPoint(0.0, 0.0, -8.0), plumes.get(0).position());
        for (RecordComponent component : ActuatorPlumeSample.class.getRecordComponents()) {
            assertFalse(
                    ActuatorExclusionReason.class.isAssignableFrom(component.getType()),
                    "the presentation contract must never carry an exclusion reason, found "
                            + component.getName());
        }
    }

    @Test
    @DisplayName("an actuator the wire cannot place exactly is dropped rather than misplaced")
    void positionOutsideTheWireRangeIsDropped() {
        PropulsionSolution solution = ThrusterPlumeFixtures.solution(List.of(
                Actuator.engine(1L, 0.0, 1.0),
                Actuator.engine(2L, ActuatorPlumeSample.MAX_POSITION_METRES + 64.0, 1.0)));

        List<ActuatorPlumeSample> plumes = projector.project(solution);

        assertEquals(1, plumes.size());
        assertEquals(0.0, plumes.get(0).position().x(), 0.0);
    }

    @Test
    @DisplayName("of a published set, an engine still firing burns on, as it burns now")
    void stillBurningKeepsWhatFiresAsItFiresNow() {
        List<ActuatorPlumeSample> published = projector.project(ThrusterPlumeFixtures.solution(
                List.of(Actuator.engine(1L, 0.0, 1.0), Actuator.engine(2L, 2.0, 1.0))));

        List<ActuatorPlumeSample> burning = projector.stillBurning(ThrusterPlumeFixtures.solution(
                List.of(Actuator.engine(1L, 0.0, 1.0), Actuator.engine(2L, 2.0, 0.4))), published,
                ModelPoint.ORIGIN);

        assertEquals(projector.project(ThrusterPlumeFixtures.solution(
                List.of(Actuator.engine(1L, 0.0, 1.0), Actuator.engine(2L, 2.0, 0.4)))), burning);
    }

    @Test
    @DisplayName("an engine throttled below sight, starved, broken off or gone is not still burning")
    void stillBurningDropsEveryWayAnEngineGoesOut() {
        List<Actuator> lit = List.of(Actuator.engine(1L, 0.0, 1.0), Actuator.engine(2L, 2.0, 1.0),
                Actuator.engine(3L, 4.0, 1.0), Actuator.engine(4L, 6.0, 1.0));
        List<ActuatorPlumeSample> published = projector.project(ThrusterPlumeFixtures.solution(lit));
        assertEquals(4, published.size());

        PropulsionSolution after = ThrusterPlumeFixtures.solution(
                List.of(Actuator.engine(1L, 0.0, 1.0), Actuator.engine(2L, 2.0, 0.001)),
                Map.of(3L, ActuatorExclusionReason.POWER_STARVED));

        assertEquals(List.of(published.get(0)), projector.stillBurning(after, published, ModelPoint.ORIGIN));
        assertTrue(projector.stillBurning(ThrusterPlumeFixtures.solution(List.of()), published, ModelPoint.ORIGIN)
                .isEmpty(), "a ship that solved nothing burns nothing");
    }

    @Test
    @DisplayName("a published engine the cap now gives to a brighter one has not gone out")
    void anEngineDisplacedByTheCapIsStillBurning() {
        int cap = ThrusterPlumeStyle.MAX_PLUMES_PER_SHIP;
        List<Actuator> actuators = new ArrayList<>();
        for (int index = 0; index < cap * 2; index++) {
            actuators.add(Actuator.engine(index + 1L, index, index < cap ? 0.3 : 0.05));
        }
        List<ActuatorPlumeSample> published = projector.project(ThrusterPlumeFixtures.solution(actuators));
        List<Actuator> brighter = new ArrayList<>();
        for (int index = 0; index < cap * 2; index++) {
            brighter.add(Actuator.engine(index + 1L, index, index < cap ? 0.3 : 1.0));
        }

        List<ActuatorPlumeSample> burning = projector.stillBurning(
                ThrusterPlumeFixtures.solution(brighter), published, ModelPoint.ORIGIN);

        assertEquals(published, burning);
        assertTrue(Collections.disjoint(published, projector.project(ThrusterPlumeFixtures.solution(brighter),
                published)), "the fixture really does push every one out of the capped set");
    }

    @Test
    @DisplayName("still burning is measured from the same anchor the set was published against")
    void stillBurningUsesThePublicationAnchor() {
        ModelPoint anchor = new ModelPoint(-28700000.25, 128.25, 12300000.25);
        Actuator actuator = new Actuator(1, ActuatorClass.MAIN_ENGINE,
                anchor.plus(new ModelVector(2.25, 1.25, -8.75)), new ModelVector(0, 0, 1), 1, 1, 1);
        PropulsionSolution solution = ThrusterPlumeFixtures.solution(List.of(actuator));
        List<ActuatorPlumeSample> published = projector.project(solution, List.of(), anchor);

        assertEquals(published, projector.stillBurning(solution, published, anchor));
        assertTrue(projector.stillBurning(solution, published, ModelPoint.ORIGIN).isEmpty());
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
    @DisplayName("an actuator already being drawn keeps its place against a marginally brighter one")
    void selectionIsStickyAgainstAMarginalContender() {
        List<Actuator> actuators = new ArrayList<>();
        int cap = ThrusterPlumeStyle.MAX_PLUMES_PER_SHIP;
        for (int index = 0; index < cap + 1; index++) {
            actuators.add(Actuator.engine(index + 1L, index, 0.60));
        }
        List<ActuatorPlumeSample> first = projector.project(
                ThrusterPlumeFixtures.solution(actuators));
        assertEquals(cap, first.size());

        // The one actuator that did not make the cut creeps just above the dimmest that did.
        List<Actuator> nudged = new ArrayList<>(actuators);
        nudged.set(cap, actuators.get(cap).withThrottle(0.66));
        List<ActuatorPlumeSample> second = projector.project(
                ThrusterPlumeFixtures.solution(nudged), first);

        assertEquals(first, second, "a 6% edge is not worth swapping a drawn nozzle for");
    }

    @Test
    @DisplayName("a contender that is clearly brighter does take a place")
    void aClearlyBrighterContenderTakesAPlace() {
        List<Actuator> actuators = new ArrayList<>();
        int cap = ThrusterPlumeStyle.MAX_PLUMES_PER_SHIP;
        for (int index = 0; index < cap + 1; index++) {
            actuators.add(Actuator.engine(index + 1L, index, 0.30));
        }
        List<ActuatorPlumeSample> first = projector.project(
                ThrusterPlumeFixtures.solution(actuators));

        List<Actuator> nudged = new ArrayList<>(actuators);
        nudged.set(cap, actuators.get(cap).withThrottle(1.0));
        List<ActuatorPlumeSample> second = projector.project(
                ThrusterPlumeFixtures.solution(nudged), first);

        assertTrue(
                second.stream().anyMatch(plume -> plume.magnitude() > 0.9),
                "a full-throttle actuator must displace one at 30%");
    }

    @Test
    @DisplayName("stickiness keeps a manoeuvring capital ship's drawn nozzles from reshuffling")
    void stickinessBoundsChurnOnAManoeuvringCapitalShip() {
        int actuatorCount = ThrusterPlumeStyle.MAX_PLUMES_PER_SHIP * 4;
        List<ActuatorPlumeSample> previous = List.of();
        int churn = 0;
        int publications = 0;
        for (int publication = 0; publication < 40; publication++) {
            List<Actuator> actuators = new ArrayList<>();
            for (int index = 0; index < actuatorCount; index++) {
                double throttle = 0.5 + 0.45 * Math.sin((publication + index * 3) / 5.0);
                actuators.add(Actuator.engine(
                        index + 1L, index, Math.max(0.05, Math.min(1.0, throttle))));
            }
            List<ActuatorPlumeSample> current = projector.project(
                    ThrusterPlumeFixtures.solution(actuators), previous);
            if (!previous.isEmpty()) {
                churn += changedCount(previous, current);
                publications++;
            }
            previous = current;
        }

        double perPublication = churn / (double) publications;
        assertTrue(
                perPublication <= 3.0,
                "drawn nozzles changed identity " + perPublication + " times per publication");
    }

    private static int changedCount(
            List<ActuatorPlumeSample> before, List<ActuatorPlumeSample> after) {
        int changed = 0;
        for (ActuatorPlumeSample sample : after) {
            boolean held = before.stream()
                    .anyMatch(previous -> previous.position().equals(sample.position()));
            if (!held) {
                changed++;
            }
        }
        return changed;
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
