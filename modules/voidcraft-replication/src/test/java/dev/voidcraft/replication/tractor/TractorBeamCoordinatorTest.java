package dev.voidcraft.replication.tractor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.tractor.TractorLinkHook;
import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.time.TickStamp;
import dev.voidcraft.model.tractor.TractorBeamCadence;
import dev.voidcraft.model.tractor.TractorBeamPhase;
import dev.voidcraft.model.tractor.TractorFaultCode;
import dev.voidcraft.model.tractor.TractorMode;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class TractorBeamCoordinatorTest {

    private static final ShipKey SOURCE = new ShipKey(3L);
    private static final ShipKey TARGET = new ShipKey(4L);
    private static final ComponentKey EMITTER = new ComponentKey(30L);

    private final TractorBeamCoordinator coordinator = new TractorBeamCoordinator();
    private final Map<ShipKey, List<TractorBeamVisual>> live = new HashMap<>();
    private final List<Sent> sent = new ArrayList<>();
    private boolean accepting = true;

    private record Sent(ShipKey ship, List<TractorBeamVisual> beams, long tick) {
    }

    private static TractorBeamVisual beam(TractorMode mode, int band) {
        return new TractorBeamVisual(EMITTER, new ModelPoint(0.5, 1.5, 3.5), TARGET, new ModelPoint(0.5, 2.5, -3.5),
                mode, band, TractorBeamPhase.HELD);
    }

    private void hold(TractorBeamVisual visual) {
        live.put(SOURCE, List.of(visual));
    }

    private void event(TractorLinkHook.Kind kind, Optional<TractorFaultCode> code, long tick) {
        coordinator.onTractorEvent(new TractorLinkHook.Event(kind, 1L, SOURCE, EMITTER, Optional.of(TARGET),
                TractorMode.PULL, code, 0, new TickStamp(tick)));
    }

    private int publish(long tick) {
        return coordinator.publish(Set.copyOf(live.keySet()), tick,
                ship -> live.getOrDefault(ship, List.of()),
                (ship, beams) -> {
                    if (!accepting) {
                        return false;
                    }
                    sent.add(new Sent(ship, beams, tick));
                    return true;
                });
    }

    private void publishThrough(long from, long to) {
        for (long tick = from; tick <= to; tick++) {
            publish(tick);
        }
    }

    @Test
    @DisplayName("a latch is published the tick it commits")
    void latchIsImmediate() {
        hold(beam(TractorMode.PULL, 0));
        event(TractorLinkHook.Kind.LATCHED, Optional.empty(), 100L);

        assertEquals(1, publish(100L));
        assertEquals(List.of(beam(TractorMode.PULL, 0)), sent.get(0).beams());
    }

    @Test
    @DisplayName("a ship with nothing held and nothing owed is never published")
    void quietShipIsSilent() {
        publishThrough(0L, 60L);

        assertTrue(sent.isEmpty());
        assertEquals(0, coordinator.trackedShips());
    }

    @Test
    @DisplayName("a mode change goes out at once, even inside the band interval")
    void modeChangeIsImmediate() {
        hold(beam(TractorMode.HOLD, 0));
        event(TractorLinkHook.Kind.LATCHED, Optional.empty(), 10L);
        publish(10L);
        hold(beam(TractorMode.PULL, 0));
        event(TractorLinkHook.Kind.MODE_CHANGED, Optional.empty(), 11L);

        publish(11L);

        assertEquals(2, sent.size());
        assertEquals(TractorMode.PULL, sent.get(1).beams().get(0).mode());
    }

    @Test
    @DisplayName("a strain-band change waits for the band interval, then goes out")
    void bandChangeIsRateLimited() {
        hold(beam(TractorMode.PULL, 0));
        event(TractorLinkHook.Kind.LATCHED, Optional.empty(), 0L);
        publish(0L);
        hold(beam(TractorMode.PULL, 2));

        publishThrough(1L, TractorBeamCadence.MIN_BAND_INTERVAL_TICKS - 1L);
        assertEquals(1, sent.size(), "a band flicker must not become a packet storm");

        publish(TractorBeamCadence.MIN_BAND_INTERVAL_TICKS);
        assertEquals(2, sent.size());
        assertEquals(2, sent.get(1).beams().get(0).strainBand());
    }

    @Test
    @DisplayName("an unchanged beam is kept alive every heartbeat and not more often")
    void heartbeat() {
        hold(beam(TractorMode.HOLD, 1));
        event(TractorLinkHook.Kind.LATCHED, Optional.empty(), 0L);
        publish(0L);

        publishThrough(1L, 3L * TractorBeamCadence.HEARTBEAT_TICKS);

        assertEquals(List.of(0L, 20L, 40L, 60L), sent.stream().map(Sent::tick).toList());
    }

    @Test
    @DisplayName("a break is cut at once as BROKEN, repeated three times in all, and then forgotten")
    void breakIsCutThreeTimes() {
        hold(beam(TractorMode.PULL, 3));
        event(TractorLinkHook.Kind.LATCHED, Optional.empty(), 0L);
        publish(0L);
        publishThrough(1L, 10L);
        live.remove(SOURCE);
        event(TractorLinkHook.Kind.ENDED, Optional.of(TractorFaultCode.OVERSTRAINED), 11L);

        publishThrough(11L, 200L);

        List<Sent> cuts = sent.subList(1, sent.size());
        assertEquals(TractorBeamCadence.CUT_PUBLICATIONS, cuts.size());
        assertEquals(11L, cuts.get(0).tick(), "the cut goes out the tick the break commits");
        for (Sent cut : cuts) {
            assertEquals(List.of(beam(TractorMode.PULL, 3).ended(TractorBeamPhase.BROKEN)), cut.beams());
        }
        assertEquals(0, coordinator.trackedShips(), "a ship with nothing left to say is forgotten");
    }

    @Test
    @DisplayName("a crew release is cut as RELEASED, which a client does not snap for")
    void releaseIsCutAsReleased() {
        hold(beam(TractorMode.HOLD, 0));
        event(TractorLinkHook.Kind.LATCHED, Optional.empty(), 0L);
        publish(0L);
        live.remove(SOURCE);
        event(TractorLinkHook.Kind.ENDED, Optional.of(TractorFaultCode.RELEASED_BY_CREW), 1L);

        publish(1L);

        assertEquals(TractorBeamPhase.RELEASED, sent.get(1).beams().get(0).phase());
    }

    @Test
    @DisplayName("an end nobody was ever shown needs no cut")
    void unseenEndIsSilent() {
        event(TractorLinkHook.Kind.ENDED, Optional.of(TractorFaultCode.TARGET_GONE), 5L);
        event(TractorLinkHook.Kind.REFUSED, Optional.of(TractorFaultCode.OUT_OF_RANGE), 5L);

        publishThrough(5L, 60L);

        assertTrue(sent.isEmpty());
        assertEquals(0, coordinator.trackedShips());
    }

    @Test
    @DisplayName("an emitter that re-latches shows its new beam, not the old cut")
    void relatchSupersedesCut() {
        hold(beam(TractorMode.PULL, 0));
        event(TractorLinkHook.Kind.LATCHED, Optional.empty(), 0L);
        publish(0L);
        event(TractorLinkHook.Kind.ENDED, Optional.of(TractorFaultCode.RELEASED_BY_CREW), 1L);
        hold(beam(TractorMode.PUSH, 0));
        event(TractorLinkHook.Kind.LATCHED, Optional.empty(), 1L);

        publish(1L);

        assertEquals(List.of(beam(TractorMode.PUSH, 0)), sent.get(1).beams());
    }

    @Test
    @DisplayName("a send nobody could take is retried on the next tick")
    void refusedSendIsRetried() {
        hold(beam(TractorMode.PULL, 0));
        event(TractorLinkHook.Kind.LATCHED, Optional.empty(), 0L);
        accepting = false;
        publish(0L);
        accepting = true;

        publish(1L);

        assertEquals(1, sent.size());
        assertEquals(1L, sent.get(0).tick());
    }
}
