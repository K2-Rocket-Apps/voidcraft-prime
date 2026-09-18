package dev.voidcraft.replication.propulsion;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.propulsion.ActuatorClass;
import dev.voidcraft.model.propulsion.ActuatorPlumeSample;
import dev.voidcraft.model.propulsion.ThrusterPlumeCadence;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.ModelVector;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class ThrusterPlumeCoordinatorTest {

    private static final ShipKey SHIP = new ShipKey(3L);
    private static final ShipKey OTHER = new ShipKey(4L);

    private final ThrusterPlumeCoordinator coordinator = new ThrusterPlumeCoordinator();
    private final RecordingSink sink = new RecordingSink();

    private static ActuatorPlumeSample plume(double magnitude) {
        return ActuatorPlumeSample.of(
                new ModelPoint(0.0, 0.0, -8.0), new ModelVector(0.0, 0.0, 1.0),
                ActuatorClass.MAIN_ENGINE, magnitude, false);
    }

    private void publish(List<ActuatorPlumeSample> plumes, long tick) {
        coordinator.publish(Map.of(SHIP, plumes), tick, sink);
    }

    @Test
    @DisplayName("the first live set goes out at once, without waiting for an interval")
    void firstLiveSetIsPublishedImmediately() {
        publish(List.of(plume(0.8)), 100L);

        assertEquals(1, sink.sent.size());
        assertEquals(SHIP, sink.sent.get(0).ship());
    }

    @Test
    @DisplayName("a ship that has never burned is never announced")
    void anIdleShipIsNeverAnnounced() {
        publish(List.of(), 100L);
        publish(List.of(), 200L);

        assertTrue(sink.sent.isEmpty());
    }

    @Test
    @DisplayName("nothing goes out twice inside the minimum interval, however hard it changes")
    void minimumIntervalRateLimits() {
        publish(List.of(plume(0.2)), 100L);
        for (long tick = 101L; tick < 100L + ThrusterPlumeCadence.MIN_PUBLISH_INTERVAL_TICKS;
                tick++) {
            publish(List.of(plume(0.2 + 0.2 * (tick - 100L))), tick);
        }

        assertEquals(1, sink.sent.size());
    }

    @Test
    @DisplayName("a material change goes out as soon as the interval allows")
    void materialChangePublishesAtTheInterval() {
        publish(List.of(plume(0.2)), 100L);
        publish(List.of(plume(0.9)), 100L + ThrusterPlumeCadence.MIN_PUBLISH_INTERVAL_TICKS);

        assertEquals(2, sink.sent.size());
        assertEquals(0.9, sink.sent.get(1).plumes().get(0).magnitude(), 0.01);
    }

    @Test
    @DisplayName("an unchanged burn is not resent every interval — only on the heartbeat")
    void unchangedBurnOnlyRidesTheHeartbeat() {
        for (long tick = 100L; tick <= 100L + ThrusterPlumeCadence.HEARTBEAT_TICKS; tick++) {
            publish(List.of(plume(0.5)), tick);
        }

        assertEquals(2, sink.sent.size(), "one first delivery and one heartbeat");
    }

    @Test
    @DisplayName("cutting thrust sends one empty set and then goes quiet")
    void cutThrustSendsOneEmptySetThenGoesQuiet() {
        publish(List.of(plume(0.7)), 100L);
        for (long tick = 100L + ThrusterPlumeCadence.MIN_PUBLISH_INTERVAL_TICKS;
                tick <= 100L + ThrusterPlumeCadence.HEARTBEAT_TICKS * 3L; tick++) {
            publish(List.of(), tick);
        }

        assertEquals(2, sink.sent.size());
        assertTrue(sink.sent.get(1).plumes().isEmpty());
    }

    @Test
    @DisplayName("a refused send is retried rather than recorded as delivered")
    void refusedSendIsRetried() {
        sink.accept = false;
        publish(List.of(plume(0.7)), 100L);
        sink.accept = true;
        publish(List.of(plume(0.7)), 101L);

        assertEquals(2, sink.sent.size(), "the refused attempt did not become the delivered set");
        assertEquals(1, coordinator.trackedShips());
    }

    @Test
    @DisplayName("a ship that leaves the frame is forgotten, and a returning one starts over")
    void leavingTheFrameForgetsTheShip() {
        publish(List.of(plume(0.7)), 100L);
        coordinator.publish(Map.of(OTHER, List.of(plume(0.7))), 101L, sink);

        assertEquals(1, coordinator.trackedShips());

        publish(List.of(plume(0.7)), 102L);

        assertEquals(3, sink.sent.size(), "the returning ship is told about again immediately");
    }

    @Test
    @DisplayName("a manoeuvre that changes every tick still publishes at the rate-limited cadence")
    void continuousManoeuvreStaysRateLimited() {
        long ticks = 200L;
        for (long tick = 0L; tick < ticks; tick++) {
            publish(List.of(plume(0.2 + 0.6 * Math.abs(Math.sin(tick / 7.0)))), tick);
        }

        int ceiling = (int) (ticks / ThrusterPlumeCadence.MIN_PUBLISH_INTERVAL_TICKS) + 1;
        assertTrue(
                sink.sent.size() <= ceiling,
                "published " + sink.sent.size() + " times, ceiling is " + ceiling);
        assertTrue(sink.sent.size() > 1, "a real manoeuvre still reaches a client");
    }

    /** One delivered set. */
    private record Delivery(ShipKey ship, List<ActuatorPlumeSample> plumes) {
    }

    private static final class RecordingSink implements ThrusterPlumeCoordinator.Sink {

        private final List<Delivery> sent = new ArrayList<>();
        private boolean accept = true;

        @Override
        public boolean send(ShipKey ship, List<ActuatorPlumeSample> plumes) {
            sent.add(new Delivery(ship, plumes));
            return accept;
        }
    }
}
