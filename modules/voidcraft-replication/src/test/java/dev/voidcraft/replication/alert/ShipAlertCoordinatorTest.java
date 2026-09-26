package dev.voidcraft.replication.alert;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.contract.alert.ShipAlertEntry;
import dev.voidcraft.contract.alert.ShipAlertProjection;
import dev.voidcraft.domain.alert.ShipAlertSystem;
import dev.voidcraft.model.alert.ShipAlertKind;
import dev.voidcraft.model.alert.ShipAlertSubject;
import dev.voidcraft.model.bridge.AlertLevel;
import dev.voidcraft.model.bridge.BridgeReadoutCadence;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.shield.ShieldRegion;
import dev.voidcraft.model.station.CommandDomain;
import dev.voidcraft.model.time.TickStamp;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** Issue #161: change-only, interval-gated, scope-aware delivery of alert projections. */
class ShipAlertCoordinatorTest {

    private static final ShipKey SHIP = new ShipKey(3L);
    private static final ShipAlertProjector.Observer TACTICAL =
            new ShipAlertProjector.Observer(11L, true, Set.of(CommandDomain.SHIELDS, CommandDomain.WEAPONS));
    private static final ShipAlertProjector.Observer ABOARD = new ShipAlertProjector.Observer(11L, false, Set.of());

    private final ShipAlertSystem alerts = new ShipAlertSystem();
    private final ShipAlertCoordinator coordinator = new ShipAlertCoordinator();
    private final RecordingSink sink = new RecordingSink();

    @Test
    @DisplayName("a burst of hits costs at most one delivery per interval, carrying the aggregated count")
    void burstsAreAggregatedBeforeTheWire() {
        for (long tick = 1; tick <= 20; tick++) {
            for (int hit = 0; hit < 3; hit++) {
                alerts.raise(SHIP, ShipAlertKind.SHIELDS_HIT,
                        Optional.of(ShipAlertSubject.region(ShieldRegion.FORWARD)), AlertLevel.CAUTION,
                        new TickStamp(tick));
            }
            publish(tick, TACTICAL);
        }

        assertTrue(sink.sent.size() <= 20 / BridgeReadoutCadence.MIN_PUBLISH_INTERVAL_TICKS + 1,
                "sixty hits in a second, " + sink.sent.size() + " deliveries");
        ShipAlertProjection last = sink.sent.get(sink.sent.size() - 1);
        assertEquals(1, last.entries().size(), "never sixty alerts on the wire");
        assertTrue(last.entries().get(0).count() >= 51);
    }

    @Test
    @DisplayName("nothing changed, nothing sent; the countdown alone is not a packet")
    void unchangedIsSilent() {
        alerts.raise(SHIP, ShipAlertKind.TORPEDO_INCOMING, Optional.empty(), AlertLevel.CRITICAL, new TickStamp(1));
        publish(1, TACTICAL);
        int after = sink.sent.size();
        for (long tick = 2; tick < ShipAlertKind.TORPEDO_INCOMING.lifetimeTicks(); tick++) {
            publish(tick, TACTICAL);
        }
        assertEquals(1, after);
        assertEquals(1, sink.sent.size(), "a falling remaining lifetime was re-sent");

        publish(1 + ShipAlertKind.TORPEDO_INCOMING.lifetimeTicks() + 4, TACTICAL);
        assertEquals(2, sink.sent.size(), "expiry is a change and is delivered");
        assertTrue(sink.sent.get(1).entries().isEmpty());
    }

    @Test
    @DisplayName("an alert re-armed with the count it already had is re-sent, so the client does not drop it")
    void rearmedAlertIsResentEvenAtTheSameCount() {
        int lifetime = ShipAlertKind.SHIELDS_HIT.lifetimeTicks();
        alerts.raise(SHIP, ShipAlertKind.SHIELDS_HIT, Optional.of(ShipAlertSubject.region(ShieldRegion.PORT)),
                AlertLevel.CAUTION, new TickStamp(1));
        publish(1, TACTICAL);
        // A weapon on a fixed cooldown equal to the alert's lifetime: the next hit lands on the very
        // tick the first expires, so the count restarts at one — the value already delivered.
        long second = 1 + lifetime;
        alerts.raise(SHIP, ShipAlertKind.SHIELDS_HIT, Optional.of(ShipAlertSubject.region(ShieldRegion.PORT)),
                AlertLevel.CAUTION, new TickStamp(second));
        for (long tick = 2; tick <= second + 8; tick++) {
            publish(tick, TACTICAL);
        }

        ShipAlertProjection last = sink.sent.get(sink.sent.size() - 1);
        assertEquals(1, last.entries().size());
        assertEquals(1, last.entries().get(0).count());
        long deliveredAt = sink.sentAt.get(sink.sent.size() - 1);
        assertEquals(second + lifetime, deliveredAt + last.entries().get(0).remainingTicks(),
                "the client now holds the re-armed expiry, not the old one");
    }

