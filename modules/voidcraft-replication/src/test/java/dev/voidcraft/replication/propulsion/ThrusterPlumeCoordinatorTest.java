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
import java.util.Set;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class ThrusterPlumeCoordinatorTest {

    @Test
    void anExplicitIncarnationChangeCannotInheritTheOldAnchorDeliveryCursor() {
        var coordinator = new ThrusterPlumeCoordinator();
        var ship = new dev.voidcraft.model.ship.ShipKey(7);
        var plume = dev.voidcraft.model.propulsion.ActuatorPlumeSample.of(
                new dev.voidcraft.model.space.ModelPoint(0, 0, 0),
                new dev.voidcraft.model.space.ModelVector(0, 0, 1),
                dev.voidcraft.model.propulsion.ActuatorClass.MAIN_ENGINE, 1, false);
        assertEquals(1, coordinator.publish(List.of(ship), 0, (key, old) -> List.of(plume), (key, set) -> true));
        assertEquals(0, coordinator.publish(List.of(ship), 1, (key, old) -> List.of(plume), (key, set) -> true));
        coordinator.forget(ship);
        assertEquals(1, coordinator.publish(List.of(ship), 1, (key, old) -> List.of(plume), (key, set) -> true),
                "a remapped incarnation's equal relative samples have a different physical origin");
    }

    private static final ShipKey SHIP = new ShipKey(3L);
    private static final ShipKey OTHER = new ShipKey(4L);

    private final ThrusterPlumeCoordinator coordinator = new ThrusterPlumeCoordinator();
    private final RecordingSink sink = new RecordingSink();

    private static ActuatorPlumeSample plume(double magnitude) {
        return ActuatorPlumeSample.of(
                new ModelPoint(0.0, 0.0, -8.0), new ModelVector(0.0, 0.0, 1.0),
                ActuatorClass.MAIN_ENGINE, magnitude, false);
    }

    /** Publishes one ship whose plumes are whatever the caller says, counting projections. */
    private final class CountingSource implements ThrusterPlumeCoordinator.PlumeSource {

        private List<ActuatorPlumeSample> plumes = List.of();
        private int projections;

        @Override
        public List<ActuatorPlumeSample> plumesOf(
                ShipKey ship, List<ActuatorPlumeSample> previouslyPublished) {
            projections++;
            return plumes;
        }
    }

    private final CountingSource source = new CountingSource();

    private void publish(List<ActuatorPlumeSample> plumes, long tick) {
        source.plumes = plumes;
        coordinator.publish(Set.of(SHIP), tick, source, sink);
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
    @DisplayName("a ship inside its interval is not even projected")
    void aShipInsideItsIntervalIsNotProjected() {
        publish(List.of(plume(0.5)), 100L);
        int afterFirst = source.projections;

        for (long tick = 101L; tick < 100L + ThrusterPlumeCadence.MIN_PUBLISH_INTERVAL_TICKS;
                tick++) {
            publish(List.of(plume(0.5)), tick);
        }

        assertEquals(afterFirst, source.projections, "the rate limit gates the work, not just the wire");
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
    @DisplayName("cutting thrust sends the empty set, repeats it a bounded number of times, and stops")
    void cutThrustRepeatsABoundedNumberOfTimesThenGoesQuiet() {
        publish(List.of(plume(0.7)), 100L);
        for (long tick = 100L + ThrusterPlumeCadence.MIN_PUBLISH_INTERVAL_TICKS;
                tick <= 100L + ThrusterPlumeCadence.HEARTBEAT_TICKS * 8L; tick++) {
            publish(List.of(), tick);
        }

        int stops = 0;
        for (Delivery delivery : sink.sent) {
            if (delivery.plumes().isEmpty()) {
                stops++;
            }
        }
        assertEquals(1 + ThrusterPlumeCadence.STOP_REPEATS, stops);
        assertEquals(1 + 1 + ThrusterPlumeCadence.STOP_REPEATS, sink.sent.size());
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
    @DisplayName("a ship that flickers out of the frame does not get a free publication when it returns")
    void flickeringOutOfTheFrameDoesNotResetTheRateLimit() {
        long ticks = 200L;
        for (long tick = 0L; tick < ticks; tick++) {
            source.plumes = List.of(plume(0.5));
            // Alternating membership: the ship is only in the active frame every other tick, which
            // is what a transient frame or engine-id lookup failure looks like from here.
            coordinator.publish(
                    tick % 2 == 0 ? Set.of(SHIP) : Set.of(OTHER), tick, source, sink);
        }

        long forShip = sink.sent.stream().filter(delivery -> delivery.ship().equals(SHIP)).count();
        long ceiling = ticks / ThrusterPlumeCadence.HEARTBEAT_TICKS + 2L;
        assertTrue(
                forShip <= ceiling,
                "published " + forShip + " times for a steady burn, ceiling is " + ceiling);
    }

    @Test
    @DisplayName("a ship gone longer than a client keeps it is forgotten, and starts over on return")
    void aLongAbsenceForgetsTheShip() {
        publish(List.of(plume(0.7)), 100L);
        source.plumes = List.of(plume(0.7));
        coordinator.publish(
                Set.of(OTHER), 100L + ThrusterPlumeCadence.CLIENT_STALE_TICKS + 1L, source, sink);

        assertEquals(1, coordinator.trackedShips());

        publish(List.of(plume(0.7)), 100L + ThrusterPlumeCadence.CLIENT_STALE_TICKS + 2L);

        assertEquals(3, sink.sent.size(), "the returning ship is told about again immediately");
    }

    @Test
    @DisplayName("a clock that goes backwards publishes rather than going silent")
    void aBackwardsClockPublishes() {
        publish(List.of(plume(0.7)), 1_000L);
        publish(List.of(plume(0.1)), 0L);

        assertEquals(2, sink.sent.size());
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
