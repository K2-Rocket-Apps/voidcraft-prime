package dev.voidcraft.replication.systems;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.contract.component.ObserverRelation;
import dev.voidcraft.contract.systems.ShipSystemsProjection;
import dev.voidcraft.domain.power.PowerTypes;
import dev.voidcraft.model.component.ComponentOperatingState;
import dev.voidcraft.model.component.ComponentRecord;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.station.StationId;
import dev.voidcraft.model.time.TickStamp;
import dev.voidcraft.replication.bridge.BridgeReadoutCoordinator;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** ADR-0061: only a COMMAND seat receives the display, change-only, rate-limited, and cleared on stand-up. */
class ShipSystemsCoordinatorTest {

    private final ShipSystemsFixture fixture = new ShipSystemsFixture();
    private final ShipSystemsCoordinator coordinator = new ShipSystemsCoordinator();
    private final RecordingSink sink = new RecordingSink();
    private final ShipKey ship = fixture.admit(1);
    private final ComponentRecord consumer = fixture.register(ship, PowerTypes.CONSUMER, new BlockCell(0, 0, 0), 8);

    @Test
    @DisplayName("a Captain receives the display; a seat without COMMAND never does, whatever else it holds")
    void onlyCommandSeatsReceive() {
        coordinator.publish(fixture.sources(), frame(captain(1), tactical(2)), new TickStamp(100), sink);
        assertEquals(List.of("send 1"), sink.events);
        assertEquals(1, coordinator.retainedPairs());
    }

    @Test
    @DisplayName("ADR-0152 Amendment 18: a transporter seat receives its ship's display for the hologram's markers")
    void aTransporterSeatReceives() {
        coordinator.publish(fixture.sources(), frame(transporter(3), tactical(2)), new TickStamp(100), sink);
        assertEquals(List.of("send 3"), sink.events, "TRANSPORTER entitles; the other domains still do not");
    }

    @Test
    @DisplayName("two Captains on one hull cost one projection; a hull with no Captain costs none")
    void projectedOncePerHull() {
        fixture.allocationReads = 0;
        coordinator.publish(fixture.sources(), frame(captain(1), captain(3)), new TickStamp(100), sink);
        assertEquals(1, fixture.allocationReads, "one hull, one projection");
        assertEquals(List.of("send 1", "send 3"), sink.events);
        fixture.allocationReads = 0;
        coordinator.publish(fixture.sources(), frame(tactical(2)), new TickStamp(200), new RecordingSink());
        assertEquals(0, fixture.allocationReads, "nothing is projected for a hull nobody commands");
    }

    @Test
    @DisplayName("nothing is projected inside the interval, and a settled hull sends nothing after it")
    void intervalAndChangeGates() {
        coordinator.publish(fixture.sources(), frame(captain(1)), new TickStamp(100), sink);
        fixture.allocationReads = 0;
        coordinator.publish(fixture.sources(), frame(captain(1)), new TickStamp(105), sink);
        assertEquals(0, fixture.allocationReads, "inside the interval nothing is even projected");
        coordinator.publish(fixture.sources(), frame(captain(1)), new TickStamp(110), sink);
        assertEquals(1, fixture.allocationReads);
        assertEquals(List.of("send 1"), sink.events, "an unchanged hull is not resent");
    }

    @Test
    @DisplayName("an authoritative change reaches the Captain on the next eligible tick")
    void changesAreDelivered() {
        coordinator.publish(fixture.sources(), frame(captain(1)), new TickStamp(100), sink);
        fixture.hurt(consumer, 40, ComponentOperatingState.DEGRADED);
        coordinator.publish(fixture.sources(), frame(captain(1)), new TickStamp(110), sink);
        assertEquals(List.of("send 1", "send 1"), sink.events);
        assertEquals(400, sink.last.components().get(0).healthPermille());
    }

