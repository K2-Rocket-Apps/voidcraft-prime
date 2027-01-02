package dev.voidcraft.replication.tractor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.tractor.TractorEmitterPhase;
import dev.voidcraft.model.tractor.TractorEmitterSample;
import dev.voidcraft.model.tractor.TractorMode;
import dev.voidcraft.model.tractor.TractorWire;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class TractorEmitterPublisherTest {

    private static final ShipKey SHIP = new ShipKey(41L);
    private static final BlockCell CELL = new BlockCell(1, 2, 3);

    private final Map<ShipKey, List<TractorEmitterSample>> live = new HashMap<>();
    private final List<List<TractorEmitterSample>> sent = new ArrayList<>();

    private int publish(TractorEmitterPublisher publisher, Set<ShipKey> tracked, long tick) {
        return publisher.publish(tracked, tick, ship -> live.getOrDefault(ship, List.of()), (ship, samples) -> {
            sent.add(samples);
            return true;
        });
    }

    private static TractorEmitterSample booting(int elapsed) {
        return new TractorEmitterSample(CELL, 1, TractorEmitterPhase.BOOTING, 36, elapsed, TractorMode.HOLD, 1, 0, 0,
                100);
    }

    @Test
    @DisplayName("a ship is sent when it starts, not again while only the elapsed count moves, and on each change")
    void sendsOnChangeOnly() {
        TractorEmitterPublisher publisher = new TractorEmitterPublisher();
        live.put(SHIP, List.of(booting(0)));
        assertEquals(1, publish(publisher, Set.of(SHIP), 0L));
        live.put(SHIP, List.of(booting(5)));
        assertEquals(0, publish(publisher, Set.of(SHIP), 5L), "progress alone is counted on by the client");
        live.put(SHIP, List.of(new TractorEmitterSample(CELL, 1, TractorEmitterPhase.CHARGING, 24, 0,
                TractorMode.HOLD, 1, 0, 0, 100)));
        assertEquals(1, publish(publisher, Set.of(SHIP), 36L));
        assertEquals(2, sent.size());
    }

    @Test
    @DisplayName("an unchanged ship that is not all cold is refreshed every refresh interval")
    void refreshes() {
        TractorEmitterPublisher publisher = new TractorEmitterPublisher();
        live.put(SHIP, List.of(booting(0)));
        publish(publisher, Set.of(SHIP), 0L);
        assertEquals(0, publish(publisher, Set.of(SHIP), TractorWire.EMITTER_REFRESH_TICKS - 1L));
        assertEquals(1, publish(publisher, Set.of(SHIP), TractorWire.EMITTER_REFRESH_TICKS));
    }

    @Test
    @DisplayName("a ship that stops being tracked is sent once more as it stands, then forgotten")
    void finalSetThenForgotten() {
        TractorEmitterPublisher publisher = new TractorEmitterPublisher();
        live.put(SHIP, List.of(booting(0)));
        publish(publisher, Set.of(SHIP), 0L);
        live.put(SHIP, List.of(TractorEmitterSample.cold(CELL, 1)));
        assertEquals(1, publish(publisher, Set.of(), 1L));
        assertEquals(TractorEmitterPhase.COLD, sent.get(sent.size() - 1).get(0).phase());
        assertEquals(0, publisher.trackedShips());
        assertEquals(0, publish(publisher, Set.of(), 500L));
    }

    @Test
    @DisplayName("a ship whose emitters are all cold and unchanged is not refreshed")
    void coldIsQuiet() {
        TractorEmitterPublisher publisher = new TractorEmitterPublisher();
        live.put(SHIP, List.of(TractorEmitterSample.cold(CELL, 1)));
        publish(publisher, Set.of(SHIP), 0L);
        assertEquals(0, publish(publisher, Set.of(SHIP), 10L * TractorWire.EMITTER_REFRESH_TICKS));
        assertTrue(sent.size() == 1);
    }

    @Test
    @DisplayName("a send the sink could not make is retried next tick")
    void retriesAFailedSend() {
        TractorEmitterPublisher publisher = new TractorEmitterPublisher();
        live.put(SHIP, List.of(booting(0)));
        assertEquals(0, publisher.publish(Set.of(SHIP), 0L, ship -> live.get(ship), (ship, samples) -> false));
        assertEquals(1, publish(publisher, Set.of(SHIP), 1L));
    }

    @Test
    @DisplayName("a cold ship an Operations seat watches is sent at once and refreshed, so its console keeps its cones")
    void aWatchedColdShipIsRefreshed() {
        TractorEmitterPublisher publisher = new TractorEmitterPublisher();
        live.put(SHIP, List.of(TractorEmitterSample.cold(CELL, 1)));
        java.util.function.LongFunction<Integer> watched = tick -> publisher.publish(Set.of(), Set.of(SHIP), tick,
                ship -> live.getOrDefault(ship, List.of()), (ship, samples) -> {
                    sent.add(samples);
                    return true;
                });
        assertEquals(1, watched.apply(0L), "the tractor system tracks nothing of hers, but a seat is watching");
        assertEquals(0, watched.apply(TractorWire.EMITTER_REFRESH_TICKS - 1L));
        assertEquals(1, watched.apply(TractorWire.EMITTER_REFRESH_TICKS),
                "refreshed well inside the client's " + TractorWire.EMITTER_STALE_TICKS + " ticks");
        assertTrue(TractorWire.EMITTER_REFRESH_TICKS < TractorWire.EMITTER_STALE_TICKS);
        assertEquals(0, publish(publisher, Set.of(), 2L * TractorWire.EMITTER_REFRESH_TICKS),
                "unwatched and cold: nothing to fold, so nothing more is sent");
        assertEquals(0, publisher.trackedShips());
    }
}
