package dev.voidcraft.replication.tactical;

import static dev.voidcraft.replication.tactical.TacticalArmamentFixture.weaponState;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.contract.component.ObserverRelation;
import dev.voidcraft.contract.tactical.TacticalReadinessProjection;
import dev.voidcraft.model.bridge.BridgeReadoutCadence;
import dev.voidcraft.model.component.ComponentRecord;
import dev.voidcraft.model.power.PowerAllocationView;
import dev.voidcraft.model.power.ThermalAlarmLevel;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.station.StationId;
import dev.voidcraft.model.time.TickStamp;
import dev.voidcraft.model.weapon.WeaponExtension;
import dev.voidcraft.model.weapon.WeaponKind;
import dev.voidcraft.replication.bridge.BridgeReadoutCoordinator;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Issue #162: tactical readiness is delivered change-only, interval-gated, and only to a seat
 * holding {@code WEAPONS} — and taken back when that seat stops holding it.
 *
 * <p>Every assertion is on what the {@link TacticalReadinessCoordinator.Sink} was handed, the
 * transport boundary the Fabric sink sits behind, mirroring {@code BridgeReadoutCoordinatorTest}.
 */
class TacticalReadinessCoordinatorTest {

    private static final long TACTICAL = 201L;
    private static final long SECOND_TACTICAL = 202L;
    private static final long HELM = 203L;
    private static final int INTERVAL = BridgeReadoutCadence.MIN_PUBLISH_INTERVAL_TICKS;

    private final ShipKey ship = new ShipKey(7L);
    private TacticalArmamentFixture fixture;
    private TacticalReadinessCoordinator coordinator;
    private RecordingSink sink;
    private CountingAllocation allocation;
    private ComponentRecord mount;

    @BeforeEach
    void setUp() {
        fixture = new TacticalArmamentFixture();
        coordinator = new TacticalReadinessCoordinator();
        sink = new RecordingSink();
        allocation = new CountingAllocation();
        mount = fixture.weapon(ship, WeaponKind.BEAM, weaponState(1000, 0, 0, ThermalAlarmLevel.NOMINAL));
    }

    @Test
    @DisplayName("the first publish to a weapons seat delivers the current report")
    void firstPublishDelivers() {
        assertEquals(1, publish(100L, frame(tactical(TACTICAL))));

        assertEquals(1, sink.sends.size());
        Send sent = sink.sends.get(0);
        assertEquals(TACTICAL, sent.observerId());
        assertEquals(ship, sent.ship());
        assertEquals(project(), sent.report());
        assertEquals(1, coordinator.retainedPairs());
    }

    @Test
    @DisplayName("an unchanged hull sends nothing, inside the interval or past it")
    void unchangedStateSendsNothing() {
        publish(100L, frame(tactical(TACTICAL)));

        assertEquals(0, publish(101L, frame(tactical(TACTICAL))));
        assertEquals(0, publish(100L + INTERVAL, frame(tactical(TACTICAL))));
        assertEquals(0, publish(100L + 10L * INTERVAL, frame(tactical(TACTICAL))));
        assertEquals(1, sink.sends.size());
        assertTrue(sink.clears.isEmpty());
    }

    @Test
    @DisplayName("a change inside the interval waits for it; after the interval it is sent")
    void changeIsSentAfterTheInterval() {
        publish(100L, frame(tactical(TACTICAL)));
        TacticalReadinessProjection before = sink.sends.get(0).report();
        startCooldown();

        assertEquals(0, publish(101L, frame(tactical(TACTICAL))), "the interval gate runs first");
        assertEquals(1, publish(100L + INTERVAL, frame(tactical(TACTICAL))));

        assertEquals(2, sink.sends.size());
        TacticalReadinessProjection after = sink.sends.get(1).report();
        assertNotEquals(before, after);
        assertEquals(project(), after);
    }

    @Test
    @DisplayName("a seat without WEAPONS receives nothing, and its hull is never even projected")
    void seatWithoutWeaponsReceivesNothing() {
        assertEquals(0, publish(100L, frame(unentitled(HELM))));
        assertEquals(0, publish(100L + INTERVAL, frame(unentitled(HELM))));

        assertTrue(sink.sends.isEmpty());
        assertTrue(sink.clears.isEmpty(), "nothing was delivered, so there is nothing to clear");
        assertEquals(0, allocation.calls, "the hull's power allocation must not be read for this seat");
        assertEquals(0, coordinator.trackedPairs());
        assertEquals(0, coordinator.retainedPairs());
    }

