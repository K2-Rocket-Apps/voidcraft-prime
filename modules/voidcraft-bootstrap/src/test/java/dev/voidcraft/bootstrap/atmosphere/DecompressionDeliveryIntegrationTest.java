package dev.voidcraft.bootstrap.atmosphere;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.adapter.fabric.atmosphere.DecompressionStatePacket;
import dev.voidcraft.contract.atmosphere.DecompressionShipProjection;
import dev.voidcraft.contract.atmosphere.DecompressionWireBudget;
import dev.voidcraft.contract.component.ObserverRelation;
import dev.voidcraft.model.atmosphere.BulkheadOutcome;
import dev.voidcraft.model.atmosphere.BulkheadStatus;
import dev.voidcraft.model.atmosphere.CompartmentId;
import dev.voidcraft.model.atmosphere.ConnectionId;
import dev.voidcraft.model.atmosphere.ConnectionKind;
import dev.voidcraft.model.atmosphere.DamageControlTask;
import dev.voidcraft.model.atmosphere.DamageControlTaskAccessibility;
import dev.voidcraft.model.atmosphere.DamageControlTaskContext;
import dev.voidcraft.model.atmosphere.DamageControlTaskKind;
import dev.voidcraft.model.atmosphere.DecompressionDegradeReason;
import dev.voidcraft.model.atmosphere.DecompressionShipView;
import dev.voidcraft.model.atmosphere.DecompressionSource;
import dev.voidcraft.model.atmosphere.DoorControlMode;
import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.time.TickStamp;
import dev.voidcraft.replication.atmosphere.DecompressionReplicationCoordinator;
import io.netty.buffer.Unpooled;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import net.minecraft.network.FriendlyByteBuf;
import org.junit.jupiter.api.Test;

/** Actual production projector/coordinator/codec boundary; this is not a live Minecraft client. */
class DecompressionDeliveryIntegrationTest {

    private final DecompressionReplicationCoordinator coordinator =
            new DecompressionReplicationCoordinator();
    private final Map<ShipKey, DecompressionShipView> views = new LinkedHashMap<>();
    private final WireSink sink = new WireSink();

    @Test
    void largeDamagedShipDeliversIdenticalBoundedStateToTwoClientsAndClearsOnRoleLoss() {
        ShipKey ship = addShip(1L);
        Map<ShipKey, List<DecompressionReplicationCoordinator.Observer>> frame = frame(ship, 11L, 12L);
        publish(frame);

        assertEquals(2, sink.deliveries.size());
        assertArrayEquals(sink.deliveries.get(0).bytes(), sink.deliveries.get(1).bytes());
        DecompressionShipProjection projection = sink.deliveries.get(0).payload().projection().orElseThrow();
        assertEquals(32, projection.sources().size());
        assertEquals(64, projection.bulkheads().size());
        assertTrue(projection.tasks().size() < 64, "rich production tasks exceed the old count-only cap");
        assertEquals(80, projection.omittedTaskCount() + projection.tasks().size());
        assertEquals(80, views.get(ship).tasks().size(), "all authoritative repair tasks remain available");
        assertEquals("bulkhead", projection.tasks().get(0).affectedSystems().get(0));
        assertEquals("voidcraft:cutting_tool", projection.tasks().get(0).equipment().get(0));

        publish(frame);
        assertTrue(sink.deliveries.isEmpty(), "unchanged bounded content is not sent every tick");
        publish(Map.of());
        assertEquals(2, sink.deliveries.size());
        assertTrue(sink.deliveries.stream().allMatch(delivery -> delivery.payload().projection().isEmpty()));
        assertEquals(0, coordinator.retainedPairs());
        publish(frame);
        assertEquals(2, sink.deliveries.size(), "regaining the role sends complete current state");
    }

