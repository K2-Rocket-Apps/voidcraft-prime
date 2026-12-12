package dev.voidcraft.replication.atmosphere;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.contract.atmosphere.DecompressionShipProjection;
import dev.voidcraft.contract.component.ObserverRelation;
import dev.voidcraft.domain.atmosphere.DecompressionViewSource;
import dev.voidcraft.model.atmosphere.DecompressionDegradeReason;
import dev.voidcraft.model.atmosphere.DecompressionShipView;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.time.TickStamp;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Test;

class DecompressionReplicationCoordinatorTest {

    private static final ShipKey SHIP = new ShipKey(30L);
    private final MutableSource source = new MutableSource(view(7L));
    private final DecompressionReplicationCoordinator coordinator =
            new DecompressionReplicationCoordinator();
    private final RecordingSink sink = new RecordingSink();

    @Test
    void twoClientsReceiveTheSameEncodedContractAndUnchangedStateIsSilent() {
        coordinator.publish(source, entitled(1L, 2L), sink);

        assertEquals(2, sink.sent.size());
        assertEquals(sink.sent.get(0).projection(), sink.sent.get(1).projection());
        assertEquals(2, coordinator.retainedPairs());

        coordinator.publish(source, entitled(1L, 2L), sink);
        assertEquals(2, sink.sent.size(), "the reliable stream already queued this version");
    }

    @Test
    void roleLossClearsStateAndRegainingOrReconnectResendsCurrentVersion() {
        coordinator.publish(source, entitled(1L), sink);
        coordinator.publish(source, Map.of(), sink);
        assertEquals(List.of(new Cleared(1L, SHIP)), sink.cleared);

        coordinator.publish(source, entitled(1L), sink);
        assertEquals(2, sink.sent.size());

        coordinator.disconnect(1L);
        coordinator.publish(source, entitled(1L), sink);
        assertEquals(3, sink.sent.size());
    }

    @Test
    void unavailableEnemyNeverCreatesTrafficOrRetainedVersion() {
        Map<ShipKey, List<DecompressionReplicationCoordinator.Observer>> frame = Map.of(
                SHIP,
                List.of(new DecompressionReplicationCoordinator.Observer(
                        3L, ObserverRelation.UNAUTHORIZED, true)));

        coordinator.publish(source, frame, sink);

        assertTrue(sink.sent.isEmpty());
        assertTrue(sink.cleared.isEmpty());
        assertEquals(0, coordinator.retainedPairs());
    }

    @Test
    void changedContentGetsAMonotonicTransportVersionEvenWhenSourceVersionRegresses() {
        coordinator.publish(source, entitled(1L), sink);
        source.views.put(SHIP, view(1L, DecompressionDegradeReason.TOPOLOGY_DIRTY));

        coordinator.publish(source, entitled(1L), sink);

        assertEquals(2, sink.sent.size());
        assertEquals(1L, sink.sent.get(0).projection().stateVersion());
        assertEquals(2L, sink.sent.get(1).projection().stateVersion());
    }

    @Test
    void refusedAndThrowingRoleLossClearsAreRetriedUntilActuallyQueued() {
        for (boolean throwsFailure : List.of(false, true)) {
            DecompressionReplicationCoordinator delivery = new DecompressionReplicationCoordinator();
            RecordingSink target = new RecordingSink();
            delivery.publish(source, entitled(1L), target);
            target.clearFailure = true;
            target.throwsFailure = throwsFailure;
            assertDoesNotThrow(() -> delivery.publish(source, Map.of(), target));
            assertEquals(1, delivery.retainedPairs(), "a failed erase is not acknowledged");
            assertTrue(target.cleared.isEmpty());
            target.clearFailure = false;
            delivery.publish(source, Map.of(), target);
            assertEquals(List.of(new Cleared(1L, SHIP)), target.cleared);
            assertEquals(0, delivery.retainedPairs());
            delivery.publish(source, Map.of(), target);
            assertEquals(1, target.cleared.size(), "a successful erase is not sent repeatedly");
        }
    }

    @Test
    void disconnectWhileAnUpdateIsPendingStartsANewConnectionFromItsLatestSnapshot() {
        coordinator.publish(source, entitled(1L), sink);
        source.views.put(SHIP, view(8L, DecompressionDegradeReason.TOPOLOGY_DIRTY));
        sink.sendFailure = true;
        coordinator.publish(source, entitled(1L), sink);
        assertEquals(1, sink.sent.size());
        coordinator.disconnect(1L);
        assertEquals(0, coordinator.retainedPairs());
        source.views.put(SHIP, view(9L));
        sink.sendFailure = false;
        coordinator.publish(source, entitled(1L), sink);
        assertEquals(2, sink.sent.size());
        assertEquals(1L, sink.sent.get(1).projection().stateVersion());
        assertEquals("", sink.sent.get(1).projection().degradeReason(), "stale pending state must not leak");
    }

    private static Map<ShipKey, List<DecompressionReplicationCoordinator.Observer>> entitled(
            long... ids) {
        List<DecompressionReplicationCoordinator.Observer> observers = new ArrayList<>();
        for (long id : ids) {
            observers.add(new DecompressionReplicationCoordinator.Observer(
                    id, ObserverRelation.OWNER, true));
        }
        return Map.of(SHIP, observers);
    }

    private static DecompressionShipView view(long stateVersion) {
        return view(stateVersion, DecompressionDegradeReason.NONE);
    }

    private static DecompressionShipView view(
            long stateVersion, DecompressionDegradeReason degrade) {
        return new DecompressionShipView(
                SHIP,
                new TickStamp(stateVersion),
                2L,
                stateVersion,
                degrade,
                List.of(),
                List.of(),
                List.of(),
                List.of(),
                0,
                false,
                false,
                false);
    }

    private record Sent(
            long observer, ShipKey ship, DecompressionShipProjection projection) {
    }

    private record Cleared(long observer, ShipKey ship) {
    }

    private static final class MutableSource implements DecompressionViewSource {
        private final Map<ShipKey, DecompressionShipView> views = new LinkedHashMap<>();

        private MutableSource(DecompressionShipView view) {
            views.put(view.ship(), view);
        }

        @Override
        public Optional<DecompressionShipView> last(ShipKey ship) {
            return Optional.ofNullable(views.get(ship));
        }
    }

    private static final class RecordingSink
            implements DecompressionReplicationCoordinator.Sink {
        private final List<Sent> sent = new ArrayList<>();
        private final List<Cleared> cleared = new ArrayList<>();
        private boolean sendFailure;
        private boolean clearFailure;
        private boolean throwsFailure;

        @Override
        public boolean send(
                long observer,
                ShipKey ship,
                DecompressionShipProjection projection) {
            if (sendFailure) {
                return false;
            }
            sent.add(new Sent(observer, ship, projection));
            return true;
        }

        @Override
        public boolean clear(long observer, ShipKey ship) {
            if (clearFailure) {
                if (throwsFailure) {
                    throw new IllegalStateException("injected clear failure");
                }
                return false;
            }
            cleared.add(new Cleared(observer, ship));
            return true;
        }
    }
}
