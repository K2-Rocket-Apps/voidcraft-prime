package dev.voidcraft.model.atmosphere;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class LifeSupportMathTest {

    private static final AtmosphereTuning TUNING = AtmosphereTuning.defaults();

    @Test
    @DisplayName("ADR-0034 D3: no delivered power means no gas moves at all")
    void unpoweredLifeSupportDoesNothing() {
        CompartmentGasState empty = new CompartmentGasState(10, CompartmentAtmosphere.VACUUM);
        LifeSupportEffect effect = LifeSupportMath.effect(empty, 1, 0.0, 1.0, TUNING);
        assertTrue(effect.isIdle());
        assertEquals(0.0, effect.oxygenAdded());
        assertEquals(0.0, effect.inertAdded());
        assertEquals(0.0, effect.inertScrubbed());
    }

    @Test
    @DisplayName("a half-served unit moves exactly half of what a fully served one moves")
    void outputScalesWithTheServedFraction() {
        CompartmentGasState empty = new CompartmentGasState(100, CompartmentAtmosphere.VACUUM);
        LifeSupportEffect full = LifeSupportMath.effect(empty, 1, 1.0, 1.0, TUNING);
        LifeSupportEffect half = LifeSupportMath.effect(empty, 1, 0.5, 1.0, TUNING);
        assertEquals(full.oxygenAdded() / 2.0, half.oxygenAdded(), 1e-12);
        assertEquals(full.inertAdded() / 2.0, half.inertAdded(), 1e-12);
    }

    @Test
    @DisplayName("one tick of a fully served unit is exactly its rated capacity, not more")
    void oneTickIsBoundedByRatedCapacity() {
        CompartmentGasState empty = new CompartmentGasState(1_000, CompartmentAtmosphere.VACUUM);
        LifeSupportEffect effect = LifeSupportMath.effect(empty, 1, 1.0, 1.0, TUNING);
        assertEquals(TUNING.lifeSupportOxygenRate(), effect.oxygenAdded(), 1e-12);
        assertEquals(TUNING.lifeSupportInertRate(), effect.inertAdded(), 1e-12);
    }

    @Test
    @DisplayName("capacity is per unit, so two units do twice the work of one")
    void capacityScalesWithUnitCount() {
        CompartmentGasState empty = new CompartmentGasState(1_000, CompartmentAtmosphere.VACUUM);
        LifeSupportEffect one = LifeSupportMath.effect(empty, 1, 1.0, 1.0, TUNING);
        LifeSupportEffect three = LifeSupportMath.effect(empty, 3, 1.0, 1.0, TUNING);
        assertEquals(3.0 * one.oxygenAdded(), three.oxygenAdded(), 1e-12);
        assertEquals(3.0 * one.inertAdded(), three.inertAdded(), 1e-12);
    }

    @Test
    @DisplayName("a vented room refills to exactly the nominal mix and stops there")
    void refillConvergesOnNominalAndStops() {
        CompartmentGasState state = new CompartmentGasState(20, CompartmentAtmosphere.VACUUM);
        for (int tick = 0; tick < 20_000; tick++) {
            LifeSupportEffect effect = LifeSupportMath.effect(state, 1, 1.0, 1.0, TUNING);
            state = state.withGas(apply(state.gas(), effect));
        }
        assertEquals(
                TUNING.nominalPressurePascals(), state.pressurePascals(TUNING), 1e-6);
        assertEquals(TUNING.nominalOxygenFraction(), state.gas().oxygenFraction(), 1e-9);
        assertTrue(LifeSupportMath.effect(state, 1, 1.0, 1.0, TUNING).isIdle(),
                "a compartment already at target gives life support nothing to do");
    }

    @Test
    @DisplayName("a huge step cannot overshoot the target: capacity bounds, targets clamp")
    void refillNeverOvershoots() {
        CompartmentGasState state = new CompartmentGasState(4, CompartmentAtmosphere.VACUUM);
        LifeSupportEffect effect = LifeSupportMath.effect(state, 1_000, 1.0, 100_000.0, TUNING);
        CompartmentAtmosphere after = apply(state.gas(), effect);
        assertEquals(
                TUNING.nominalPressurePascals(),
                after.pressurePascals(4, TUNING),
                1e-6,
                "a step long enough to do anything still stops at nominal");
        assertEquals(TUNING.nominalOxygenFraction(), after.oxygenFraction(), 1e-9);
    }

    @Test
    @DisplayName("inert gas above target is scrubbed, and oxygen is never scrubbed")
    void scrubbingRemovesInertOnly() {
        double nominal = TUNING.nominalMolesPerCell() * 10;
        CompartmentGasState state = new CompartmentGasState(
                10, new CompartmentAtmosphere(nominal * TUNING.nominalOxygenFraction(), nominal));
        LifeSupportEffect effect = LifeSupportMath.effect(state, 1, 1.0, 1.0, TUNING);
        assertEquals(TUNING.lifeSupportScrubRate(), effect.inertScrubbed(), 1e-12);
        assertEquals(0.0, effect.inertAdded());
        assertEquals(0.0, effect.oxygenAdded(), "oxygen is already at target");
    }

    @Test
    @DisplayName("an over-oxygenated room is left alone: there is no oxygen sink in this model")
    void excessOxygenIsNotRemoved() {
        double nominal = TUNING.nominalMolesPerCell() * 5;
        CompartmentGasState state =
                new CompartmentGasState(5, new CompartmentAtmosphere(nominal, 0.0));
        LifeSupportEffect effect = LifeSupportMath.effect(state, 1, 1.0, 1.0, TUNING);
        assertEquals(0.0, effect.oxygenAdded());
        assertEquals(0.0, effect.inertScrubbed(), "inert gas is below target, not above it");
        assertTrue(effect.inertAdded() > 0.0, "the inert share is still topped up");
    }

    @Test
    @DisplayName("a room the crew can breathe but that is short on inert gas still gets topped up")
    void partialDeficitsAreServedIndependently() {
        double nominal = TUNING.nominalMolesPerCell() * 8;
        CompartmentGasState state = new CompartmentGasState(
                8, new CompartmentAtmosphere(nominal * TUNING.nominalOxygenFraction(), 0.0));
        LifeSupportEffect effect = LifeSupportMath.effect(state, 1, 1.0, 1.0, TUNING);
        assertEquals(0.0, effect.oxygenAdded(), 1e-12);
        assertEquals(TUNING.lifeSupportInertRate(), effect.inertAdded(), 1e-12);
    }

    @Test
    @DisplayName("a compartment at target draws no watts, so idle life support is not a load")
    void idleUnitsDeclareNoDemand() {
        CompartmentGasState nominal =
                new CompartmentGasState(6, TUNING.nominalAtmosphere(6));
        assertFalse(LifeSupportMath.wouldAct(nominal, TUNING));
        assertTrue(LifeSupportMath.wouldAct(
                new CompartmentGasState(6, CompartmentAtmosphere.VACUUM), TUNING));
    }

    @Test
    @DisplayName("invalid served fractions, unit counts, and steps are refused")
    void invalidArgumentsAreRefused() {
        CompartmentGasState state = new CompartmentGasState(4, CompartmentAtmosphere.VACUUM);
        assertThrows(IllegalArgumentException.class,
                () -> LifeSupportMath.effect(state, 1, -0.1, 1.0, TUNING));
        assertThrows(IllegalArgumentException.class,
                () -> LifeSupportMath.effect(state, 1, 1.1, 1.0, TUNING));
        assertThrows(IllegalArgumentException.class,
                () -> LifeSupportMath.effect(state, 0, 1.0, 1.0, TUNING));
        assertThrows(IllegalArgumentException.class,
                () -> LifeSupportMath.effect(state, 1, 1.0, 0.0, TUNING));
        assertThrows(IllegalArgumentException.class,
                () -> LifeSupportMath.effect(state, 1, Double.NaN, 1.0, TUNING));
    }

    private static CompartmentAtmosphere apply(
            CompartmentAtmosphere gas, LifeSupportEffect effect) {
        return gas.plus(effect.oxygenAdded(), effect.inertAdded())
                .withdrawInert(effect.inertScrubbed());
    }
}
