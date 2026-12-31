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
        ThrusterPlumeCoordinator.Sink accepted = (key, set, previous) -> true;
        assertEquals(1, coordinator.publish(List.of(ship), 0, (key, old) -> List.of(plume), accepted));
        assertEquals(0, coordinator.publish(List.of(ship), 1, (key, old) -> List.of(plume), accepted));
        coordinator.forget(ship);
        assertEquals(1, coordinator.publish(List.of(ship), 1, (key, old) -> List.of(plume), accepted),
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

    private static ActuatorPlumeSample plumeAt(double x, double magnitude) {
        return ActuatorPlumeSample.of(
                new ModelPoint(x, 0.0, -8.0), new ModelVector(0.0, 0.0, 1.0),
                ActuatorClass.MANEUVERING_THRUSTER, magnitude, false);
    }

    /** Publishes one ship whose plumes are whatever the caller says, counting projections and cut checks. */
    private final class CountingSource implements ThrusterPlumeCoordinator.PlumeSource {

        private List<ActuatorPlumeSample> plumes = List.of();
        private int projections;
        private int checks;

        @Override
        public List<ActuatorPlumeSample> plumesOf(
                ShipKey ship, List<ActuatorPlumeSample> previouslyPublished) {
            projections++;
            return plumes;
        }

        @Override
        public List<ActuatorPlumeSample> stillBurning(ShipKey ship, List<ActuatorPlumeSample> published) {
            // What a capped source does: answers from its own state without projecting the whole ship.
            checks++;
            return ThrusterPlumeCoordinator.survivors(published, plumes);
        }
    }

    private final CountingSource source = new CountingSource();

    private void publish(List<ActuatorPlumeSample> plumes, long tick) {
        source.plumes = plumes;
        sink.tick = tick;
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
    @DisplayName("a ship inside its interval is not projected in full, only asked whether an engine went out")
    void aShipInsideItsIntervalIsNotProjected() {
        publish(List.of(plume(0.5)), 100L);
        int afterFirst = source.projections;

        for (long tick = 101L; tick < 100L + ThrusterPlumeCadence.MIN_PUBLISH_INTERVAL_TICKS;
                tick++) {
            publish(List.of(plume(0.5)), tick);
        }

        assertEquals(afterFirst, source.projections, "the rate limit gates the work, not just the wire");
        assertEquals(ThrusterPlumeCadence.MIN_PUBLISH_INTERVAL_TICKS - 1, source.checks);
        assertEquals(1, sink.sent.size());
    }

    @Test
    @DisplayName("an engine that goes out inside the interval is told on the tick it goes out")
    void aCutInsideTheIntervalGoesOutOnItsTick() {
        publish(List.of(plume(0.9)), 100L);
        publish(List.of(), 101L);

        assertEquals(2, sink.sent.size());
        assertTrue(sink.sent.get(1).plumes().isEmpty());
        assertEquals(List.of(plume(0.9)), sink.sent.get(1).previous(), "the sink is told what was lit");
    }

    @Test
    @DisplayName("a cut whatever was sent before: right after a first sighting, a heartbeat or another cut")
    void aCutGoesOutWhateverWasSentBefore() {
        ActuatorPlumeSample a = plumeAt(0.0, 0.8);
        ActuatorPlumeSample b = plumeAt(2.0, 0.8);
        publish(List.of(a, b), 100L);
        publish(List.of(b), 101L);
        publish(List.of(), 102L);

        assertEquals(List.of(List.of(a, b), List.of(b), List.of()),
                sink.sent.stream().map(Delivery::plumes).toList());
    }

    @Test
    @DisplayName("a cut inside the interval carries the engines still burning, and no engine newly lit")
    void aPartialCutCarriesTheSurvivorsAndHoldsANewcomerToTheInterval() {
        ActuatorPlumeSample a = plumeAt(0.0, 0.8);
        ActuatorPlumeSample b = plumeAt(2.0, 0.8);
        ActuatorPlumeSample c = plumeAt(4.0, 0.8);
        publish(List.of(a, b), 100L);
        publish(List.of(plumeAt(2.0, 0.5), c), 101L);

        assertEquals(List.of(plumeAt(2.0, 0.5)), sink.sent.get(1).plumes(), "the survivor as it burns now");
        for (long tick = 102L; tick < 100L + ThrusterPlumeCadence.MIN_PUBLISH_INTERVAL_TICKS; tick++) {
            publish(List.of(plumeAt(2.0, 0.5), c), tick);
        }
        assertEquals(2, sink.sent.size(), "the newcomer keeps the interval");
        publish(List.of(plumeAt(2.0, 0.5), c), 100L + ThrusterPlumeCadence.MIN_PUBLISH_INTERVAL_TICKS);
        assertEquals(List.of(plumeAt(2.0, 0.5), c), sink.sent.get(2).plumes());
    }

    @Test
    @DisplayName("a dark ship is not asked anything inside its interval")
    void aDarkShipIsNotAskedInsideItsInterval() {
        publish(List.of(plume(0.9)), 100L);
        publish(List.of(), 101L);
        int checks = source.checks;
        for (long tick = 102L; tick < 101L + ThrusterPlumeCadence.MIN_PUBLISH_INTERVAL_TICKS; tick++) {
            publish(List.of(), tick);
        }

        assertEquals(checks, source.checks);
    }

    @Test
    @DisplayName("an attitude thruster flicking every tick costs no more packets than the interval allows")
    void aTrimmingShipIsNotAPacketStorm() {
        long ticks = 600L;
        for (long tick = 0L; tick < ticks; tick++) {
            publish(tick % 2 == 0 ? List.of(plumeAt(0.0, 0.4)) : List.of(plumeAt(2.0, 0.4)), tick);
        }

        long ceiling = ticks / ThrusterPlumeCadence.MIN_PUBLISH_INTERVAL_TICKS + 2L;
        assertTrue(sink.sent.size() <= ceiling, "published " + sink.sent.size() + ", ceiling " + ceiling);
        assertTrue(sink.sent.stream().anyMatch(delivery -> delivery.plumes().isEmpty()), "and its cuts are told");
    }

    @Test
    @DisplayName("an engine lit again after a cut waits no longer than the interval from the last ordinary publication")
    void aSingleCutDoesNotDelayTheNextBurn() {
        publish(List.of(plume(0.9)), 100L);
        publish(List.of(), 101L);
        for (long tick = 102L; tick <= 100L + ThrusterPlumeCadence.MIN_PUBLISH_INTERVAL_TICKS; tick++) {
            publish(List.of(plume(0.9)), tick);
        }

        assertEquals(3, sink.sent.size());
        assertEquals(100L + ThrusterPlumeCadence.MIN_PUBLISH_INTERVAL_TICKS, sink.sent.get(2).tick());
    }

    @Test
    @DisplayName("the worst a ship can do is cut one engine a tick: each set is told once and shrinks to nothing")
    void theWorstCaseIsBoundedByTheSetItShrinks() {
        int engines = 12;
        long ticks = 600L;
        long relit = 0L;
        for (long tick = 0L; tick < ticks; tick++) {
            // Every engine relights the moment the interval would let it be told, and one more goes out every tick.
            if (!sink.sent.isEmpty() && sink.sent.get(sink.sent.size() - 1).plumes().isEmpty()) {
                relit = tick;
            }
            List<ActuatorPlumeSample> lit = new ArrayList<>();
            for (int engine = (int) Math.min(engines, tick - relit); engine < engines; engine++) {
                lit.add(plumeAt(engine * 2.0, 0.6));
            }
            publish(lit, tick);
        }

        // One packet an interval on average; the cuts after the last ordinary publication can run ahead by one set.
        long ceiling = ticks / ThrusterPlumeCadence.MIN_PUBLISH_INTERVAL_TICKS + 2L + engines;
        assertTrue(sink.sent.size() <= ceiling, "published " + sink.sent.size() + ", ceiling " + ceiling);
        long cutsInARow = 0L;
        for (int index = 1; index < sink.sent.size(); index++) {
            if (sink.sent.get(index).tick() == sink.sent.get(index - 1).tick() + 1L) {
                cutsInARow++;
            }
        }
        assertTrue(cutsInARow >= engines, "every engine that went out was told on its tick: " + cutsInARow);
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
    @DisplayName("by default a source is asked for its whole set and the survivors are what it still draws")
    void theDefaultCutCheckProjects() {
        ActuatorPlumeSample a = plumeAt(0.0, 0.8);
        ActuatorPlumeSample b = plumeAt(2.0, 0.8);
        ThrusterPlumeCoordinator.PlumeSource only = (ship, previous) -> List.of(plumeAt(2.0, 0.3));

        assertEquals(List.of(plumeAt(2.0, 0.3)), only.stillBurning(SHIP, List.of(a, b)));
    }

    @Test
    @DisplayName("a ship let go while a client was told she burns is told at once that she does not, then forgotten")
    void aShipReleasedWhileBurningIsCutAtOnce() {
        publish(List.of(plume(0.9)), 100L);
        assertTrue(coordinator.release(SHIP, sink));

        assertEquals(2, sink.sent.size());
        assertTrue(sink.sent.get(1).plumes().isEmpty());
        assertEquals(List.of(plume(0.9)), sink.sent.get(1).previous());
        assertEquals(0, coordinator.trackedShips());
    }

    @Test
    @DisplayName("a ship let go dark, or never told about, costs nothing")
    void aDarkShipReleasedSendsNothing() {
        publish(List.of(plume(0.9)), 100L);
        publish(List.of(), 101L);
        assertTrue(!coordinator.release(SHIP, sink));
        assertTrue(!coordinator.release(OTHER, sink));

        assertEquals(2, sink.sent.size());
        assertEquals(0, coordinator.trackedShips());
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

    /** One delivered set, and the one delivered before it. */
    private record Delivery(
            ShipKey ship, List<ActuatorPlumeSample> plumes, List<ActuatorPlumeSample> previous, long tick) {
    }

    private static final class RecordingSink implements ThrusterPlumeCoordinator.Sink {

        private final List<Delivery> sent = new ArrayList<>();
        private boolean accept = true;
        private long tick;

        @Override
        public boolean send(ShipKey ship, List<ActuatorPlumeSample> plumes, List<ActuatorPlumeSample> previous) {
            sent.add(new Delivery(ship, plumes, previous, tick));
            return accept;
        }
    }
}
