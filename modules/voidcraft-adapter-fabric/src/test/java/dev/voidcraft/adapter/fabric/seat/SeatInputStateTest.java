package dev.voidcraft.adapter.fabric.seat;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.contract.seat.SeatCommand;
import dev.voidcraft.model.station.StationCommandKinds;
import org.junit.jupiter.api.Test;

/** The real state used by the chair ticker: bounded coalescing, lease fences and fighter deadman. */
class SeatInputStateTest {

    private static final SeatCommand.FlightStick FORWARD = new SeatCommand.FlightStick(
            new SeatCommand.Stick(0, 0, 127, 0, 0, 0), false, false, false);
    private static final SeatCommand.FlightStick SAFE = new SeatCommand.FlightStick(
            SeatCommand.Stick.CENTRED, true, true, false);

    @Test
    void onlyLatestInputInATickDrainsOnce() {
        SeatInputState input = new SeatInputState();
        input.offer(FORWARD, 100, 7);
        input.offer(SAFE, 100, 7);
        assertEquals(SAFE, input.poll(100, 7).orElseThrow());
        assertTrue(input.poll(100, 7).isEmpty());
    }

    @Test
    void heartbeatsRenewDeadlineAndExpirySubmitsOneNeutralSafeCommand() {
        SeatInputState input = new SeatInputState();
        input.offer(FORWARD, 100, 7);
        assertEquals(FORWARD, input.poll(100, 7).orElseThrow());
        assertTrue(input.poll(103, 7).isEmpty());
        input.offer(FORWARD, 104, 7);
        assertEquals(FORWARD, input.poll(104, 7).orElseThrow());
        assertTrue(input.poll(113, 7).isEmpty());
        assertEquals(SAFE, input.poll(114, 7).orElseThrow());
        assertTrue(input.poll(115, 7).isEmpty(), "safe state is submitted once through the station path");
    }

    @Test
    void undrainedInputAlsoExpiresRatherThanApplyingAnOldHeldStick() {
        SeatInputState input = new SeatInputState();
        input.offer(FORWARD, 100, 7);
        assertEquals(SAFE, input.poll(110, 7).orElseThrow());
    }

    @Test
    void releaseAndLeaseChangesDiscardBothPendingAndHeldState() {
        SeatInputState input = new SeatInputState();
        input.offer(FORWARD, 100, 7);
        input.clear();
        assertTrue(input.poll(100, 8).isEmpty(), "release followed by take cannot replay pending input");
        input.offer(FORWARD, 101, 8);
        assertTrue(input.poll(101, 9).isEmpty(), "a replacement lease fences an undrained command");
        assertTrue(input.poll(111, 9).isEmpty(), "the old deadman cannot affect the new lease");
        input.offer(FORWARD, 112, 0);
        assertTrue(input.poll(112, 9).isEmpty(), "a rider without a lease cannot queue held demand");
        input.offer(FORWARD, 113, 9);
        input.poll(113, 9).orElseThrow();
        assertTrue(input.poll(114, 0).isEmpty(), "loss of lease clears a drained held state too");
        assertTrue(input.poll(124, 10).isEmpty());
    }

    @Test
    void legacyStickKeepsItsPersistentCapitalSemantics() {
        SeatInputState input = new SeatInputState();
        SeatCommand.Stick legacy = new SeatCommand.Stick(0, 0, 127, 0, 0, 0);
        input.offer(legacy, 100, 7);
        assertEquals(legacy, input.poll(100, 7).orElseThrow());
        assertTrue(input.poll(110, 7).isEmpty(), "legacy input does not create a fighter deadman");
        input.offer(FORWARD, 111, 7);
        input.offer(legacy, 112, 7);
        assertEquals(legacy, input.poll(112, 7).orElseThrow());
        assertTrue(input.poll(122, 7).isEmpty());
    }

    @Test
    void clockRollbackSafelyClearsFighterDemand() {
        SeatInputState input = new SeatInputState();
        input.offer(FORWARD, 100, 7);
        input.poll(100, 7).orElseThrow();
        assertEquals(SAFE, input.poll(50, 7).orElseThrow());
    }

