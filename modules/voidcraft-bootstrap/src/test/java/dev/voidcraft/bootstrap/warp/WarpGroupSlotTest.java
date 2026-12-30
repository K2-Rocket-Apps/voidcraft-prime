package dev.voidcraft.bootstrap.warp;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.warp.WarpJournal;
import dev.voidcraft.model.ship.ShipKey;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.Test;

/**
 * Ships armed side by side share the first one's corridor slot from ARM (seen live, 2026-12-29: a slot each, given back
 * at ENGAGE, held the leader 51 ticks behind chunks nobody needed); one that then leads a group of her own is given a
 * slot of her own, and nobody waits for a leader for ever.
 */
class WarpGroupSlotTest {

    private static ShipKey ship(int n) {
        return new ShipKey(200 + n);
    }

    private static WarpJournal at(int n, WarpJournal.Stage stage, int slot) {
        return new WarpJournal(ship(n), 1, stage, slot, Optional.empty(), 0);
    }

    private static Map<ShipKey, WarpJournal> journals(WarpJournal... each) {
        Map<ShipKey, WarpJournal> all = new LinkedHashMap<>();
        for (WarpJournal journal : each) {
            all.put(journal.ship(), journal);
        }
        return all;
    }

    @Test
    void oneOnlyChargingBesideHerDoesNotHoldHerSlot() {
        Map<ShipKey, WarpJournal> all = journals(at(0, WarpJournal.Stage.NONE, 3), at(1, WarpJournal.Stage.NONE, 3));
        assertFalse(WarpRuntime.slotHeldByOthers(ship(0), 3, all, other -> false));
    }

    @Test
    void oneMovingThroughItOrEngagedInAnotherGroupDoes() {
        Map<ShipKey, WarpJournal> moving = journals(at(0, WarpJournal.Stage.NONE, 3),
                at(1, WarpJournal.Stage.IN_CORRIDOR, 3));
        assertTrue(WarpRuntime.slotHeldByOthers(ship(0), 3, moving, other -> false), "a group in transit there");
        Map<ShipKey, WarpJournal> engaged = journals(at(0, WarpJournal.Stage.NONE, 3),
                at(1, WarpJournal.Stage.NONE, 3));
        assertTrue(WarpRuntime.slotHeldByOthers(ship(0), 3, engaged, Set.of(ship(1))::contains),
                "engaged in another group");
        assertFalse(WarpRuntime.slotHeldByOthers(ship(0), 4, moving, other -> true), "another slot");
        assertFalse(WarpRuntime.slotHeldByOthers(ship(1), 3, journals(at(1, WarpJournal.Stage.IN_CORRIDOR, 3)),
                other -> true), "she is not another");
    }

    @Test
    void aLeaderWhoseMoveIsUnderWayIsWaitedForAsLongAsItCanTakeAndNoLonger() {
        // Her move waits CHUNK_WAIT_TICKS at most for her chunks and is then made anyway: those behind her wait that
        // and the usual wait beyond it, so none goes before her; a leader not moving holds them the usual wait.
        assertEquals(WarpRuntime.CHUNK_WAIT_TICKS + 100, WarpRuntime.groupWaitLimit(true));
        assertEquals(100, WarpRuntime.groupWaitLimit(false));
        assertTrue(WarpRuntime.groupWaitLimit(true) > WarpRuntime.CHUNK_WAIT_TICKS
                + WarpGroups.leaveBeatTicks(dev.voidcraft.model.warp.Warp.Kind.NORMAL, WarpGroups.MAX_SHIPS - 1));
    }
}