    @Test
    @DisplayName("a saturated count that stops moving still re-arms the client's expiry")
    void saturatedCountStillRearms() {
        for (int hit = 0; hit < ShipAlertEntry.MAX_COUNT; hit++) {
            alerts.raise(SHIP, ShipAlertKind.POINT_DEFENSE_ENGAGING, Optional.empty(), AlertLevel.CAUTION,
                    new TickStamp(1));
        }
        publish(1, TACTICAL);
        alerts.raise(SHIP, ShipAlertKind.POINT_DEFENSE_ENGAGING, Optional.empty(), AlertLevel.CAUTION,
                new TickStamp(20));
        for (long tick = 2; tick <= 24; tick++) {
            publish(tick, TACTICAL);
        }
        assertEquals(2, sink.sent.size());
        assertEquals(ShipAlertEntry.MAX_COUNT, sink.sent.get(1).entries().get(0).count());
    }

    @Test
    @DisplayName("sitting down or standing up skips the interval, so no seat keeps another scope's detail")
    void scopeChangeIsImmediate() {
        alerts.raise(SHIP, ShipAlertKind.SHIELDS_HIT, Optional.of(ShipAlertSubject.region(ShieldRegion.AFT)),
                AlertLevel.CAUTION, new TickStamp(1));
        publish(1, TACTICAL);
        publish(2, ABOARD);

        assertEquals(2, sink.sent.size());
        assertEquals(ShipAlertProjection.Scope.HUD, sink.sent.get(1).scope());
        assertTrue(sink.sent.get(1).entries().get(0).subject().isEmpty(),
                "one tick after standing up the region is gone");
    }

    @Test
    @DisplayName("losing entitlement clears the client; reconnecting re-delivers the current picture")
    void entitlementLossClearsAndReconnectRedelivers() {
        alerts.raise(SHIP, ShipAlertKind.HULL_BREACH, Optional.empty(), AlertLevel.CRITICAL, new TickStamp(1));
        publish(1, TACTICAL);
        coordinator.publish(ship -> alerts.view(ship, new TickStamp(2)), Map.of(), 2L, sink);
        assertEquals(1, sink.cleared);
        assertEquals(0, coordinator.retainedPairs());
        assertEquals(0, coordinator.trackedPairs());

        publish(3, TACTICAL);
        coordinator.disconnect(TACTICAL.id());
        publish(4, TACTICAL);
        assertEquals(3, sink.sent.size());
        assertTrue(sink.sent.get(2).stateVersion() == 1L, "a reconnect starts a fresh version");
    }

    @Test
    @DisplayName("a refused delivery is retried at the next interval, not every tick")
    void refusedDeliveryIsRetriedOnCadence() {
        alerts.raise(SHIP, ShipAlertKind.HULL_BREACH, Optional.empty(), AlertLevel.CRITICAL, new TickStamp(1));
        sink.accept = false;
        for (long tick = 1; tick <= 8; tick++) {
            publish(tick, TACTICAL);
        }
        assertEquals(2, sink.attempts, "ticks 1 and 5");
    }

    private void publish(long tick, ShipAlertProjector.Observer observer) {
        sink.now = tick;
        coordinator.publish(ship -> alerts.view(ship, new TickStamp(tick)), Map.of(SHIP, List.of(observer)), tick,
                sink);
    }

    private static final class RecordingSink implements ShipAlertCoordinator.Sink {

        private final List<ShipAlertProjection> sent = new ArrayList<>();
        private final List<Long> sentAt = new ArrayList<>();
        private long now;
        private int cleared;
        private int attempts;
        private boolean accept = true;

        @Override
        public boolean send(long observerId, ShipKey ship, ShipAlertProjection projection) {
            attempts++;
            if (accept) {
                sent.add(projection);
                sentAt.add(now);
            }
            return accept;
        }

        @Override
        public boolean clear(long observerId, ShipKey ship) {
            cleared++;
            return true;
        }
    }
}