    @Test
    @DisplayName("standing up clears the client's copy; reconnecting delivers the whole picture again")
    void standUpClearsAndReconnectRedelivers() {
        coordinator.publish(fixture.sources(), frame(captain(1)), new TickStamp(100), sink);
        coordinator.publish(fixture.sources(), frame(tactical(1)), new TickStamp(101), sink);
        assertEquals(List.of("send 1", "clear 1"), sink.events, "a seat that loses COMMAND is actively cleared");
        assertEquals(0, coordinator.retainedPairs());

        coordinator.publish(fixture.sources(), frame(captain(1)), new TickStamp(200), sink);
        coordinator.disconnect(1);
        coordinator.publish(fixture.sources(), frame(captain(1)), new TickStamp(201), sink);
        assertEquals(List.of("send 1", "clear 1", "send 1", "send 1"), sink.events,
                "a reconnected Captain is sent the current picture without waiting for a change");
    }

    @Test
    @DisplayName("a send the channel refuses is not taken as delivered, and goes out on the next eligible tick")
    void refusedSendIsRetried() {
        sink.refuseSends = true;
        coordinator.publish(fixture.sources(), frame(captain(1)), new TickStamp(100), sink);
        assertEquals(List.of("send 1"), sink.events);
        assertEquals(0, coordinator.retainedPairs(), "a refused send leaves nothing held for the client");
        sink.refuseSends = false;
        coordinator.publish(fixture.sources(), frame(captain(1)), new TickStamp(110), sink);
        assertEquals(List.of("send 1", "send 1"), sink.events);
        assertEquals(1, coordinator.retainedPairs());
    }

    @Test
    @DisplayName("a clear the channel refuses is kept and tried again every publish until it is accepted")
    void refusedClearIsRetried() {
        coordinator.publish(fixture.sources(), frame(captain(1)), new TickStamp(100), sink);
        sink.refuseClears = true;
        coordinator.publish(fixture.sources(), frame(tactical(1)), new TickStamp(101), sink);
        coordinator.publish(fixture.sources(), frame(tactical(1)), new TickStamp(102), sink);
        assertEquals(List.of("send 1", "clear 1", "clear 1"), sink.events);
        assertEquals(1, coordinator.retainedPairs(), "until the clear lands, the client may still hold it");
        sink.refuseClears = false;
        coordinator.publish(fixture.sources(), frame(tactical(1)), new TickStamp(103), sink);
        assertEquals(List.of("send 1", "clear 1", "clear 1", "clear 1"), sink.events);
        assertEquals(0, coordinator.retainedPairs());
        assertEquals(0, coordinator.trackedPairs());
    }

    @Test
    @DisplayName("a Captain sent a Science report this tick is held back to the next")
    void scienceTickDefers() {
        coordinator.publish(fixture.sources(), frame(captain(1)), new TickStamp(100), sink, id -> id == 1);
        assertTrue(sink.events.isEmpty());
        coordinator.publish(fixture.sources(), frame(captain(1)), new TickStamp(101), sink);
        assertEquals(List.of("send 1"), sink.events);
    }

    private Map<ShipKey, List<BridgeReadoutCoordinator.Observer>> frame(BridgeReadoutCoordinator.Observer... seats) {
        return Map.of(ship, List.of(seats));
    }

    private static BridgeReadoutCoordinator.Observer captain(long id) {
        return new BridgeReadoutCoordinator.Observer(
                id, new StationId(id), ObserverRelation.OWNER, false, false, false, false, false, false, true);
    }

    /** TRANSPORTER alone. */
    private static BridgeReadoutCoordinator.Observer transporter(long id) {
        return new BridgeReadoutCoordinator.Observer(id, new StationId(id), ObserverRelation.OWNER, false, false,
                false, false, false, false, false, false, true);
    }

    /** Every domain but COMMAND and TRANSPORTER, so the test proves it is they and nothing else that entitle. */
    private static BridgeReadoutCoordinator.Observer tactical(long id) {
        return new BridgeReadoutCoordinator.Observer(
                id, new StationId(id), ObserverRelation.OWNER, true, true, true, true, true, true, false);
    }

    private static final class RecordingSink implements ShipSystemsCoordinator.Sink {

        private final List<String> events = new ArrayList<>();
        private ShipSystemsProjection last;
        private boolean refuseSends;
        private boolean refuseClears;

        @Override
        public boolean send(long observerId, ShipKey ship, ShipSystemsProjection projection) {
            events.add("send " + observerId);
            last = projection;
            return !refuseSends;
        }

        @Override
        public boolean clear(long observerId, ShipKey ship) {
            events.add("clear " + observerId);
            return !refuseClears;
        }
    }
}