    @Test
    @DisplayName("standing up from Tactical clears the report the seat was holding")
    void losingEntitlementClears() {
        publish(100L, frame(tactical(TACTICAL)));

        assertEquals(0, publish(101L, frame(unentitled(TACTICAL))));

        assertEquals(List.of(new Clear(TACTICAL, ship)), sink.clears);
        assertEquals(0, coordinator.retainedPairs());
        assertEquals(0, coordinator.trackedPairs());
    }

    @Test
    @DisplayName("an observer dropped from the frame altogether is cleared too")
    void observerMissingFromFrameIsCleared() {
        publish(100L, frame(tactical(TACTICAL)));

        publish(101L, Map.of());

        assertEquals(List.of(new Clear(TACTICAL, ship)), sink.clears);
        assertEquals(0, coordinator.retainedPairs());
    }

    @Test
    @DisplayName("a refused clear is retried on the next frame rather than forgotten")
    void refusedClearIsRetried() {
        publish(100L, frame(tactical(TACTICAL)));
        sink.accepting = false;

        publish(101L, Map.of());
        assertEquals(1, coordinator.retainedPairs(), "the client still holds a report");

        sink.accepting = true;
        publish(102L, Map.of());
        assertEquals(List.of(new Clear(TACTICAL, ship), new Clear(TACTICAL, ship)), sink.clears);
        assertEquals(0, coordinator.retainedPairs());
    }

    @Test
    @DisplayName("a reconnected observer receives the current report at once, inside the interval")
    void disconnectThenRepublishResends() {
        publish(100L, frame(tactical(TACTICAL)));

        coordinator.disconnect(TACTICAL);
        assertEquals(0, coordinator.retainedPairs());
        assertEquals(1, publish(101L, frame(tactical(TACTICAL))));

        assertEquals(2, sink.sends.size());
        assertEquals(sink.sends.get(0).report(), sink.sends.get(1).report());
        assertTrue(sink.clears.isEmpty(), "a disconnect is forgotten, never cleared over a dead channel");
    }

    @Test
    @DisplayName("one hull is projected once per tick however many weapons seats read it")
    void oneProjectionPerShipSharedAcrossObservers() {
        assertEquals(2, publish(100L, frame(tactical(TACTICAL), tactical(SECOND_TACTICAL), unentitled(HELM))));

        assertEquals(1, allocation.calls);
        assertEquals(2, sink.sends.size());
        assertSame(sink.sends.get(0).report(), sink.sends.get(1).report());
        assertEquals(List.of(TACTICAL, SECOND_TACTICAL),
                sink.sends.stream().map(Send::observerId).toList());
    }

    @Test
    @DisplayName("a send the channel refused is retried at the next interval, not dropped")
    void refusedSendIsRetriedNextInterval() {
        sink.accepting = false;
        assertEquals(0, publish(100L, frame(tactical(TACTICAL))));
        assertEquals(0, coordinator.retainedPairs());

        sink.accepting = true;
        assertEquals(0, publish(101L, frame(tactical(TACTICAL))), "the interval still gates the retry");
        assertEquals(1, publish(100L + INTERVAL, frame(tactical(TACTICAL))));

        assertEquals(2, sink.sends.size());
        assertEquals(sink.sends.get(0).report(), sink.sends.get(1).report());
        assertEquals(1, coordinator.retainedPairs());
    }

    @Test
    @DisplayName("an observer just sent a Science report is held back one tick, never cleared or starved")
    void deferredObserverIsHeldOneTick() {
        assertEquals(0, coordinator.publish(fixture.components, allocation, frame(tactical(TACTICAL)),
                new TickStamp(100L), sink, id -> id == TACTICAL), "held back on its Science tick");
        assertTrue(sink.sends.isEmpty());
        assertTrue(sink.clears.isEmpty(), "held back is not unentitled");
        assertEquals(1, publish(101L, frame(tactical(TACTICAL))), "and delivered on the very next tick");

        startCooldown();
        assertEquals(0, coordinator.publish(fixture.components, allocation, frame(tactical(TACTICAL)),
                new TickStamp(101L + INTERVAL), sink, id -> id == TACTICAL));
        assertEquals(1, publish(102L + INTERVAL, frame(tactical(TACTICAL))), "a change is only a tick late");
        assertTrue(sink.clears.isEmpty());
    }

