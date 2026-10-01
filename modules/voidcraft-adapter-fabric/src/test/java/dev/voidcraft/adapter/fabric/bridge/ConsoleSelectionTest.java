package dev.voidcraft.adapter.fabric.bridge;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.station.SessionKey;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Issue #272 (ADR-0071): an Engineering or Science console's server-held selection — which reactor or
 * array it commands, whether it commands them all, and how an apply-to-all command is paced.
 */
class ConsoleSelectionTest {

    private static final SessionKey SEAT = new SessionKey(11L, 1);
    private static final SessionKey OTHER_SEAT = new SessionKey(12L, 1);

    @Test
    @DisplayName("the selection starts on the first, wraps both ways, and follows its component as others change")
    void selectionFollowsItsComponent() {
        ConsoleSelection selection = new ConsoleSelection();
        List<Long> three = List.of(40L, 50L, 60L);
        assertEquals(Optional.of(40L), selection.selected(three), "the first, the reactor a console always commanded");
        assertEquals(1, selection.index(three));
        selection.step(three, 1);
        assertEquals(Optional.of(50L), selection.selected(three));
        selection.step(three, -1);
        selection.step(three, -1);
        assertEquals(Optional.of(60L), selection.selected(three), "previous from the first wraps to the last");
        assertEquals(3, selection.index(three));
        assertEquals(Optional.of(60L), selection.selected(List.of(10L, 60L)), "the selection is a key, not a slot");
        assertEquals(2, selection.index(List.of(10L, 60L)));
        assertEquals(Optional.of(10L), selection.selected(List.of(10L, 20L)),
                "a lost selection falls back to the first");
        assertEquals(Optional.empty(), selection.selected(List.of()));
        assertEquals(0, selection.index(List.of()));
        selection.step(List.of(), 1);
    }

    @Test
    @DisplayName("apply to all sends one command per component, bounded, and a few a tick")
    void applyAllIsBoundedAndPaced() {
        ConsoleSelection selection = new ConsoleSelection();
        List<Long> keys = new ArrayList<>();
        for (long key = 1; key <= 10; key++) {
            keys.add(key);
        }
        assertEquals(List.of(1L), selection.targets(keys));
        selection.toggleApplyAll();
        assertTrue(selection.applyAll());
        assertEquals(keys, selection.targets(keys));
        assertTrue(selection.enqueue(SEAT, BridgeStationBlockEntity.BUTTON_REACTOR_SCRAM, selection.targets(keys)));
        assertEquals(10, selection.pending());
        List<ConsoleSelection.Pending> first = selection.drain();
        assertEquals(ConsoleSelection.APPLY_PER_TICK, first.size());
        assertEquals(1L, first.get(0).component(), "oldest first");
        assertEquals(BridgeStationBlockEntity.BUTTON_REACTOR_SCRAM, first.get(0).buttonId());
        selection.drain();
        assertEquals(2, selection.drain().size());
        assertTrue(selection.drain().isEmpty());

        List<Long> many = new ArrayList<>();
        for (long key = 1; key <= ConsoleSelection.MAXIMUM_QUEUED + 5; key++) {
            many.add(key);
        }
        assertEquals(ConsoleSelection.MAXIMUM_QUEUED, selection.targets(many).size(), "never more than the cap");
        assertTrue(selection.enqueue(SEAT, 1, selection.targets(many)));
        assertFalse(selection.enqueue(SEAT, 1, List.of(1L)), "a full queue refuses the whole command");
        assertEquals(ConsoleSelection.MAXIMUM_QUEUED, selection.pending());
        selection.toggleApplyAll();
        assertFalse(selection.applyAll());
    }

    @Test
    @DisplayName("leaving the console forgets only that seat's queued commands")
    void leavingForgetsTheSeatsQueue() {
        ConsoleSelection selection = new ConsoleSelection();
        selection.enqueue(SEAT, 1, List.of(1L, 2L));
        selection.enqueue(OTHER_SEAT, 1, List.of(3L));
        selection.forget(SEAT);
        assertEquals(1, selection.pending());
        assertEquals(OTHER_SEAT, selection.drain().get(0).session());
    }

    @Test
    @DisplayName("the selection keys fit a signed byte and collide with no Engineering or Science key")
    void selectionIdsDoNotCollide() {
        List<Integer> engineering = new ArrayList<>(List.of(
                BridgeStationBlockEntity.BUTTON_REACTOR_SCRAM, BridgeStationBlockEntity.BUTTON_REACTOR_SHUTDOWN,
                BridgeStationBlockEntity.BUTTON_REACTOR_RESTART, BridgeStationBlockEntity.BUTTON_REACTOR_FLUSH,
                BridgeStationBlockEntity.BUTTON_REACTOR_TARGET_UP, BridgeStationBlockEntity.BUTTON_REACTOR_TARGET_DOWN,
                BridgeStationBlockEntity.BUTTON_REACTOR_TARGET_AUTO));
        for (int offset = 0; offset < 12; offset++) {
            engineering.add(BridgeStationBlockEntity.BUTTON_ENGINEERING_SHIELD_ALLOCATION_BASE + offset);
        }
        List<Integer> science = List.of(BridgeStationBlockEntity.BUTTON_SCIENCE_SENSOR_MODE_PASSIVE,
                BridgeStationBlockEntity.BUTTON_SCIENCE_SENSOR_MODE_ACTIVE,
                BridgeStationBlockEntity.BUTTON_SCIENCE_SENSOR_MODE_FOCUSED);
        List<Integer> selection = List.of(BridgeStationBlockEntity.BUTTON_SELECT_PREVIOUS,
                BridgeStationBlockEntity.BUTTON_SELECT_NEXT, BridgeStationBlockEntity.BUTTON_APPLY_ALL);
        for (List<Integer> role : List.of(engineering, science)) {
            Set<Integer> seen = new HashSet<>();
            List<Integer> all = new ArrayList<>(role);
            all.addAll(selection);
            for (int id : all) {
                assertTrue(id >= Byte.MIN_VALUE && id <= Byte.MAX_VALUE, id + " is not a signed byte");
                assertTrue(seen.add(id), id + " is sent by two keys");
            }
        }
        assertTrue(BridgeStationBlockEntity.ENGINEERING_STATUS_SIZE <= BridgeStationBlockEntity.STATUS_SIZE);
        assertTrue(BridgeStationBlockEntity.SCIENCE_STATUS_SIZE <= BridgeStationBlockEntity.STATUS_SIZE);
        assertTrue(BridgeStationBlockEntity.ENG_IDX_APPLY_ALL < BridgeStationBlockEntity.ENGINEERING_STATUS_SIZE);
        assertTrue(BridgeStationBlockEntity.SCI_IDX_APPLY_ALL < BridgeStationBlockEntity.SCIENCE_STATUS_SIZE);
    }
}