    @Test
    void aggregateBudgetDefersFairlyAndRevocationPrecedesState() {
        ShipKey first = addShip(1L);
        ShipKey second = addShip(2L);
        ShipKey third = addShip(3L);
        Map<ShipKey, List<DecompressionReplicationCoordinator.Observer>> frame = new LinkedHashMap<>();
        frame.putAll(frame(first, 11L));
        frame.putAll(frame(second, 11L));
        frame.putAll(frame(third, 11L));

        for (ShipKey expected : List.of(first, second, third)) {
            // The first ship changes on every tick. It must not overtake the two deferred ships.
            views.put(first, view(first, 1L + expected.value()));
            publish(frame);
            assertEquals(1, sink.deliveries.size());
            assertEquals(expected, sink.deliveries.get(0).ship());
        }
        assertEquals(3, coordinator.retainedPairs());

        ShipKey fourth = addShip(4L);
        publish(frame(fourth, 11L));
        assertTrue(sink.deliveries.size() >= 3);
        assertTrue(sink.deliveries.subList(0, 3).stream()
                .allMatch(delivery -> delivery.payload().projection().isEmpty()),
                "all old entitlements are erased before any new state consumes the allowance");
        publish(frame(fourth, 11L));
        assertEquals(1, coordinator.retainedPairs());
        assertTrue(sink.deliveries.stream().allMatch(delivery -> delivery.ship().equals(fourth)),
                "a revoked pending update must never escape on a later tick");
    }

    @Test
    void failedAndThrowingTransportsRetryWithoutAcknowledgingOrStarvingAnotherShip() {
        for (boolean throwFailure : List.of(false, true)) {
            DecompressionReplicationCoordinator retrying = new DecompressionReplicationCoordinator();
            ShipKey first = addShip(1L);
            ShipKey second = addShip(2L);
            Map<ShipKey, List<DecompressionReplicationCoordinator.Observer>> frame = new LinkedHashMap<>();
            frame.putAll(frame(first, 11L));
            frame.putAll(frame(second, 11L));
            sink.failing = first;
            sink.throwFailure = throwFailure;
            sink.newTick();
            assertDoesNotThrow(() -> retrying.publish(ship -> Optional.ofNullable(views.get(ship)), frame, sink));
            assertEquals(0, retrying.retainedPairs());
            assertTrue(sink.deliveries.isEmpty());

            sink.newTick();
            retrying.publish(ship -> Optional.ofNullable(views.get(ship)), frame, sink);
            assertEquals(second, sink.deliveries.get(0).ship(), "rotate a persistently failing first ship");
            sink.failing = null;
            sink.newTick();
            retrying.publish(ship -> Optional.ofNullable(views.get(ship)), frame, sink);
            assertEquals(first, sink.deliveries.get(0).ship());
            assertEquals(1L, sink.deliveries.get(0).payload().projection().orElseThrow().stateVersion(),
                    "failed attempts cannot advance the delivered transport version");
            assertEquals(2, retrying.retainedPairs());
        }
    }

    @Test
    void revokingAnObserverDropsItsPendingStateAndAnUnentitledObserverGetsNoTraffic() {
        ShipKey first = addShip(1L);
        ShipKey second = addShip(2L);
        Map<ShipKey, List<DecompressionReplicationCoordinator.Observer>> frame = new LinkedHashMap<>();
        frame.putAll(frame(first, 11L));
        frame.putAll(frame(second, 11L));
        publish(frame);
        assertEquals(1, sink.deliveries.size());
        publish(Map.of());
        assertEquals(1, sink.deliveries.size(), "only the state that was sent needs an erase");
        publish(Map.of(second, List.of(new DecompressionReplicationCoordinator.Observer(
                11L, ObserverRelation.UNAUTHORIZED, true))));
        assertTrue(sink.deliveries.isEmpty());
        assertEquals(0, coordinator.retainedPairs());
    }

    private ShipKey addShip(long id) {
        ShipKey ship = new ShipKey(id);
        views.put(ship, view(ship, 1L));
        return ship;
    }

    private void publish(Map<ShipKey, List<DecompressionReplicationCoordinator.Observer>> frame) {
        sink.newTick();
        assertDoesNotThrow(() -> coordinator.publish(ship -> Optional.ofNullable(views.get(ship)), frame, sink));
    }