    @Test
    @DisplayName("each seat is told what bears on its own target; seats sharing a target share one projection")
    void eachSeatIsToldWhatBearsOnItsOwnTarget() {
        long third = 204L;
        ModelPoint portBeam = new ModelPoint(600.5, 0.5, 0.5);
        java.util.Map<Long, ModelPoint> designated = new java.util.HashMap<>();
        designated.put(TACTICAL, portBeam);
        designated.put(third, portBeam);
        TacticalReadinessCoordinator.SeatTargets targets =
                (hull, observer) -> Optional.ofNullable(designated.get(observer.id()));

        assertEquals(3, coordinator.publish(fixture.components, allocation,
                frame(tactical(TACTICAL), tactical(SECOND_TACTICAL), tactical(third)), new TickStamp(100L), sink,
                id -> false, targets));

        TacticalReadinessProjection aimed = sink.sends.get(0).report();
        TacticalReadinessProjection blind = sink.sends.get(1).report();
        assertTrue(aimed.targetKnown());
        assertTrue(aimed.weapons().get(0).bearing(), "the port-facing mount bears on the port beam");
        assertFalse(blind.targetKnown(), "another seat's designation is not this seat's");
        assertFalse(blind.weapons().get(0).bearing());
        assertEquals(project(), blind);
        assertEquals(aimed, sink.sends.get(2).report());
        assertEquals(2, allocation.calls, "one projection per distinct target, not one per seat");

        // The aimed seat's target swings behind the mount: after the interval its report changes;
        // the blind seat's does not, so it is not sent again.
        designated.put(TACTICAL, new ModelPoint(-600.5, 0.5, 0.5));
        assertEquals(1, coordinator.publish(fixture.components, allocation,
                frame(tactical(TACTICAL), tactical(SECOND_TACTICAL)), new TickStamp(100L + INTERVAL), sink,
                id -> false, targets));
        Send moved = sink.sends.get(3);
        assertEquals(TACTICAL, moved.observerId());
        assertTrue(moved.report().targetKnown());
        assertFalse(moved.report().weapons().get(0).bearing());
    }

    private void startCooldown() {
        WeaponExtension extension = (WeaponExtension) fixture.components
                .get(mount.key(), ship).orElseThrow().extension().orElseThrow();
        fixture.replaceExtension(mount, extension.withState(
                weaponState(750, 40, 20, ThermalAlarmLevel.NOMINAL)));
    }

    private int publish(long tick, Map<ShipKey, List<BridgeReadoutCoordinator.Observer>> frame) {
        return coordinator.publish(fixture.components, allocation, frame, new TickStamp(tick), sink);
    }

    private TacticalReadinessProjection project() {
        return new TacticalReadinessProjector()
                .project(fixture.components, Optional.empty(), ship, true).orElseThrow();
    }

    private Map<ShipKey, List<BridgeReadoutCoordinator.Observer>> frame(
            BridgeReadoutCoordinator.Observer... observers) {
        return Map.of(ship, List.of(observers));
    }

    private static BridgeReadoutCoordinator.Observer tactical(long id) {
        return observer(id, true);
    }

    private static BridgeReadoutCoordinator.Observer unentitled(long id) {
        return observer(id, false);
    }

    private static BridgeReadoutCoordinator.Observer observer(long id, boolean weaponsPermitted) {
        return new BridgeReadoutCoordinator.Observer(
                id, new StationId(id), ObserverRelation.OWNER,
                !weaponsPermitted, false, false, true, weaponsPermitted, false, false);
    }

    /** Counts how often a hull's power allocation is asked for: each ask is one projection. */
    private static final class CountingAllocation implements Function<ShipKey, Optional<PowerAllocationView>> {

        private int calls;

        @Override
        public Optional<PowerAllocationView> apply(ShipKey ship) {
            calls++;
            return Optional.empty();
        }
    }

    private record Send(long observerId, ShipKey ship, TacticalReadinessProjection report) {
    }

    private record Clear(long observerId, ShipKey ship) {
    }

    private static final class RecordingSink implements TacticalReadinessCoordinator.Sink {

        private final List<Send> sends = new ArrayList<>();
        private final List<Clear> clears = new ArrayList<>();
        private boolean accepting = true;

        @Override
        public boolean send(long observerId, ShipKey ship, TacticalReadinessProjection report) {
            sends.add(new Send(observerId, ship, report));
            return accepting;
        }

        @Override
        public boolean clear(long observerId, ShipKey ship) {
            clears.add(new Clear(observerId, ship));
            return accepting;
        }
    }
}
