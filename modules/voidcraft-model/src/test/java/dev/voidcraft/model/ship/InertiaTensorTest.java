package dev.voidcraft.model.ship;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * The inertia tensor's <i>shape</i> is pinned here. Issue #11 recorded the live values on
 * {@link dev.voidcraft.model.physics.PhysicsForceSnapshot}. Which point a solver should take
 * them about is still unconsumed; no test here assumes one.
 */
class InertiaTensorTest {

    @Test
    @DisplayName("a non-finite component is refused rather than integrated")
    void nonFiniteRefused() {
        assertThrows(IllegalArgumentException.class,
                () -> new InertiaTensor(Double.NaN, 0, 0, 0, 1, 0, 0, 0, 1));
        assertThrows(IllegalArgumentException.class,
                () -> new InertiaTensor(1, 0, 0, 0, Double.POSITIVE_INFINITY, 0, 0, 0, 1));
    }

    @Test
    @DisplayName("the trace is Ixx + Iyy + Izz")
    void traceIsTheDiagonalSum() {
        InertiaTensor tensor = new InertiaTensor(2, 0.1, 0, 0.1, 3, 0, 0, 0, 5);
        assertEquals(10.0, tensor.trace(), 0.0);
    }

    @Test
    @DisplayName("row-major factory keeps the nine components in the order a Matrix3dc reports them")
    void rowMajorFactory() {
        InertiaTensor tensor = InertiaTensor.rowMajor(1, 2, 3, 4, 5, 6, 7, 8, 9);
        assertEquals(1.0, tensor.ixx());
        assertEquals(5.0, tensor.iyy());
        assertEquals(9.0, tensor.izz());
        assertEquals(6.0, tensor.iyz());
    }
}
