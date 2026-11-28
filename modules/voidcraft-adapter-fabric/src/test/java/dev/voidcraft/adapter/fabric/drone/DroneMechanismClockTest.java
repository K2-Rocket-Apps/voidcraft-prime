package dev.voidcraft.adapter.fabric.drone;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.component.ComponentGrade;
import dev.voidcraft.model.drone.DroneState;
import org.junit.jupiter.api.Test;

class DroneMechanismClockTest {
    @Test
    void shortChargePreservesShutdownUntilTheLastAuthoredFrameOfEveryGrade() {
        long parked = DroneMechanismClock.update(700, 800, false, DroneState.CLAMPED,
                DroneState.DOCKED_CHARGING, 0, 0);
        long charged = DroneMechanismClock.update(parked, 811, false, DroneState.DOCKED_CHARGING,
                DroneState.DOCKED_IDLE, 0, 0);
        assertEquals(800, charged);
        // Drones are built in the original three classes only (ADR-0174 D4).
        for (ComponentGrade grade : ComponentGrade.throughCapital()) {
            int duration = switch (grade) {
                case LIGHT -> 30;
                case STANDARD -> 40;
                case CAPITAL -> 52;
                case SUPERCAPITAL, STRATEGIC -> throw new AssertionError(grade);
            };
            assertTrue(DroneMechanismClock.shuttingDown(grade, 811 - charged));
            assertTrue(DroneMechanismClock.shuttingDown(grade, 800 + duration - 1 - charged));
            assertFalse(DroneMechanismClock.shuttingDown(grade, 800 + duration - charged));
        }
    }

    @Test
    void freshParkedCommissionsStayIdleAndLeavingTheReleaseDetentStartsTheClampClock() {
        long parked = DroneMechanismClock.update(0, 0, true, DroneState.DOCKED_IDLE, DroneState.DOCKED_IDLE, 0, 0);
        assertFalse(DroneMechanismClock.shuttingDown(ComponentGrade.CAPITAL, -parked));
        long clamp = DroneMechanismClock.update(parked, 110, false, DroneState.DOCKING, DroneState.DOCKING, 100, 98);
        assertEquals(110, clamp);
        assertEquals(clamp, DroneMechanismClock.update(clamp, 111, false, DroneState.DOCKING,
                DroneState.DOCKING, 98, 96));
    }
}
