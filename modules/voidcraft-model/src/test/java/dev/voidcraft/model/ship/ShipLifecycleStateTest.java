package dev.voidcraft.model.ship;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.fault.FaultCode;
import java.util.EnumSet;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * The lifecycle state machine is ADR-0002 Decision D4's, transcribed rather than reinvented.
 *
 * <p>These tests exist because the table is the kind of thing that gets edited by whoever is
 * adding a state and not re-checked against the record it came from.
 */
class ShipLifecycleStateTest {

    @Test
    @DisplayName("ADR-0002 D4 declares exactly eight states")
    void eightStates() {
        assertEquals(8, ShipLifecycleState.values().length);
        assertEquals(
                EnumSet.of(
                        ShipLifecycleState.UNTRACKED,
                        ShipLifecycleState.DISCOVERED,
                        ShipLifecycleState.ACTIVE,
                        ShipLifecycleState.QUIESCING,
                        ShipLifecycleState.SUSPENDED,
                        ShipLifecycleState.RECONCILING,
                        ShipLifecycleState.MISSING,
                        ShipLifecycleState.RETIRED),
                EnumSet.allOf(ShipLifecycleState.class));
    }

    @Test
    @DisplayName("only ACTIVE accepts commands, jobs, and physics frames")
    void onlyActiveIsOperational() {
        for (ShipLifecycleState state : ShipLifecycleState.values()) {
            boolean active = state == ShipLifecycleState.ACTIVE;
            assertEquals(active, state.acceptsCommands(), state + " commands");
            assertEquals(active, state.acceptsPhysicsFrames(), state + " physics frames");
        }
    }

    @Test
    @DisplayName("DISCOVERED schedules an index build and nothing else")
    void discoveredBuildsIndexesOnly() {
        assertSame(JobPolicy.INDEX_BUILD_ONLY, ShipLifecycleState.DISCOVERED.jobPolicy());
        assertSame(JobPolicy.SCHEDULED, ShipLifecycleState.ACTIVE.jobPolicy());
        assertSame(JobPolicy.CANCELLED, ShipLifecycleState.QUIESCING.jobPolicy());
        assertSame(JobPolicy.CANCELLED, ShipLifecycleState.RECONCILING.jobPolicy());
        assertSame(JobPolicy.NONE, ShipLifecycleState.SUSPENDED.jobPolicy());
        assertSame(JobPolicy.NONE, ShipLifecycleState.MISSING.jobPolicy());
        assertSame(JobPolicy.NONE, ShipLifecycleState.RETIRED.jobPolicy());
        assertSame(JobPolicy.NONE, ShipLifecycleState.UNTRACKED.jobPolicy());
    }

    @Test
    @DisplayName("a state that refuses commands names the reason ADR-0002 stage 5 publishes")
    void refusalReasons() {
        assertEquals(Optional.of(FaultCode.LIFECYCLE_BUSY), ShipLifecycleState.DISCOVERED.commandRefusal());
        assertEquals(Optional.of(FaultCode.LIFECYCLE_BUSY), ShipLifecycleState.RECONCILING.commandRefusal());
        assertEquals(Optional.of(FaultCode.SHIP_NOT_LOADED), ShipLifecycleState.SUSPENDED.commandRefusal());
        assertEquals(Optional.of(FaultCode.SHIP_NOT_LOADED), ShipLifecycleState.QUIESCING.commandRefusal());
        assertEquals(Optional.of(FaultCode.SHIP_UNKNOWN), ShipLifecycleState.UNTRACKED.commandRefusal());
    }

    @Test
    @DisplayName("a quarantined or tombstoned ship refuses with a code no caller will retry forever")
    void quarantineIsNotTransient() {
        assertEquals(Optional.of(FaultCode.SHIP_QUARANTINED), ShipLifecycleState.MISSING.commandRefusal());
        assertEquals(Optional.of(FaultCode.SHIP_QUARANTINED), ShipLifecycleState.RETIRED.commandRefusal());
        assertFalse(FaultCode.SHIP_QUARANTINED.faultClass().isRetryable());
        assertTrue(FaultCode.SHIP_NOT_LOADED.faultClass().isRetryable());
    }

