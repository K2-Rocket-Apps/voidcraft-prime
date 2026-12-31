package dev.voidcraft.bootstrap.power;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.adapter.fabric.audio.ShipCuePacket;
import dev.voidcraft.domain.power.PowerNetworkSystem.BreakerChange;
import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.power.BreakerMover;
import dev.voidcraft.model.ship.ShipKey;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Test;

/** Breaker and lock sounds come from committed changes only, one per change, and a bounded number a tick. */
class PowerCueProjectionTest {
    private static final ShipKey SHIP = new ShipKey(11);
    private static final ComponentKey A = new ComponentKey(101);
    private static final ComponentKey B = new ComponentKey(102);

    @Test
    void eachCommittedChangeIsOneCue() {
        var projection = new PowerCueProjection();
        var cues = projection.plan(Map.of(SHIP, List.of(new BreakerChange(A, false, BreakerMover.CREW),
                new BreakerChange(B, true, BreakerMover.AUTO))), Map.of());
        assertEquals(List.of(new PowerCueProjection.Cue(SHIP, Optional.of(A), ShipCuePacket.Kind.BREAKER_OPENED),
                new PowerCueProjection.Cue(SHIP, Optional.of(B), ShipCuePacket.Kind.BREAKER_CLOSED)), cues);
    }

    @Test
    void aTripIsHeardLikeAnyOtherOpening() {
        var cues = new PowerCueProjection().plan(Map.of(SHIP,
                List.of(new BreakerChange(A, false, BreakerMover.TRIPPED))), Map.of());
        assertEquals(List.of(new PowerCueProjection.Cue(SHIP, Optional.of(A), ShipCuePacket.Kind.BREAKER_OPENED)),
                cues);
    }

    @Test
    void nothingIsHeardWithoutACommittedChange() {
        var projection = new PowerCueProjection();
        // A refused or unchanged press commits nothing (PowerNetworkSystemTest), so there is nothing to plan.
        assertEquals(List.of(), projection.plan(Map.of(), Map.of(SHIP, false)));
        assertEquals(List.of(), projection.plan(Map.of(SHIP, List.of()), Map.of(SHIP, false)));
        assertEquals(List.of(), projection.plan(Map.of(), Map.of(SHIP, false)), "an unchanged lock is not resent");
    }

    @Test
    void aBreakerMovedAndMovedBackInOneTickIsNotHeard() {
        var cues = new PowerCueProjection().plan(Map.of(SHIP, List.of(new BreakerChange(A, false, BreakerMover.CREW),
                new BreakerChange(A, true, BreakerMover.AUTO))), Map.of());
        assertEquals(List.of(), cues);
        var twice = new PowerCueProjection().plan(Map.of(SHIP, List.of(new BreakerChange(A, false, BreakerMover.CREW),
                new BreakerChange(A, true, BreakerMover.AUTO), new BreakerChange(A, false, BreakerMover.TRIPPED))),
                Map.of());
        assertEquals(List.of(new PowerCueProjection.Cue(SHIP, Optional.of(A), ShipCuePacket.Kind.BREAKER_OPENED)),
                twice, "at most one cue per breaker a tick");
    }

    @Test
    void atMostEightBreakersAShipATick() {
        List<BreakerChange> many = new ArrayList<>();
        for (int i = 0; i < 20; i++) {
            many.add(new BreakerChange(new ComponentKey(200 + i), true, BreakerMover.AUTO));
        }
        ShipKey other = new ShipKey(12);
        var cues = new PowerCueProjection().plan(Map.of(SHIP, many, other, List.of(new BreakerChange(A, false,
                BreakerMover.CREW))), Map.of());
        assertEquals(PowerCueProjection.MAX_BREAKER_CUES, cues.stream().filter(cue -> cue.ship().equals(SHIP)).count());
        assertEquals(1, cues.stream().filter(cue -> cue.ship().equals(other)).count(), "the cap is per ship");
    }

    @Test
    void theLockIsHeardWhenItComesOnAndGoesOff() {
        var projection = new PowerCueProjection();
        assertEquals(List.of(), projection.plan(Map.of(), Map.of(SHIP, true)), "a ship first seen is not a change");
        assertEquals(List.of(), projection.plan(Map.of(), Map.of(SHIP, true)));
        assertEquals(List.of(new PowerCueProjection.Cue(SHIP, Optional.empty(),
                ShipCuePacket.Kind.LIFE_SUPPORT_LOCK_OFF)), projection.plan(Map.of(), Map.of(SHIP, false)));
        assertEquals(List.of(new PowerCueProjection.Cue(SHIP, Optional.empty(),
                ShipCuePacket.Kind.LIFE_SUPPORT_LOCK_ON)), projection.plan(Map.of(), Map.of(SHIP, true)));
    }

    @Test
    void aShipThatLeavesIsForgotten() {
        var projection = new PowerCueProjection();
        projection.plan(Map.of(), Map.of(SHIP, true));
        projection.plan(Map.of(), Map.of());
        assertTrue(projection.plan(Map.of(), Map.of(SHIP, false)).isEmpty(),
                "back again she is first seen, not a lock going off");
    }
}
