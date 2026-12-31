package dev.voidcraft.adapter.fabric.power;

import static org.junit.jupiter.api.Assertions.assertEquals;

import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.station.CommandPayload;
import dev.voidcraft.model.station.CommandTarget;
import dev.voidcraft.model.station.StationCommandKinds;
import java.util.Optional;
import java.util.function.IntFunction;
import org.junit.jupiter.api.Test;

/** What a press on the power panel submits, and when it is ignored. */
class PowerPanelNetworkTest {
    private static final ShipKey SHIP = new ShipKey(77);
    private static final IntFunction<Optional<PowerPanelOrder.Numbered>> BREAKERS = number -> number <= 3
            ? Optional.of(new PowerPanelOrder.Numbered(cell(number), new ComponentKey(1_000 + number)))
            : Optional.empty();

    private static BlockCell cell(int number) {
        return new BlockCell(number, 3, -12);
    }

    private static PowerPanelOrder breaker(int number, boolean closed) {
        return new PowerPanelOrder(5, SHIP.value(), PowerPanelOrder.Action.SET_BREAKER, number, cell(number), closed);
    }

    private static PowerPanelOrder lockOff() {
        return new PowerPanelOrder(5, SHIP.value(), PowerPanelOrder.Action.LOCK_OFF, 0, PowerPanelOrder.NO_CELL, false);
    }

    @Test
    void aBreakerOrderSubmitsTheBreakerTheShipComputerNumbers() {
        var order = breaker(2, false);
        var submit = order.plan(5, true, Optional.of(SHIP), BREAKERS).orElseThrow();
        assertEquals(StationCommandKinds.POWER_REQUEST_BREAKER, submit.kind());
        assertEquals(new CommandTarget.OnComponent(new ComponentKey(1_002)), submit.target());
        assertEquals(new CommandPayload.BreakerPayload(false), submit.payload());
    }

    @Test
    void theLockOrderSubmitsTheReleaseOnTheShip() {
        var order = lockOff();
        var submit = order.plan(5, true, Optional.of(SHIP), BREAKERS).orElseThrow();
        assertEquals(StationCommandKinds.POWER_RELEASE_LIFE_SUPPORT_LOCK, submit.kind());
        assertEquals(new CommandTarget.OnShip(SHIP), submit.target());
        assertEquals(new CommandPayload.LifeSupportLockReleasePayload(), submit.payload());
    }

    @Test
    void anOrderFromAnotherMenuOrShipIsIgnored() {
        var order = breaker(1, true);
        assertEquals(Optional.empty(), order.plan(6, true, Optional.of(SHIP), BREAKERS), "another menu");
        assertEquals(Optional.empty(), order.plan(5, false, Optional.of(SHIP), BREAKERS), "not Engineering");
        assertEquals(Optional.empty(), order.plan(5, true, Optional.empty(), BREAKERS), "no seat here");
        assertEquals(Optional.empty(), order.plan(5, true, Optional.of(new ShipKey(78)), BREAKERS), "other ship");
        assertEquals(Optional.empty(), lockOff().plan(5, false, Optional.of(SHIP), BREAKERS), "not Engineering");
    }

    @Test
    void aBreakerTheShipDoesNotHaveIsIgnored() {
        var order = breaker(4, true);
        assertEquals(Optional.empty(), order.plan(5, true, Optional.of(SHIP), BREAKERS));
    }

    /** Breaker 2 was lost, so the old breaker 3 is number 2 now: a press made on the old report throws neither. */
    @Test
    void aPressForANumberThatNowNamesAnotherBreakerIsIgnored() {
        var madeBefore = new PowerPanelOrder(5, SHIP.value(), PowerPanelOrder.Action.SET_BREAKER, 2, new BlockCell(9, 3,
                -12), false);
        assertEquals(Optional.empty(), madeBefore.plan(5, true, Optional.of(SHIP), BREAKERS));
    }
}
