package dev.voidcraft.bootstrap.warp;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.warp.WarpJournal;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.WorldPoint;
import java.util.Optional;
import org.junit.jupiter.api.Test;

/**
 * ADR-0187 C6: a guest held still in her host's bubble stands 400 m plus both radii behind his slot point, which for
 * capital hulls is more than a kilometre. Everything that asks where she and her crew are must measure from her own
 * place and her own ship, not from his slot point with the reach a ship in her own slot is given.
 */
class WarpGuestReachTest {

    private static final int HOST_SLOT = 41;
    /** A capital guest behind a capital host: 400 m plus two 450 m radii behind his slot point. */
    private static final double BACK = 400 + 450 + 450;

    private static WorldPoint behind(WorldPoint slot, double metres) {
        return new WorldPoint(slot.x(), slot.y(), slot.z() - metres);
    }

    @Test
    void herPlaceFarBehindHimIsStillInHisSlot() {
        WorldPoint place = behind(WarpRuntime.slotPoint(HOST_SLOT), BACK);
        assertEquals(HOST_SLOT, WarpRuntime.hostSlotOf(place, 3), "his slot, never her own old one");
        assertEquals(3, WarpRuntime.hostSlotOf(new WorldPoint(1_000, 64, 1_000), 3), "out of the corridor");
    }

    @Test
    void sheIsJudgedAtHerOwnPlace() {
        WorldPoint place = behind(WarpRuntime.slotPoint(HOST_SLOT), BACK);
        WarpJournal guest = new WarpJournal(new ShipKey(12), 4, WarpJournal.Stage.IN_CORRIDOR, HOST_SLOT,
                Optional.of(place), 3);
        assertEquals(place, WarpRuntime.heldAt(guest));
        WarpJournal noTarget = new WarpJournal(new ShipKey(9), 7, WarpJournal.Stage.IN_CORRIDOR, HOST_SLOT,
                Optional.empty(), 5);
        assertEquals(WarpRuntime.slotPoint(HOST_SLOT), WarpRuntime.heldAt(noTarget));
    }

    @Test
    void aRiderAboardHerIsNotTakenHowFarSoEverHerPlaceIsFromHisSlot() {
        WorldPoint anchor = behind(WarpRuntime.slotPoint(HOST_SLOT), BACK);
        // Standing at her stern, 350 m behind her anchor: 1,650 m from his slot point.
        assertFalse(WarpRuntime.riderTaken(anchor, behind(anchor, 350)), "aboard her");
        assertTrue(WarpRuntime.riderTaken(anchor, new WorldPoint(1_000, 64, 1_000)), "teleported away");
        assertTrue(WarpRuntime.riderTaken(anchor, behind(anchor, 5_000)), "kilometres off her");
    }
}