    @Test
    void neutralInputDisarmsDeadmanSoLaterAutopilotIsNotOverridden() {
        SeatInputState input = new SeatInputState();
        input.offer(FORWARD, 100, 7);
        input.poll(100, 7).orElseThrow();
        input.offer(SAFE, 101, 7);
        assertEquals(SAFE, input.poll(101, 7).orElseThrow());
        assertTrue(input.poll(111, 7).isEmpty());
        SeatCommand.FlightStick brake = new SeatCommand.FlightStick(SeatCommand.Stick.CENTRED, false, false, true);
        input.offer(brake, 112, 7);
        assertEquals(brake, input.poll(112, 7).orElseThrow());
        assertEquals(SAFE, input.poll(122, 7).orElseThrow(), "a held brake does need the heartbeat");
    }

    @Test
    void explicitNavOrManeuverCancelsHeldInputWithANeutralBeforeTheNewCommand() {
        SeatInputState input = new SeatInputState();
        input.offer(FORWARD, 100, 7);
        assertEquals(SAFE, input.cancel().orElseThrow());
        assertTrue(input.poll(100, 7).isEmpty());
        assertTrue(input.poll(110, 7).isEmpty());
        assertTrue(input.cancel().isEmpty());
    }

    @Test
    void takingAnAlreadyHeldLeaseDoesNotDisarmTheDeadman() {
        SeatInputState input = new SeatInputState();
        input.offer(FORWARD, 100, 7);
        assertEquals(FORWARD, input.poll(100, 7).orElseThrow());
        input.prepareTake(7);
        assertEquals(SAFE, input.poll(110, 7).orElseThrow(),
                "the station's no-op Take must not leave the last held intent running forever");
        input.offer(FORWARD, 111, 7);
        input.prepareTake(0);
        assertTrue(input.poll(111, 8).isEmpty(), "taking a new lease cannot replay the old pending input");
    }

    @Test
    void pendingNeutralCannotHidePreviouslyAppliedThrustFromNavCancellation() {
        SeatInputState input = new SeatInputState();
        input.offer(FORWARD, 100, 7);
        assertEquals(FORWARD, input.poll(100, 7).orElseThrow());
        input.offer(SAFE, 101, 7);
        assertEquals(SAFE, input.cancel().orElseThrow(),
                "if nav is refused before the neutral drains, the prior thrust still needs stopping");
        assertTrue(input.poll(101, 7).isEmpty());
        assertTrue(input.poll(111, 7).isEmpty());
    }

    @Test
    void pendingCapitalModeSwitchAlsoCannotHidePreviouslyAppliedFighterThrust() {
        SeatInputState input = new SeatInputState();
        input.offer(FORWARD, 100, 7);
        input.poll(100, 7).orElseThrow();
        input.offer(SeatCommand.Stick.CENTRED, 101, 7);
        assertEquals(SAFE, input.cancel().orElseThrow());
    }

    @Test
    void computerAutopilotCannotBeOverriddenByAnOldFighterDeadline() {
        SeatInputState input = new SeatInputState();
        input.offer(FORWARD, 100, 7);
        input.poll(100, 7).orElseThrow();
        assertEquals(SAFE, input.beforeComputerCommand(StationCommandKinds.NAV_SET_AUTOPILOT).orElseThrow());
        // The accepted autopilot follows that neutral; no later expiry may replace it on the same lease.
        assertTrue(input.poll(110, 7).isEmpty());
        assertTrue(input.poll(200, 7).isEmpty());
    }

    @Test
    void computerManeuverDiscardsAQueuedStickBeforeItCanDrain() {
        SeatInputState input = new SeatInputState();
        input.offer(FORWARD, 100, 7);
        assertEquals(SAFE, input.beforeComputerCommand(StationCommandKinds.HELM_SET_INTENT).orElseThrow());
        assertTrue(input.poll(100, 7).isEmpty());
        assertTrue(input.poll(110, 7).isEmpty());
    }

    @Test
    void computerThrottleDoesNotDiscardManualInputOrItsSafetyDeadline() {
        SeatInputState input = new SeatInputState();
        input.offer(FORWARD, 100, 7);
        assertTrue(input.beforeComputerCommand(StationCommandKinds.HELM_SET_THROTTLE).isEmpty());
        assertEquals(FORWARD, input.poll(100, 7).orElseThrow());
        assertEquals(SAFE, input.poll(110, 7).orElseThrow());
    }

}
