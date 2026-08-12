package dev.voidcraft.domain.bridge;

import static dev.voidcraft.domain.bridge.PhysicsBridgeFixture.FIRST;
import static dev.voidcraft.domain.bridge.PhysicsBridgeFixture.actuator;
import static dev.voidcraft.domain.bridge.PhysicsBridgeFixture.nextIncarnationOf;
import static dev.voidcraft.domain.bridge.PhysicsBridgeFixture.result;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.ship.PhysicsDrainSummary;
import dev.voidcraft.model.fault.ShipApiContractViolation;
import dev.voidcraft.model.physics.PhysicsResultFrame;
import dev.voidcraft.model.ship.ShipHandle;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * The lifecycle fence, the staleness watchdog, and the epoch rejection that make a late frame from
 * a departed incarnation harmless — ADR-0002 Decision D3's quiesce protocol, executed.
 */
class ShipPhysicsBridgeTest {

    private static final int CAPACITY = 4;

    private final List<PhysicsResultFrame> drained = new ArrayList<>();

    private PhysicsDrainSummary drain(ShipPhysicsBridge bridge, ShipHandle ship) {
        return bridge.drainResults(ship, drained::add);
    }

    @Test
    @DisplayName("a published frame reaches the physics side of the same incarnation")
    void publishReachesThePhysicsSide() {
        ShipPhysicsBridge bridge = new ShipPhysicsBridge(FIRST, CAPACITY);
        bridge.publish(actuator(FIRST, 1L));

        ShipPhysicsBridge.Incarnation incarnation = bridge.incarnation();
        assertEquals(1L, incarnation.mailbox().read().orElseThrow().frameVersion());
        assertEquals(FIRST, incarnation.ship());
    }

    @Test
    @DisplayName("a result offered by the physics side is drained by the game side")
    void resultsCrossBackToTheGameThread() {
        ShipPhysicsBridge bridge = new ShipPhysicsBridge(FIRST, CAPACITY);
        bridge.acceptResult(bridge.incarnation(), result(FIRST, 1L, 500L), 1_000L);

        assertEquals(new PhysicsDrainSummary(1, 0), drain(bridge, FIRST));
        assertEquals(List.of(500L), drained.stream().map(PhysicsResultFrame::physTickIndex).toList());
    }

    @Test
    @DisplayName("the fence replaces the mailbox and the ring as one atomic transition")
    void fenceReplacesBothSidesAtOnce() {
        ShipPhysicsBridge bridge = new ShipPhysicsBridge(FIRST, CAPACITY);
        ShipPhysicsBridge.Incarnation before = bridge.incarnation();
        bridge.publish(actuator(FIRST, 1L));
        bridge.acceptResult(before, result(FIRST, 1L, 500L), 1_000L);

        ShipHandle second = nextIncarnationOf(FIRST);
        bridge.fence(second);
        ShipPhysicsBridge.Incarnation after = bridge.incarnation();

        assertNotSame(before, after, "the fence publishes a new incarnation rather than mutating one");
        assertNotSame(before.mailbox(), after.mailbox());
        assertNotSame(before.results(), after.results());
        assertTrue(after.mailbox().read().isEmpty(), "the command slot is cleared by the fence");
        assertEquals(PhysicsDrainSummary.EMPTY, drain(bridge, second),
                "the result ring is discarded by the fence");
    }

    @Test
    @DisplayName("a result written to a fenced incarnation never reaches the game thread")
    void lateResultFromAFencedIncarnationIsHarmless() {
        ShipPhysicsBridge bridge = new ShipPhysicsBridge(FIRST, CAPACITY);
        ShipPhysicsBridge.Incarnation stale = bridge.incarnation();

        ShipHandle second = nextIncarnationOf(FIRST);
        bridge.fence(second);

        // ADR-0002: "Voidcraft never attempts to join T-Phys." A listener still holding the old
        // incarnation keeps writing; epoch-based rejection is what makes that harmless.
        bridge.acceptResult(stale, result(FIRST, 9L, 900L), 2_000L);

        assertEquals(PhysicsDrainSummary.EMPTY, drain(bridge, second));
        assertEquals(List.of(), drained);
    }

    @Test
    @DisplayName("publishing for a superseded handle is dropped and counted, not thrown")
    void publishForASupersededHandleIsDroppedAndCounted() {
        ShipPhysicsBridge bridge = new ShipPhysicsBridge(FIRST, CAPACITY);
        ShipHandle second = nextIncarnationOf(FIRST);
        bridge.fence(second);

        // A P8 lifecycle transition can supersede a handle a solver captured in P5, so a P10
        // publisher holding the old one is routine rather than defective. The frame is destined for
        // an incarnation that has ended: dropping it is what the fence is for, and counting it is
        // what keeps the drop visible.
        bridge.publish(actuator(FIRST, 1L));

        assertEquals(1L, bridge.supersededPublishCount());
        assertTrue(bridge.incarnation().mailbox().read().isEmpty());
    }

