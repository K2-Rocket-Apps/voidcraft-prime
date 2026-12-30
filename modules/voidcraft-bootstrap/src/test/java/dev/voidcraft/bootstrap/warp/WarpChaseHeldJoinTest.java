package dev.voidcraft.bootstrap.warp;

import static org.junit.jupiter.api.Assertions.assertEquals;

import dev.voidcraft.model.celestial.CelestialKey;
import dev.voidcraft.domain.warp.BubbleSlots;
import dev.voidcraft.domain.warp.WarpLeg;
import dev.voidcraft.domain.warp.WarpRecord;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.warp.Warp;
import dev.voidcraft.model.warp.Warp.DropCause;
import dev.voidcraft.model.warp.Warp.Refusal;
import dev.voidcraft.model.warp.Warp.State;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Test;

/**
 * The exacthull review's findings 3 and 4 in the chase's rules: a join called off at its tear says what really
 * happened (it said "that warp field is no longer read" whatever the cause), and only the crew of the ship that
 * joined are told her lead is over.
 */
class WarpChaseHeldJoinTest {

    private static final ShipKey HER = new ShipKey(5);
    private static final ShipKey HOST = new ShipKey(9);
    private static final WarpLeg LEG = new WarpLeg(new CelestialKey("voidcraft", "lane/a-b"),
            new CelestialKey("voidcraft", "a"), new CelestialKey("voidcraft", "b"), 1L, 1e16, 0, "A", "B");

    private static WarpRecord in(ShipKey ship, long request, State state) {
        return new WarpRecord(ship, state, request, 10, Optional.of(LEG), 0, 100, 100, 0, true, 100, 1000, 300,
                DropCause.NONE, Refusal.NONE, 0, Optional.empty());
    }

    private static final WarpRecord.Bubble HIS = new WarpRecord.Bubble(HOST, 7, BubbleSlots.Side.BEHIND, 0, 0, 0,
            455);

    @Test
    void aJoinCalledOffAtItsTearNamesWhatReallyHappened() {
        WarpRecord mine = in(HER, 3, State.TRANSIT);
        assertEquals(Optional.empty(), WarpChaseRules.whyNotJoinable(in(HOST, 7, State.TRANSIT), HIS, mine, false));
        assertEquals(Optional.of(Refusal.HOST_LEFT_WARP),
                WarpChaseRules.whyNotJoinable(in(HOST, 7, State.DROPPING_OUT), HIS, mine, false));
        assertEquals(Optional.of(Refusal.HOST_LEFT_WARP),
                WarpChaseRules.whyNotJoinable(in(HOST, 8, State.TRANSIT), HIS, mine, false), "his next warp");
        assertEquals(Optional.of(Refusal.HOST_RECOVERING),
                WarpChaseRules.whyNotJoinable(in(HOST, 7, State.TRANSIT), HIS, mine, true));
        assertEquals(Optional.of(Refusal.OWN_WARP_ENDED),
                WarpChaseRules.whyNotJoinable(in(HOST, 7, State.TRANSIT), HIS, in(HER, 3, State.DROPPING_OUT),
                        false));
        assertEquals(false, Refusal.HOST_LEFT_WARP.overridable());
    }

    @Test
    void onlyTheCrewOfTheShipThatJoinedAreToldHerLeadIsOver() {
        assertEquals(Map.of(Warp.BreachRole.CHASER, List.of(HER)), WarpChaseRules.freedCrews(HER));
    }
}