    private static Map<ShipKey, List<DecompressionReplicationCoordinator.Observer>> frame(
            ShipKey ship, long... ids) {
        List<DecompressionReplicationCoordinator.Observer> observers = new ArrayList<>();
        for (long id : ids) {
            observers.add(new DecompressionReplicationCoordinator.Observer(id, ObserverRelation.OWNER, true));
        }
        return Map.of(ship, observers);
    }

    private static DecompressionShipView view(ShipKey ship, long revision) {
        List<DecompressionSource> sources = new ArrayList<>();
        List<BulkheadStatus> bulkheads = new ArrayList<>();
        List<DamageControlTask> tasks = new ArrayList<>();
        for (int index = 1; index <= 80; index++) {
            ConnectionId connection = new ConnectionId(index);
            ComponentKey component = new ComponentKey(index);
            BlockCell cell = new BlockCell(index, 2, 3);
            sources.add(new DecompressionSource(connection, ConnectionKind.BREACH, cell.centreInModel(),
                    new CompartmentId(1L), Optional.empty(), true, 1, 90_000.0, 1.0));
            bulkheads.add(new BulkheadStatus(component, cell, DoorControlMode.AUTOMATIC,
                    false, BulkheadOutcome.OBSTRUCTED, Optional.of(connection), 12, 12));
            tasks.add(new DamageControlTask(DamageControlTaskKind.CLEAR_BULKHEAD, cell,
                    Optional.of(connection), Optional.of(component), 1.0,
                    new DamageControlTaskContext("atmosphere:bulkhead:obstructed", List.of("bulkhead"),
                            List.of("clear obstruction"), List.of("voidcraft:cutting_tool"),
                            DamageControlTaskAccessibility.BLOCKED, "clear_bulkhead")));
        }
        return new DecompressionShipView(ship, new TickStamp(revision), revision, revision,
                DecompressionDegradeReason.NONE, sources, List.of(), bulkheads, tasks, 0,
                false, false, false);
    }

    private record Delivery(ShipKey ship, byte[] bytes, DecompressionStatePacket.Payload payload) {
    }

    private static final class WireSink implements DecompressionReplicationCoordinator.Sink {
        private final List<Delivery> deliveries = new ArrayList<>();
        private final Map<Long, Integer> bytesByObserver = new LinkedHashMap<>();
        private ShipKey failing;
        private boolean throwFailure;

        private void newTick() {
            deliveries.clear();
            bytesByObserver.clear();
        }

        @Override
        public boolean send(long observer, ShipKey ship, DecompressionShipProjection projection) {
            if (ship.equals(failing)) {
                if (throwFailure) {
                    throw new IllegalStateException("injected transient transport failure");
                }
                return false;
            }
            return queue(observer, ship, DecompressionStatePacket.Payload.state(ship.value(), projection));
        }

        @Override
        public boolean clear(long observer, ShipKey ship) {
            return queue(observer, ship, DecompressionStatePacket.Payload.clear(ship.value()));
        }

        private boolean queue(long observer, ShipKey ship, DecompressionStatePacket.Payload payload) {
            FriendlyByteBuf buf = new FriendlyByteBuf(Unpooled.buffer());
            try {
                DecompressionStatePacket.write(buf, payload);
                int bytes = buf.readableBytes();
                int expected = payload.projection().map(DecompressionWireBudget::encodedBytes)
                        .orElse(DecompressionWireBudget.CLEAR_BYTES);
                assertEquals(expected, bytes, "the shared budget must match the actual Minecraft codec");
                assertTrue(bytes <= DecompressionStatePacket.MAX_ENCODED_BYTES);
                int aggregate = bytesByObserver.merge(observer, bytes, Integer::sum);
                assertTrue(aggregate <= DecompressionReplicationCoordinator.MAX_OBSERVER_BYTES);
                byte[] wire = new byte[bytes];
                buf.getBytes(buf.readerIndex(), wire);
                DecompressionStatePacket.Payload received = DecompressionStatePacket.read(buf);
                assertFalse(buf.isReadable());
                assertEquals(payload, received);
                deliveries.add(new Delivery(ship, wire, received));
                return true;
            } finally {
                buf.release();
            }
        }
    }
}