    @Test
    @DisplayName("ACTIVE has no refusal reason, expressed as empty rather than as null")
    void activeHasNoRefusal() {
        assertEquals(Optional.empty(), ShipLifecycleState.ACTIVE.commandRefusal());
    }

    @Test
    @DisplayName("every state except ACTIVE names a refusal, so no call can be refused without a reason")
    void everyRefusingStateNamesItsReason() {
        for (ShipLifecycleState state : ShipLifecycleState.values()) {
            assertEquals(state != ShipLifecycleState.ACTIVE, state.commandRefusal().isPresent(), state.name());
        }
    }

    @Test
    @DisplayName("the transition table follows ADR-0002 D4 with ADR-0163's recovery-before-activation edge")
    void transitionTable() {
        assertTransitions(ShipLifecycleState.UNTRACKED, ShipLifecycleState.DISCOVERED);
        assertTransitions(ShipLifecycleState.DISCOVERED,
                ShipLifecycleState.ACTIVE, ShipLifecycleState.MISSING, ShipLifecycleState.QUIESCING,
                ShipLifecycleState.RECONCILING);
        assertTransitions(ShipLifecycleState.ACTIVE,
                ShipLifecycleState.QUIESCING, ShipLifecycleState.RECONCILING,
                ShipLifecycleState.MISSING, ShipLifecycleState.RETIRED);
        assertTransitions(ShipLifecycleState.QUIESCING,
                ShipLifecycleState.SUSPENDED, ShipLifecycleState.MISSING);
        assertTransitions(ShipLifecycleState.SUSPENDED,
                ShipLifecycleState.DISCOVERED, ShipLifecycleState.RECONCILING, ShipLifecycleState.RETIRED);
        assertTransitions(ShipLifecycleState.RECONCILING,
                ShipLifecycleState.ACTIVE, ShipLifecycleState.MISSING, ShipLifecycleState.RETIRED);
        assertTransitions(ShipLifecycleState.MISSING,
                ShipLifecycleState.DISCOVERED, ShipLifecycleState.RETIRED);
        assertTransitions(ShipLifecycleState.RETIRED);
    }

    @Test
    @DisplayName("no state may transition to itself, so an epoch bump always means something moved")
    void noSelfTransitions() {
        for (ShipLifecycleState state : ShipLifecycleState.values()) {
            assertFalse(state.canTransitionTo(state), state + " to itself");
        }
    }

    @Test
    @DisplayName("RETIRED is the only terminal state")
    void retiredIsTerminal() {
        for (ShipLifecycleState state : ShipLifecycleState.values()) {
            assertEquals(state == ShipLifecycleState.RETIRED, state.legalSuccessors().isEmpty(), state.name());
        }
    }

    @Test
    @DisplayName("every departure from ACTIVE runs the lifecycle fence, and nothing else does")
    void fenceOnDepartureFromActive() {
        for (ShipLifecycleState from : ShipLifecycleState.values()) {
            for (ShipLifecycleState to : from.legalSuccessors()) {
                assertEquals(from == ShipLifecycleState.ACTIVE,
                        ShipLifecycleState.requiresLifecycleFence(from, to),
                        from + " -> " + to);
            }
        }
    }

    @Test
    @DisplayName("a ship that is not ACTIVE never has its physics frames ingested")
    void physicsRejectedOutsideActive() {
        assertTrue(ShipLifecycleState.ACTIVE.acceptsPhysicsFrames());
        assertFalse(ShipLifecycleState.QUIESCING.acceptsPhysicsFrames());
        assertFalse(ShipLifecycleState.DISCOVERED.acceptsPhysicsFrames());
    }

    private static void assertTransitions(ShipLifecycleState from, ShipLifecycleState... expected) {
        Set<ShipLifecycleState> expectedSet = expected.length == 0
                ? EnumSet.noneOf(ShipLifecycleState.class)
                : EnumSet.copyOf(Set.of(expected));
        assertEquals(expectedSet, from.legalSuccessors(), from.name());
        for (ShipLifecycleState to : ShipLifecycleState.values()) {
            assertEquals(expectedSet.contains(to), from.canTransitionTo(to), from + " -> " + to);
        }
    }
}
