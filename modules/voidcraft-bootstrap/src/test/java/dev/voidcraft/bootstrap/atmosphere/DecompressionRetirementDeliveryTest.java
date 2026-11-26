package dev.voidcraft.bootstrap.atmosphere;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.contract.atmosphere.DecompressionShipProjection;
import dev.voidcraft.contract.atmosphere.DecompressionWireBudget;
import dev.voidcraft.contract.component.ObserverRelation;
import dev.voidcraft.model.atmosphere.DecompressionDegradeReason;
import dev.voidcraft.model.atmosphere.DecompressionShipView;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.time.TickStamp;
import dev.voidcraft.replication.atmosphere.DecompressionReplicationCoordinator;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.Test;

/** Real delivery coordinator and hook cleanup with a transport that needs the last engine id. */
class DecompressionRetirementDeliveryTest {

    @Test
    void retiredShipKeepsItsRouteUntilARefusedOrThrowingEraseCanBeQueued() {
        for (boolean throwing : List.of(false, true)) {
            Fixture fixture = new Fixture();
            ShipKey ship = fixture.addShip(1L);
            fixture.publish(frame(ship, 11L), Set.of(ship));
            fixture.sink.refusedObservers.add(11L);
            fixture.sink.throwing = throwing;

            fixture.publish(Map.of(), Set.of());

            assertEquals(1, fixture.coordinator.retainedPairs());
            assertTrue(fixture.coordinator.retainedShips().contains(ship));
            assertTrue(fixture.engineIds.containsKey(ship), "the erase still needs its rendering id");
            assertTrue(fixture.sink.cleared.isEmpty());
            fixture.sink.refusedObservers.clear();

            fixture.publish(Map.of(), Set.of());

            assertEquals(List.of(new Cleared(11L, ship, 9_001L)), fixture.sink.cleared);
            assertFalse(fixture.coordinator.retainedShips().contains(ship));
            assertTrue(fixture.engineIds.isEmpty(), "release the id after the successful erase");
        }
    }

    @Test
    void oneObserversEraseCannotDiscardAnotherObserversRouteAndDisconnectReleasesIt() {
        for (boolean disconnectLastObserver : List.of(false, true)) {
            Fixture fixture = new Fixture();
            ShipKey ship = fixture.addShip(1L);
            fixture.publish(frame(ship, 11L, 12L), Set.of(ship));
            fixture.sink.refusedObservers.add(12L);

            fixture.publish(Map.of(), Set.of());

            assertEquals(List.of(new Cleared(11L, ship, 9_001L)), fixture.sink.cleared);
            assertEquals(1, fixture.coordinator.retainedPairs());
            assertTrue(fixture.engineIds.containsKey(ship));
            if (disconnectLastObserver) {
                fixture.coordinator.disconnect(12L);
            } else {
                fixture.sink.refusedObservers.clear();
            }

            fixture.publish(Map.of(), Set.of());

            assertEquals(disconnectLastObserver ? 1 : 2, fixture.sink.cleared.size());
            if (!disconnectLastObserver) {
                assertEquals(new Cleared(12L, ship, 9_001L), fixture.sink.cleared.get(1));
            }
            assertEquals(0, fixture.coordinator.retainedPairs());
            assertTrue(fixture.engineIds.isEmpty());
        }
    }

