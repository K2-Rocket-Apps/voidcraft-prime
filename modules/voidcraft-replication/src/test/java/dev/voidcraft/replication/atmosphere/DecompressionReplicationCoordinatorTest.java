package dev.voidcraft.replication.atmosphere;

import static org.junit.jupiter.api.Assertions.assertEquals;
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

        @Override
        public boolean send(
                long observer,
                ShipKey ship,
                DecompressionShipProjection projection) {
            sent.add(new Sent(observer, ship, projection));
            return true;
        }

        @Override
        public boolean clear(long observer, ShipKey ship) {
            cleared.add(new Cleared(observer, ship));
            return true;
        }
    }
}
