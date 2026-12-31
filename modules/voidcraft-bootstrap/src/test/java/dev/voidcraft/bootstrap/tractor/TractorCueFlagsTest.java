package dev.voidcraft.bootstrap.tractor;

import static org.junit.jupiter.api.Assertions.assertEquals;

import dev.voidcraft.domain.tractor.TractorGroupEvent;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.time.TickStamp;
import dev.voidcraft.model.tractor.TractorFaultCode;
import dev.voidcraft.model.tractor.TractorGroupCue;
import dev.voidcraft.model.tractor.TractorGroupEventKind;
import dev.voidcraft.model.tractor.TractorMode;
import java.util.List;
import java.util.Optional;
import java.util.function.Predicate;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** What a client is told of a released hull's power: the lamps she switches back on are heard only if it is on. */
class TractorCueFlagsTest {

    private static final ShipKey TUG = new ShipKey(3L);
    private static final ShipKey DRONE = new ShipKey(4L);
    private static final BlockCell E1 = new BlockCell(1, 2, 3);

    private static TractorGroupEvent event(TractorGroupEventKind kind) {
        return new TractorGroupEvent(kind, TUG, Optional.of(DRONE), 1, new TickStamp(50L), Optional.of(E1),
                List.of(), List.of(), TractorMode.RELEASE, 0, 100, 0,
                Optional.of(TractorFaultCode.RELEASED_BY_CREW));
    }

    @Test
    @DisplayName("a hull let go with her own power on is told so; one let go dark, or any other event, is not")
    void aReleaseSaysWhetherHerPowerIsOn() {
        Predicate<ShipKey> droneLit = ship -> ship.equals(DRONE);
        assertEquals(TractorGroupCue.TARGET_POWERED,
                TractorBeamBroadcastHook.flagsOf(event(TractorGroupEventKind.RELEASE), droneLit));
        assertEquals(0, TractorBeamBroadcastHook.flagsOf(event(TractorGroupEventKind.RELEASE), ship -> false));
        assertEquals(0, TractorBeamBroadcastHook.flagsOf(event(TractorGroupEventKind.SNAP), droneLit));
        assertEquals(0, TractorBeamBroadcastHook.flagsOf(event(TractorGroupEventKind.LATCH), droneLit));
    }
}
