package dev.voidcraft.domain.atmosphere;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.atmosphere.CompartmentConnection;
import dev.voidcraft.model.atmosphere.CompartmentId;
import dev.voidcraft.model.atmosphere.ConnectionId;
import dev.voidcraft.model.atmosphere.ConnectionKind;
import dev.voidcraft.model.atmosphere.InterlockVerdict;
import dev.voidcraft.model.atmosphere.PressureInterlock;
import dev.voidcraft.model.space.BlockCell;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** The aperture-level half of the interlock: which pressures count as this door's sides. */
class DoorInterlockTest {

    private static final double RATING = 5_000.0;
    private static final CompartmentId A = new CompartmentId(1L);
    private static final CompartmentId B = new CompartmentId(2L);
    private static final CompartmentId C = new CompartmentId(3L);

    @Test
    @DisplayName("a vacuum-facing door counts the exterior as a side at zero")
    void vacuumIsASideAtZero() {
        PressureInterlock decision = DoorInterlock.evaluate(
                door(true, A), pressures(Map.of(A, 101_325.0)), RATING, false);

        assertEquals(InterlockVerdict.REFUSED_DIFFERENTIAL, decision.verdict());
        assertEquals(101_325.0, decision.differentialPascals(), 1.0e-9);
        assertEquals(0.0, decision.lowestPascals(), 1.0e-9);
    }

    @Test
    @DisplayName("an evacuated lock may open its own exterior door")
    void anEvacuatedLockOpensOutward() {
        PressureInterlock decision = DoorInterlock.evaluate(
                door(true, A), pressures(Map.of(A, 400.0)), RATING, false);

        assertEquals(InterlockVerdict.PERMITTED, decision.verdict());
        assertTrue(decision.permitsOpening());
    }

    @Test
    @DisplayName("two equally pressurised rooms open on each other")
    void equalRoomsOpen() {
        PressureInterlock decision = DoorInterlock.evaluate(
                door(false, A, B),
                pressures(Map.of(A, 101_325.0, B, 101_325.0)),
                RATING,
                false);

        assertEquals(InterlockVerdict.PERMITTED, decision.verdict());
    }

    @Test
    @DisplayName("a three-sided cluster is judged on its widest spread, not on a pair")
    void widestSpreadDecides() {
        PressureInterlock decision = DoorInterlock.evaluate(
                door(false, A, B, C),
                pressures(Map.of(A, 101_325.0, B, 99_000.0, C, 50_000.0)),
                RATING,
                false);

        assertEquals(InterlockVerdict.REFUSED_DIFFERENTIAL, decision.verdict());
        assertEquals(101_325.0, decision.highestPascals(), 1.0e-9);
        assertEquals(50_000.0, decision.lowestPascals(), 1.0e-9);
    }

    @Test
    @DisplayName("a room nothing can price reads as vacuum rather than throwing")
    void anUnpricedRoomReadsAsVacuum() {
        PressureInterlock decision = DoorInterlock.evaluate(
                door(false, A, B), pressures(Map.of(A, 101_325.0)), RATING, false);

        assertEquals(InterlockVerdict.REFUSED_DIFFERENTIAL, decision.verdict());
        assertEquals(0.0, decision.lowestPascals(), 1.0e-9);
    }

    @Test
    @DisplayName("a non-finite or negative pressure is clamped to vacuum, not propagated")
    void malformedPressuresAreClamped() {
        PressureInterlock decision = DoorInterlock.evaluate(
                door(false, A, B),
                endpoint -> endpoint.equals(A) ? 101_325.0 : Double.NaN,
                RATING,
                false);

        assertEquals(InterlockVerdict.REFUSED_DIFFERENTIAL, decision.verdict());
        assertEquals(0.0, decision.lowestPascals(), 1.0e-9);
    }

    @Test
    @DisplayName("an override is carried through to the verdict")
    void overrideIsCarried() {
        assertEquals(
                InterlockVerdict.OVERRIDDEN,
                DoorInterlock.evaluate(
                                door(true, A), pressures(Map.of(A, 101_325.0)), RATING, true)
                        .verdict());
    }

    private static java.util.function.ToDoubleFunction<CompartmentId> pressures(
            Map<CompartmentId, Double> table) {
        return endpoint -> table.getOrDefault(endpoint, 0.0);
    }

    private static CompartmentConnection door(boolean vacuum, CompartmentId... endpoints) {
        return new CompartmentConnection(
                new ConnectionId(7L),
                ConnectionKind.DOOR,
                false,
                1,
                List.of(new BlockCell(0, 0, 0)),
                false,
                List.of(endpoints),
                vacuum);
    }
}
