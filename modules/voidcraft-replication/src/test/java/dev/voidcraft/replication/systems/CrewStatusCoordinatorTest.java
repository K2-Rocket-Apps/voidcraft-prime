package dev.voidcraft.replication.systems;

import static org.junit.jupiter.api.Assertions.assertEquals;

import dev.voidcraft.contract.systems.CrewStatusProjection;
import dev.voidcraft.model.shield.ShieldRegion;
import dev.voidcraft.model.ship.ShipKey;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** ADR-0127 Amendment 3: who is sent a ship's crew status, how often, and when it is withdrawn. */
class CrewStatusCoordinatorTest {

    private static final ShipKey ENDEAVOUR = new ShipKey(1L);
    private static final ShipKey RAIDER = new ShipKey(2L);

    @Test
    @DisplayName("in a match only her own crew read a ship's status; outside one every chair reader does")
    void entitlement() {
        Map<Long, ShipKey> chairReaders = new LinkedHashMap<>();
        chairReaders.put(10L, ENDEAVOUR);
        chairReaders.put(11L, ENDEAVOUR);
        chairReaders.put(12L, RAIDER);
        Map<Long, ShipKey> outside = CrewStatusCoordinator.entitled(chairReaders, ship -> false, (a, s) -> false);
        assertEquals(chairReaders, outside, "no match: the chair's readers");
        Map<Long, ShipKey> inMatch = CrewStatusCoordinator.entitled(chairReaders, ship -> ship.equals(ENDEAVOUR),
                (actor, ship) -> actor == 10L);
        assertEquals(Map.of(10L, ENDEAVOUR, 12L, RAIDER), inMatch,
                "11 stands at the Endeavour's chair but is not her crew: a boarder reads nothing");
    }

    @Test
    @DisplayName("sent once, held while unchanged, re-sent on a change after the interval, cleared on leaving")
    void cadence() {
        CrewStatusCoordinator coordinator = new CrewStatusCoordinator();
        Recorder sink = new Recorder();
        CrewStatusProjection[] current = {status(500)};
        AtomicInteger reductions = new AtomicInteger();
        Map<Long, ShipKey> readers = new LinkedHashMap<>();
        readers.put(10L, ENDEAVOUR);
        readers.put(11L, ENDEAVOUR);
        java.util.function.Function<ShipKey, Optional<CrewStatusProjection>> of = ship -> {
            reductions.incrementAndGet();
            return Optional.of(current[0]);
        };

        assertEquals(2, coordinator.publish(readers, of, 100L, sink));
        assertEquals(1, reductions.get(), "one reduction per ship per publish, however many read it");
        assertEquals(0, coordinator.publish(readers, of, 101L, sink), "inside the interval nothing is considered");
        assertEquals(0, coordinator.publish(readers, of, 110L, sink), "unchanged: nothing on the wire");
        current[0] = status(400);
        assertEquals(0, coordinator.publish(readers, of, 115L, sink), "changed, but still inside the interval");
        assertEquals(2, coordinator.publish(readers, of, 120L, sink), "changed, and due");
        readers.remove(11L);
        assertEquals(1, coordinator.publish(readers, of, 121L, sink), "11 stepped away: one clear");
        assertEquals(List.of("send 10", "send 11", "send 10", "send 11", "clear 11"), sink.events);
    }

    @Test
    @DisplayName("a reader who now reads another ship has the old one withdrawn and the new one sent")
    void movingBetweenShips() {
        CrewStatusCoordinator coordinator = new CrewStatusCoordinator();
        Recorder sink = new Recorder();
        Map<Long, ShipKey> readers = new LinkedHashMap<>(Map.of(10L, ENDEAVOUR));
        coordinator.publish(readers, ship -> Optional.of(status(500)), 100L, sink);
        readers.put(10L, RAIDER);
        coordinator.publish(readers, ship -> Optional.of(status(500)), 200L, sink);
        assertEquals(List.of("send 10", "clear 10", "send 10"), sink.events);
    }

    @Test
    @DisplayName("readers whose gates fall on different ticks still share one build of the ship per interval")
    void oneBuildPerShipPerInterval() {
        CrewStatusCoordinator coordinator = new CrewStatusCoordinator();
        Recorder sink = new Recorder();
        AtomicInteger builds = new AtomicInteger();
        java.util.function.Function<ShipKey, Optional<CrewStatusProjection>> of = ship -> {
            builds.incrementAndGet();
            return Optional.of(status(500));
        };
        coordinator.publish(new LinkedHashMap<>(Map.of(10L, ENDEAVOUR)), of, 100L, sink);
        Map<Long, ShipKey> both = new LinkedHashMap<>();
        both.put(10L, ENDEAVOUR);
        both.put(11L, ENDEAVOUR);
        for (long tick = 101L; tick < 110L; tick++) {
            coordinator.publish(both, of, tick, sink);
        }
        assertEquals(1, builds.get(), "11 joined on a different tick, and was served the build already made");
    }

    @Test
    @DisplayName("a reader held back for a tick keeps their place: not cleared, and served on the next free tick")
    void heldBackIsNotGone() {
        CrewStatusCoordinator coordinator = new CrewStatusCoordinator();
        Recorder sink = new Recorder();
        Map<Long, ShipKey> readers = new LinkedHashMap<>(Map.of(10L, ENDEAVOUR));
        coordinator.publish(readers, ship -> Optional.of(status(500)), 100L, sink);
        coordinator.publish(readers, ship -> Optional.of(status(400)), 110L, sink, actor -> actor == 10L);
        coordinator.publish(readers, ship -> Optional.of(status(400)), 111L, sink);
        assertEquals(List.of("send 10", "send 10"), sink.events);
    }

    @Test
    @DisplayName("a ship with nothing to report has her status withdrawn from whoever holds it")
    void nothingToReportIsWithdrawn() {
        CrewStatusCoordinator coordinator = new CrewStatusCoordinator();
        Recorder sink = new Recorder();
        Map<Long, ShipKey> readers = new LinkedHashMap<>(Map.of(10L, ENDEAVOUR));
        coordinator.publish(readers, ship -> Optional.of(status(500)), 100L, sink);
        coordinator.publish(readers, ship -> Optional.empty(), 110L, sink);
        assertEquals(List.of("send 10", "clear 10"), sink.events);
    }

    private static CrewStatusProjection status(int charge) {
        return new CrewStatusProjection(Arrays.stream(ShieldRegion.values())
                .map(region -> new CrewStatusProjection.Face(region, true, true, false, charge)).toList(),
                Optional.empty(), 0, 0, 0, 0, 0, 0);
    }

    private static final class Recorder implements CrewStatusCoordinator.Sink {

        private final List<String> events = new ArrayList<>();

        @Override
        public boolean send(long actor, ShipKey ship, CrewStatusProjection status) {
            events.add("send " + actor);
            return true;
        }

        @Override
        public boolean clear(long actor, ShipKey ship) {
            events.add("clear " + actor);
            return true;
        }
    }
}
