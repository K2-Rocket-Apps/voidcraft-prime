package dev.voidcraft.adapter.fabric.seat;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.contract.seat.SeatCommand;
import dev.voidcraft.model.helm.AssistFlags;
import dev.voidcraft.model.helm.HelmIntent;
import org.junit.jupiter.api.Test;

/** What the seat channel turns a stick into, and how much of it a seat may send (ADR-0130 D2, D4). */
class SeatCommandIntentTest {

    @Test
    void fighterIntentKeepsIndependentChoicesAndBrakeIgnoresHeldAxes() {
        SeatCommand.Stick stick = new SeatCommand.Stick(127, -127, 64, -32, 0, 127);
        HelmIntent coast = SeatService.intentOf(new SeatCommand.FlightStick(stick, true, false, false));
        assertTrue(coast.assists().angularDamping());
        assertFalse(coast.assists().linearDamping());
        assertTrue(coast.assists().weightSupport());
        assertFalse(coast.assists().hover());
        assertEquals(64 / 127.0, coast.translation().z(), 1e-9);
        HelmIntent drift = SeatService.intentOf(new SeatCommand.FlightStick(stick, false, true, false));
        assertFalse(drift.assists().angularDamping());
        assertTrue(drift.assists().linearDamping());
        HelmIntent brake = SeatService.intentOf(new SeatCommand.FlightStick(stick, false, false, true));
        assertTrue(brake.emergencyStop());
        assertTrue(brake.emergencyStopped().assists().weightSupport());
        assertFalse(brake.emergencyStopped().assists().hover());
    }

    @Test
    void theStickIsTheHelmIntentWithAnalogAxes() {
        HelmIntent intent = SeatService.intentOf(new SeatCommand.Stick(127, -127, 64, -32, 0, 127));

        assertEquals(1.0, intent.translation().x(), 1e-9);
        assertEquals(-1.0, intent.translation().y(), 1e-9);
        assertEquals(64 / 127.0, intent.translation().z(), 1e-9);
        assertEquals(-32 / 127.0, intent.rotation().x(), 1e-9);
        assertEquals(0.0, intent.rotation().y(), 1e-9);
        assertEquals(1.0, intent.rotation().z(), 1e-9);
        // The console's own maneuver shape: full throttle field, weight support armed, no e-stop, no targets.
        assertEquals(1.0, intent.throttle(), 1e-9);
        assertEquals(AssistFlags.HOVER, intent.assists());
        assertFalse(intent.emergencyStop());
        assertTrue(intent.headingTarget().isEmpty());
        assertTrue(intent.velocityTarget().isEmpty());
    }

    @Test
    void aCentredStickDemandsNothing() {
        HelmIntent intent = SeatService.intentOf(new SeatCommand.Stick(0, 0, 0, 0, 0, 0));

        assertEquals(0.0, intent.translation().x(), 0.0);
        assertEquals(0.0, intent.translation().y(), 0.0);
        assertEquals(0.0, intent.translation().z(), 0.0);
        assertEquals(0.0, intent.rotation().x(), 0.0);
        assertEquals(0.0, intent.rotation().y(), 0.0);
        assertEquals(0.0, intent.rotation().z(), 0.0);
    }

    @Test
    void aSeatIsAdmittedItsAllowanceInEachSecond() {
        SeatRateLimit limit = new SeatRateLimit(SeatService.COMMANDS_PER_SECOND);
        for (int request = 0; request < SeatService.COMMANDS_PER_SECOND; request++) {
            assertTrue(limit.admit(1_000 + request % 20), "request " + request);
        }
        assertFalse(limit.admit(1_019), "past the allowance inside the second");
        assertTrue(limit.admit(1_020), "a new second");
    }

    @Test
    void aClockSetBackOpensANewWindow() {
        SeatRateLimit limit = new SeatRateLimit(1);
        assertTrue(limit.admit(500));
        assertFalse(limit.admit(501));
        assertTrue(limit.admit(10), "not refused until the clock catches up");
    }

    @Test
    void releasesAreAnsweredAFewTimesASecond() {
        SeatRateLimit answers = new SeatRateLimit(SeatService.RELEASES_PER_SECOND);
        int answered = 0;
        for (int request = 0; request < 100; request++) {
            if (answers.admit(7)) {
                answered++;
            }
        }
        assertEquals(SeatService.RELEASES_PER_SECOND, answered);
    }
}