    @Test
    void observerByteBudgetDefersRetirementWithoutLosingTheLastRoute() {
        Fixture fixture = new Fixture();
        int clearsPerTick = DecompressionReplicationCoordinator.MAX_OBSERVER_BYTES
                / DecompressionWireBudget.CLEAR_BYTES;
        Map<ShipKey, List<DecompressionReplicationCoordinator.Observer>> frame = new LinkedHashMap<>();
        for (int index = 1; index <= clearsPerTick + 1; index++) {
            ShipKey ship = fixture.addShip(index);
            frame.putAll(frame(ship, 11L));
        }
        for (int tick = 0; tick < 10 && fixture.coordinator.retainedPairs() < frame.size(); tick++) {
            fixture.publish(frame, frame.keySet());
        }
        assertEquals(frame.size(), fixture.coordinator.retainedPairs(), "all states were first delivered");

        fixture.publish(Map.of(), Set.of());

        assertEquals(clearsPerTick, fixture.sink.cleared.size());
        assertEquals(1, fixture.coordinator.retainedPairs(), "the final erase exhausted this tick's budget");
        assertEquals(1, fixture.engineIds.size(), "only the deferred erase retains its route");

        fixture.publish(Map.of(), Set.of());

        assertEquals(frame.size(), fixture.sink.cleared.size());
        assertEquals(0, fixture.coordinator.retainedPairs());
        assertTrue(fixture.engineIds.isEmpty());
    }

    @Test
    void anActiveShipKeepsItsRouteEvenAfterItsFinalObserverDisconnects() {
        Fixture fixture = new Fixture();
        ShipKey ship = fixture.addShip(1L);
        fixture.publish(frame(ship, 11L), Set.of(ship));
        fixture.coordinator.disconnect(11L);

        fixture.publish(Map.of(), Set.of(ship));

        assertFalse(fixture.coordinator.retainedShips().contains(ship));
        assertTrue(fixture.engineIds.containsKey(ship));
        fixture.publish(Map.of(), Set.of());
        assertTrue(fixture.engineIds.isEmpty());
        assertTrue(fixture.sink.cleared.isEmpty(), "disconnected clients do not need an erase");
    }

    private static Map<ShipKey, List<DecompressionReplicationCoordinator.Observer>> frame(
            ShipKey ship, long... observers) {
        List<DecompressionReplicationCoordinator.Observer> entitled = new ArrayList<>();
        for (long observer : observers) {
            entitled.add(new DecompressionReplicationCoordinator.Observer(observer, ObserverRelation.OWNER, true));
        }
        return Map.of(ship, entitled);
    }

    private static DecompressionShipView view(ShipKey ship) {
        return new DecompressionShipView(ship, new TickStamp(1L), 1L, 1L,
                DecompressionDegradeReason.NONE, List.of(), List.of(), List.of(), List.of(),
                0, false, false, false);
    }

    private static final class Fixture {
        private final DecompressionReplicationCoordinator coordinator = new DecompressionReplicationCoordinator();
        private final Map<ShipKey, Long> engineIds = new LinkedHashMap<>();
        private final RoutedSink sink = new RoutedSink(engineIds);

        private ShipKey addShip(long id) {
            ShipKey ship = new ShipKey(id);
            engineIds.put(ship, 9_000L + id);
            return ship;
        }

        private void publish(
                Map<ShipKey, List<DecompressionReplicationCoordinator.Observer>> frame, Set<ShipKey> active) {
            coordinator.publish(ship -> Optional.of(view(ship)), frame, sink);
            DecompressionReplicationHook.pruneRetiredEngineIds(engineIds, active, coordinator);
        }
    }

    private record Cleared(long observer, ShipKey ship, long engineId) {
    }

    private static final class RoutedSink implements DecompressionReplicationCoordinator.Sink {
        private final Map<ShipKey, Long> engineIds;
        private final Set<Long> refusedObservers = new LinkedHashSet<>();
        private final List<Cleared> cleared = new ArrayList<>();
        private boolean throwing;

        private RoutedSink(Map<ShipKey, Long> engineIds) {
            this.engineIds = engineIds;
        }

        @Override
        public boolean send(long observer, ShipKey ship, DecompressionShipProjection projection) {
            return engineIds.containsKey(ship);
        }

        @Override
        public boolean clear(long observer, ShipKey ship) {
            Long engineId = engineIds.get(ship);
            if (engineId == null) {
                return false;
            }
            if (refusedObservers.contains(observer)) {
                if (throwing) {
                    throw new IllegalStateException("injected transient erase failure");
                }
                return false;
            }
            cleared.add(new Cleared(observer, ship, engineId));
            return true;
        }
    }
}