    @Test
    @DisplayName("publishing for an epoch newer than the bridge's own is a missed fence")
    void publishForAnUnfencedFutureEpochIsADefect() {
        ShipPhysicsBridge bridge = new ShipPhysicsBridge(FIRST, CAPACITY);
        ShipHandle unfenced = nextIncarnationOf(FIRST);

        // The caller has observed a lifecycle transition the bridge has not been told about. That
        // is a defect in the wiring rather than a race: the fence is what the transition runs.
        assertThrows(ShipApiContractViolation.class, () -> bridge.publish(actuator(unfenced, 1L)));
    }

    @Test
    @DisplayName("draining with a superseded handle delivers nothing")
    void drainWithASupersededHandleDeliversNothing() {
        ShipPhysicsBridge bridge = new ShipPhysicsBridge(FIRST, CAPACITY);
        bridge.acceptResult(bridge.incarnation(), result(FIRST, 1L, 500L), 1_000L);

        ShipHandle second = nextIncarnationOf(FIRST);
        assertEquals(PhysicsDrainSummary.EMPTY, bridge.drainResults(second, drained::add));
    }

    @Test
    @DisplayName("a frame version restarts at one after a fence")
    void frameVersionsRestartAfterAFence() {
        ShipPhysicsBridge bridge = new ShipPhysicsBridge(FIRST, CAPACITY);
        bridge.publish(actuator(FIRST, 40L));

        ShipHandle second = nextIncarnationOf(FIRST);
        bridge.fence(second);
        bridge.publish(actuator(second, 1L));

        assertEquals(1L, bridge.incarnation().mailbox().read().orElseThrow().frameVersion(),
                "a retained watermark would reject every frame of the new incarnation forever");
    }

    @Test
    @DisplayName("a fenced incarnation gets a fresh physics tick counter, with no reset and no window")
    void eachIncarnationCountsItsOwnPhysicsTicks() {
        ShipPhysicsBridge bridge = new ShipPhysicsBridge(FIRST, CAPACITY);
        ShipPhysicsBridge.Incarnation before = bridge.incarnation();
        before.physTickIndex().incrementAndGet();
        before.physTickIndex().incrementAndGet();
        assertEquals(2L, before.physTickIndex().get());

        ShipHandle second = nextIncarnationOf(FIRST);
        bridge.fence(second);

        assertEquals(0L, bridge.incarnation().physTickIndex().get(),
                "a new incarnation has produced nothing, so its count is zero");

        // The window this closes: a physics thread holding the old incarnation, descheduled past
        // the fence, incrementing afterwards. With a counter owned by the ship and reset beside the
        // fence, that increment landed on the new incarnation and its "never reported on" guard
        // passed a frame early. Owned by the incarnation, it lands where it belongs.
        before.physTickIndex().incrementAndGet();
        assertEquals(0L, bridge.incarnation().physTickIndex().get(),
                "a stale incarnation's counter must not advance the current one's");
        assertEquals(3L, before.physTickIndex().get());
    }

    @Test
    @DisplayName("the backend generation advances when a physics listener attaches")
    void backendGenerationAdvancesOnAttach() {
        ShipPhysicsBridge bridge = new ShipPhysicsBridge(FIRST, CAPACITY);
        long first = bridge.backendGeneration();

        bridge.onBackendAttached();

        assertTrue(bridge.backendGeneration() > first,
                "a restarted listener must be detectable rather than silent");
    }

    @Test
    @DisplayName("the watchdog measures how long the physics side has been quiet")
    void watchdogMeasuresSilence() {
        ShipPhysicsBridge bridge = new ShipPhysicsBridge(FIRST, CAPACITY);
        bridge.acceptResult(bridge.incarnation(), result(FIRST, 1L, 500L), 1_000L);

        assertEquals(4_000L, bridge.nanosSinceLastResult(5_000L));
        assertFalse(bridge.physicsStalled(5_000L, 10_000L));
        assertTrue(bridge.physicsStalled(20_000L, 10_000L));
    }

    @Test
    @DisplayName("a bridge that has never seen a result is stalled from its own creation time")
    void watchdogStartsAtCreation() {
        ShipPhysicsBridge bridge = new ShipPhysicsBridge(FIRST, CAPACITY, 700L);

        assertEquals(300L, bridge.nanosSinceLastResult(1_000L),
                "silence is measured from creation, so a listener that never attached is visible");
        assertTrue(bridge.physicsStalled(1_000L, 100L));
    }

    @Test
    @DisplayName("the fence restarts the watchdog so a fenced ship is not reported as stalled")
    void fenceRestartsTheWatchdog() {
        ShipPhysicsBridge bridge = new ShipPhysicsBridge(FIRST, CAPACITY, 0L);
        ShipHandle second = nextIncarnationOf(FIRST);

        bridge.fence(second, 10_000L);

        assertEquals(0L, bridge.nanosSinceLastResult(10_000L));
    }
}
