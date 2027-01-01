package dev.voidcraft.bootstrap.warp;

import static org.junit.jupiter.api.Assertions.assertEquals;

import dev.voidcraft.model.space.WorldPoint;
import java.util.OptionalInt;
import org.junit.jupiter.api.Test;

/**
 * ADR-0187: a player who comes back to the corridor after their ship was lost is found anywhere in the sector, not only
 * within a kilometre of a slot point: a capital guest's crew stand far behind her host's.
 */
class WarpStrandedReturnTest {

    private static final int HOST_SLOT = 41;

    private static WorldPoint behind(int slot, double metres) {
        WorldPoint point = WarpRuntime.slotPoint(slot);
        return new WorldPoint(point.x(), point.y(), point.z() + metres);
    }

    @Test
    void aCapitalGuestsCrewWhoseShipWasLostAreBroughtOutThoughHerHostStillHoldsTheSlot() {
        WorldPoint where = behind(HOST_SLOT, 1_800);
        assertEquals(OptionalInt.of(HOST_SLOT), WarpRuntime.strandedSlot(where, true, false, slot -> true));
    }

    @Test
    void oneNotKnownLostInAHeldSlotIsLeftToTheShipThatHoldsIt() {
        assertEquals(OptionalInt.empty(), WarpRuntime.strandedSlot(behind(HOST_SLOT, 1_800), false, false,
                slot -> true));
    }

    @Test
    void anEmptySlotIsLeftByAnyoneInItHoweverFarFromItsPoint() {
        assertEquals(OptionalInt.of(HOST_SLOT), WarpRuntime.strandedSlot(behind(HOST_SLOT, 1_800), false, false,
                slot -> false));
        assertEquals(OptionalInt.of(HOST_SLOT), WarpRuntime.strandedSlot(behind(HOST_SLOT, 9_000), false, false,
                slot -> false));
        // Off a slot's corner, beyond half its spacing from the point, is still its own square of the sector.
        WorldPoint point = WarpRuntime.slotPoint(HOST_SLOT);
        WorldPoint corner = new WorldPoint(point.x() + 9_500, point.y(), point.z() + 9_500);
        assertEquals(OptionalInt.of(HOST_SLOT), WarpRuntime.strandedSlot(corner, false, false, slot -> false));
    }

    @Test
    void oneAboardAShipOrOutsideTheSectorIsLeft() {
        assertEquals(OptionalInt.empty(), WarpRuntime.strandedSlot(behind(HOST_SLOT, 1_800), true, true,
                slot -> false));
        assertEquals(OptionalInt.empty(), WarpRuntime.strandedSlot(new WorldPoint(0, 128, 0), true, false,
                slot -> false));
    }
}
