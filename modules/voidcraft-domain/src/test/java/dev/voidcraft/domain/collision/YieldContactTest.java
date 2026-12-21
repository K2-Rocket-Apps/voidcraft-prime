package dev.voidcraft.domain.collision;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.collision.CollisionWitness;
import dev.voidcraft.model.physics.ActuatorGeneration;
import dev.voidcraft.model.ship.MassProperties;
import dev.voidcraft.model.ship.ShipKinematics;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.WorldVector;
import dev.voidcraft.model.time.TickStamp;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;

final class YieldContactTest {
    private static CollisionStepRing.Body sliding(int id, double x, double y, double speed, double lateral) {
        var k = new ShipKinematics(EpisodeFixtures.ship(id), EpisodeFixtures.frame(EpisodeFixtures.SPACE, x, y, 0),
                new MassProperties(1000, new ModelPoint(.5, .5, .5)), EpisodeFixtures.INERTIA,
                new WorldVector(speed, lateral, 0), WorldVector.ZERO, new TickStamp(1), 10);
        var sample = new CollisionWitness.Sample(k, ActuatorGeneration.INITIAL, 1, 10, 10);
        return new CollisionStepRing.Body(sample, 1.0 / 60, false, false, false, false, id,
                Optional.of(WorldVector.ZERO));
    }

    @Test
    void crossingAFullMetreBeforeExitStillPaysForTheEntireLayer() {
        var a = sliding(1, 0, 0, 150, 120);
        var b = sliding(2, 1, 0, 0, 0);
        var cell = new BlockCell(0, 0, 0);
        var plan = new YieldContact.Plan(a, b, List.of(new YieldContact.Face(cell, cell, 100_000)));
        double j = -plan.solve(List.of(a, b)).orElseThrow().onA().x();
        assertEquals(100_000, j * (150 - j / 1000), 1e-6);
    }

    @Test
    void glancingContactStopsPayingAtTheSideExit() {
        var a = sliding(1, 0, 0, 30, 120);
        var b = sliding(2, 1, 0, 0, 0);
        var cell = new BlockCell(0, 0, 0);
        var plan = new YieldContact.Plan(a, b, List.of(new YieldContact.Face(cell, cell, 100_000)));
        double j = -plan.solve(List.of(a, b)).orElseThrow().onA().x();
        // Two metres of lateral travel. The faces separate halfway through a half-metre normal stroke.
        assertEquals(25_000, j * (30 - j / 1000), 1e-6);
    }

    @Test
    void simultaneousSlidingFacesWeightTheLeverByTheirIndividualStrokes() {
        var a = sliding(1, 0, 0, 30, 120);
        var b = sliding(2, 1, -.25, 0, 0);
        var low = new YieldContact.Face(new BlockCell(0, 0, 0), new BlockCell(0, 0, 0), 1000);
        var high = new YieldContact.Face(new BlockCell(0, 1, 0), new BlockCell(0, 2, 0), 1000);
        var one = new YieldContact.Plan(a, b, List.of(low, high)).solve(List.of(a, b)).orElseThrow();
        var two = new YieldContact.Plan(a, b, List.of(high, low)).solve(List.of(a, b)).orElseThrow();
        // Contact centres .375 and 1.875 exit after .75 and 1.75 metres respectively.
        assertEquals(1.425, one.at().y(), 1e-6);
        assertEquals(one.at().y(), two.at().y(), 1e-9);
    }

    @Test
    void onlyTheSweptActivePairReceivesAnOpposingLoadAndItCannotReplay() {
        var w = EpisodeFixtures.shipOnShip(EpisodeFixtures.ship(1), EpisodeFixtures.ship(2),
                10, 100, 64, new BlockCell(0, 0, 0));
        var other = (dev.voidcraft.model.collision.CollisionWitness.Body) w.bodyB();
        var a = new CollisionStepRing.Body(w.bodyA().before(), 1.0 / 60, false, false, false, false, 1,
                Optional.of(dev.voidcraft.model.space.WorldVector.ZERO));
        var b = new CollisionStepRing.Body(other.before(), 1.0 / 60, false, false, false, false, 2,
                Optional.of(dev.voidcraft.model.space.WorldVector.ZERO));
        var face = new YieldContact.Face(w.bodyA().cell(), other.cell(), 100_000);
        var plan = new YieldContact.Plan(a, b, List.of(face));
        assertTrue(plan.solve(List.of(a)).isEmpty());
        var changed = new CollisionStepRing.Body(other.before(), 1.0 / 60, false, false, false, false, 3,
                b.knownLinearAcceleration());
        assertTrue(plan.solve(List.of(a, changed)).isEmpty());
        var load = plan.solve(List.of(a, b)).orElseThrow();
        assertTrue(load.onA().x() < 0);
        assertEquals(0, load.onA().y());
        assertTrue(plan.solve(List.of(a, b)).isEmpty());
        assertTrue(new YieldContact.Plan(a, b, List.of()).solve(List.of(a, b)).isEmpty());
    }

