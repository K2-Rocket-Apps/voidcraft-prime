package dev.voidcraft.model.sensor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.EnumSet;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class ContactLifecycleTest {

    @Test
    @DisplayName("a target is acquired by detection or by a crewmate sharing it, and by nothing else")
    void acquisition() {
        assertEquals(ContactState.ACQUIRING,
                ContactLifecycle.next(ContactState.UNDETECTED, ContactCause.DETECTION).orElseThrow());
        assertEquals(ContactState.ACQUIRING,
                ContactLifecycle.next(ContactState.UNDETECTED, ContactCause.SHARED).orElseThrow());
        assertTrue(ContactLifecycle.next(ContactState.UNDETECTED, ContactCause.REFRESH).isEmpty());
        assertTrue(ContactLifecycle.next(ContactState.UNDETECTED, ContactCause.DECAY).isEmpty());
        assertTrue(ContactLifecycle.next(ContactState.UNDETECTED, ContactCause.REACQUISITION)
                .isEmpty());
    }

    @Test
    @DisplayName("the decay chain runs tracked, degraded, stale, lost, forgotten")
    void decayChain() {
        assertEquals(ContactState.TRACKED,
                ContactLifecycle.next(ContactState.ACQUIRING, ContactCause.REFRESH).orElseThrow());
        assertEquals(ContactState.DEGRADED,
                ContactLifecycle.next(ContactState.TRACKED, ContactCause.DECAY).orElseThrow());
        assertEquals(ContactState.STALE,
                ContactLifecycle.next(ContactState.DEGRADED, ContactCause.DECAY).orElseThrow());
        assertEquals(ContactState.LOST,
                ContactLifecycle.next(ContactState.STALE, ContactCause.DECAY).orElseThrow());
        assertEquals(ContactState.DROPPED,
                ContactLifecycle.next(ContactState.LOST, ContactCause.EXPIRED).orElseThrow());
    }

    @Test
    @DisplayName("a lapsed track is reacquired, and a stale one has to re-earn its depth")
    void reacquisition() {
        assertEquals(ContactState.TRACKED,
                ContactLifecycle.next(ContactState.DEGRADED, ContactCause.REACQUISITION)
                        .orElseThrow());
        assertEquals(ContactState.ACQUIRING,
                ContactLifecycle.next(ContactState.STALE, ContactCause.REACQUISITION)
                        .orElseThrow());
        assertEquals(ContactState.ACQUIRING,
                ContactLifecycle.next(ContactState.LOST, ContactCause.REACQUISITION).orElseThrow());
    }

    @Test
    @DisplayName("a refresh is not legal once a track has lapsed; that is a reacquisition")
    void refreshIsNotReacquisition() {
        assertTrue(ContactLifecycle.next(ContactState.DEGRADED, ContactCause.REFRESH).isEmpty());
        assertTrue(ContactLifecycle.next(ContactState.STALE, ContactCause.REFRESH).isEmpty());
        assertTrue(ContactLifecycle.next(ContactState.LOST, ContactCause.REFRESH).isEmpty());
    }

    @Test
    @DisplayName("a target that goes away is lost, not dropped: the observer keeps the memory")
    void targetGone() {
        for (ContactState from : new ContactState[] {ContactState.ACQUIRING, ContactState.TRACKED,
                ContactState.DEGRADED, ContactState.STALE}) {
            assertEquals(ContactState.LOST,
                    ContactLifecycle.next(from, ContactCause.TARGET_DESTROYED).orElseThrow());
            assertEquals(ContactState.LOST,
                    ContactLifecycle.next(from, ContactCause.TARGET_UNLOADED).orElseThrow());
        }
    }

    @Test
    @DisplayName("a permission change, a transfer, or an eviction drops the contact from every state")
    void terminalCauses() {
        for (ContactState from : new ContactState[] {ContactState.ACQUIRING, ContactState.TRACKED,
                ContactState.DEGRADED, ContactState.STALE, ContactState.LOST}) {
            assertEquals(ContactState.DROPPED,
                    ContactLifecycle.next(from, ContactCause.PERMISSION_CHANGE).orElseThrow());
            assertEquals(ContactState.DROPPED,
                    ContactLifecycle.next(from, ContactCause.OBSERVER_TRANSFER).orElseThrow());
            assertEquals(ContactState.DROPPED,
                    ContactLifecycle.next(from, ContactCause.EVICTED).orElseThrow());
        }
    }

    @Test
    @DisplayName("a dropped contact is terminal: nothing resurrects it")
    void droppedIsTerminal() {
        Map<ContactCause, ContactState> transitions =
                ContactLifecycle.transitionsFrom(ContactState.DROPPED);
        assertTrue(transitions.isEmpty());
        for (ContactCause cause : ContactCause.values()) {
            assertTrue(ContactLifecycle.next(ContactState.DROPPED, cause).isEmpty());
        }
    }

    @Test
    @DisplayName("only the five held states are ever disclosed, and only four are plotted")
    void projectability() {
        assertFalse(ContactState.UNDETECTED.projectable());
        assertFalse(ContactState.DROPPED.projectable());
        assertTrue(ContactState.ACQUIRING.projectable());
        assertTrue(ContactState.TRACKED.projectable());
        assertTrue(ContactState.DEGRADED.projectable());
        assertTrue(ContactState.STALE.projectable());
        assertTrue(ContactState.LOST.projectable());
        assertFalse(ContactState.LOST.plotted());
        assertTrue(ContactState.STALE.plotted());
    }

    @Test
    @DisplayName("every legal transition lands in a live state, and only DROPPED is terminal")
    void tableIsClosed() {
        Set<ContactState> terminal = EnumSet.noneOf(ContactState.class);
        for (ContactState from : ContactState.values()) {
            Map<ContactCause, ContactState> transitions = ContactLifecycle.transitionsFrom(from);
            if (transitions.isEmpty()) {
                terminal.add(from);
            }
            for (Map.Entry<ContactCause, ContactState> entry : transitions.entrySet()) {
                ContactState landing = entry.getValue();
                assertNotEquals(ContactState.UNDETECTED, landing,
                        from + " via " + entry.getKey() + " lands back in UNDETECTED");
                assertFalse(ContactLifecycle.transitionsFrom(landing).isEmpty()
                                && landing != ContactState.DROPPED,
                        from + " via " + entry.getKey() + " lands in a dead end");
            }
        }
        assertEquals(EnumSet.of(ContactState.DROPPED), terminal,
                "DROPPED must be the only state nothing leaves");
    }

    @Test
    @DisplayName("occlusion and range loss are real transitions, not decorative constants")
    void environmentalLosses() {
        assertEquals(ContactState.DEGRADED,
                ContactLifecycle.next(ContactState.TRACKED, ContactCause.OCCLUSION).orElseThrow());
        assertEquals(ContactState.STALE,
                ContactLifecycle.next(ContactState.DEGRADED, ContactCause.OCCLUSION).orElseThrow());
        assertEquals(ContactState.LOST,
                ContactLifecycle.next(ContactState.TRACKED, ContactCause.RANGE_LOSS).orElseThrow());
        assertEquals(ContactState.LOST,
                ContactLifecycle.next(ContactState.STALE, ContactCause.RANGE_LOSS).orElseThrow());
        assertTrue(ContactLifecycle.next(ContactState.LOST, ContactCause.OCCLUSION).isEmpty(),
                "a contact already lost cannot be occluded further");
    }
}
