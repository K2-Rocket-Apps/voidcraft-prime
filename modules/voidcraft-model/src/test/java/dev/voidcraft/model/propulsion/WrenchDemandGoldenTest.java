package dev.voidcraft.model.propulsion;

import static org.junit.jupiter.api.Assertions.assertEquals;

import dev.voidcraft.model.physics.Wrench;
import dev.voidcraft.model.ship.InertiaTensor;
import dev.voidcraft.model.ship.MassProperties;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.ModelVector;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Hand-derived acceleration-to-wrench conversions: {@code F = m·a} and {@code τ = I·α} with the
 * tensor consumed row-major on model axes about the centre of mass, per ADR-0014.
 *
 * <p>Every number is written out, in the style Issue #11's golden tests pinned: a test asserting
 * "length is positive" would pass a transposed tensor, and a transposed tensor is exactly the
 * silent convention error {@code InertiaTensor} exists to make loud.
 */
class WrenchDemandGoldenTest {

    @Test
    @DisplayName("F = m·a on each axis")
    void linearDemandIsMassTimesAcceleration() {
        AccelerationRequest request = new AccelerationRequest(
                new ModelVector(2.0, -0.5, 4.0), ModelVector.ZERO);
        Wrench demand = request.demandedWrench(
                new MassProperties(52_500.0, new ModelPoint(8, 6.5, 8)),
                new InertiaTensor(1, 0, 0, 0, 1, 0, 0, 0, 1));

        assertEquals(105_000.0, demand.forceNewtons().x(), 1e-9);
        assertEquals(-26_250.0, demand.forceNewtons().y(), 1e-9);
        assertEquals(210_000.0, demand.forceNewtons().z(), 1e-9);
        assertEquals(0.0, demand.torqueNewtonMetres().length(), 0.0);
    }

    @Test
    @DisplayName("τ = I·α row-major, so products of inertia couple the axes")
    void angularDemandUsesTheFullTensor() {
        // I = | 100  10   0 |         α = (0.2, 0.1, 0.05)
        //     |  10 200  20 |
        //     |   0  20 300 |
        // τx = 100·0.2 + 10·0.1 +  0·0.05 = 21
        // τy =  10·0.2 + 200·0.1 + 20·0.05 = 23
        // τz =   0·0.2 +  20·0.1 + 300·0.05 = 17
        AccelerationRequest request = new AccelerationRequest(
                ModelVector.ZERO, new ModelVector(0.2, 0.1, 0.05));
        Wrench demand = request.demandedWrench(
                new MassProperties(1000.0, ModelPoint.ORIGIN),
                new InertiaTensor(100, 10, 0, 10, 200, 20, 0, 20, 300));

        assertEquals(21.0, demand.torqueNewtonMetres().x(), 1e-12);
        assertEquals(23.0, demand.torqueNewtonMetres().y(), 1e-12);
        assertEquals(17.0, demand.torqueNewtonMetres().z(), 1e-12);
        assertEquals(0.0, demand.forceNewtons().length(), 0.0);
    }

    @Test
    @DisplayName("a transposed tensor gives a different answer, so the convention is testable")
    void transpositionIsVisible() {
        // Asymmetric tensor: transposing it must change I·α, or row-versus-column would be
        // unobservable here and a backend reporting column-major would pass silently.
        InertiaTensor rowMajor = new InertiaTensor(100, 50, 0, 10, 200, 0, 0, 0, 300);
        InertiaTensor transposed = new InertiaTensor(100, 10, 0, 50, 200, 0, 0, 0, 300);
        ModelVector alpha = new ModelVector(1.0, 0.0, 0.0);

        assertEquals(100.0, rowMajor.times(alpha).x(), 0.0);
        assertEquals(10.0, rowMajor.times(alpha).y(), 0.0);
        assertEquals(50.0, transposed.times(alpha).y(), 0.0);
    }

    @Test
    @DisplayName("the demanded wrench tracks a changed mass without the caller changing anything")
    void sameRequestHeavierShip() {
        AccelerationRequest request = new AccelerationRequest(
                new ModelVector(0, 0, 1.0), ModelVector.ZERO);
        InertiaTensor tensor = new InertiaTensor(1, 0, 0, 0, 1, 0, 0, 0, 1);

        Wrench light = request.demandedWrench(
                new MassProperties(1_000.0, ModelPoint.ORIGIN), tensor);
        Wrench heavy = request.demandedWrench(
                new MassProperties(52_500.0, ModelPoint.ORIGIN), tensor);

        assertEquals(1_000.0, light.forceNewtons().z(), 0.0);
        assertEquals(52_500.0, heavy.forceNewtons().z(), 0.0);
    }
}