    @Test
    void simultaneousSymmetricLoadsDoNotInduceOrderDependentSpin() {
        var w = EpisodeFixtures.shipOnShip(EpisodeFixtures.ship(1), EpisodeFixtures.ship(2),
                10, 100, 64, new BlockCell(0, 0, 0));
        var other = (dev.voidcraft.model.collision.CollisionWitness.Body) w.bodyB();
        var a = new CollisionStepRing.Body(w.bodyA().before(), 1.0 / 60, false, false, false, false, 1,
                Optional.of(dev.voidcraft.model.space.WorldVector.ZERO));
        var b = new CollisionStepRing.Body(other.before(), 1.0 / 60, false, false, false, false, 2,
                Optional.of(dev.voidcraft.model.space.WorldVector.ZERO));
        var low = new YieldContact.Face(new BlockCell(0, -1, 0), new BlockCell(0, -1, 0), 1000);
        var high = new YieldContact.Face(new BlockCell(0, 1, 0), new BlockCell(0, 1, 0), 1000);
        var one = new YieldContact.Plan(a, b, List.of(low, high)).solve(List.of(a, b)).orElseThrow();
        var two = new YieldContact.Plan(a, b, List.of(high, low)).solve(List.of(a, b)).orElseThrow();
        assertEquals(64.5, one.at().y(), 1e-6);
        assertEquals(one.at(), two.at());
        var stiff = new YieldContact.Face(high.a(), high.b(), 3000);
        var three = new YieldContact.Plan(a, b, List.of(low, stiff)).solve(List.of(a, b)).orElseThrow();
        assertEquals(65, three.at().y(), 1e-6);
    }

    @Test
    void integratedResistancePaysOnlyForTheSweptStroke() {
        // A 2 MN crush load through 0.25 m dissipates 500 kJ from 5 MJ.
        double j = YieldContact.impulse(1000, 100, 2_000_000, 0.25);
        assertEquals(500_000, j * (100 - j / 2000), 1e-6);
        assertTrue(j > 0 && j < 100_000);
        assertTrue(YieldContact.impulse(1000, 100, 4_000_000, 0.25) > j);
    }

    @Test
    void noTractionOrResistanceFromAnOpenCell() {
        assertEquals(0, YieldContact.impulse(1000, -10, 400_000, 0.1));
        assertEquals(0, YieldContact.impulse(1000, 10, 0, 0.1));
        assertEquals(0, YieldContact.impulse(1000, 10, 400_000, 0));
        assertEquals(0, YieldContact.impulse(1000, 2, 400_000, 0.1));
        assertEquals(0, YieldContact.impulse(1000, 10, Double.NaN, 0.1));
    }

    @Test
    void equalAndOppositeAtContactAndNoExtraRebound() {
        double a = 2_516_200;
        double b = 10_977_500;
        double m = a * b / (a + b);
        double j = YieldContact.impulse(m, 100, 4e8, .75);
        double v = 100 - j / a;
        double w = j / b;
        assertEquals(a * 100, a * v + b * w, 1e-6);
        assertEquals(3e8, .5 * (a * (10000 - v * v) - b * w * w), 1e-5);
        assertEquals(0, 100 - YieldContact.impulse(m, 100, 1e11, 1) / m, 1e-9);
    }

    @Test
    void sameWorkIfTheStepIsSubdivided() {
        double j = YieldContact.impulse(1000, 100, 2_000_000, 0.25);
        assertEquals(YieldContact.impulse(1000, 100, 2_000_000, .5),
                j + YieldContact.impulse(1000, 100 - j / 1000, 2_000_000, .25), 1e-7);
    }
}
