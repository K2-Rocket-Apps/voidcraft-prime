package dev.voidcraft.model.lock;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class LockLifecycleTest {

    private static final LockState[] HELD = {
        LockState.ACQUIRING, LockState.LOCKED, LockState.DEGRADED, LockState.BROKEN
    };

    @Test
    @DisplayName("a lock begins only when a seat designates a target")
    void designation() {
        assertEquals(LockState.ACQUIRING,
                LockLifecycle.next(LockState.UNLOCKED, LockCause.DESIGNATED).orElseThrow());
        for (LockCause cause : LockCause.values()) {
            if (cause != LockCause.DESIGNATED) {
                assertTrue(LockLifecycle.next(LockState.UNLOCKED, cause).isEmpty(),
                        cause + " must not start a lock");
            }
        }
    }

    @Test
    @DisplayName("a lock is never held without first being acquired")
    void acquisitionCannotBeSkipped() {
        assertEquals(LockState.ACQUIRING,
                LockLifecycle.next(LockState.ACQUIRING, LockCause.PROGRESS).orElseThrow());
        assertEquals(LockState.LOCKED,
                LockLifecycle.next(LockState.ACQUIRING, LockCause.ACQUIRED).orElseThrow());
        for (LockState from : LockState.values()) {
            if (from != LockState.ACQUIRING) {
                assertTrue(LockLifecycle.next(from, LockCause.ACQUIRED).isEmpty(),
                        "a lock must not convert from " + from);
            }
        }
        assertTrue(LockLifecycle.next(LockState.UNLOCKED, LockCause.SUSTAINED).isEmpty());
        assertTrue(LockLifecycle.next(LockState.BROKEN, LockCause.SUSTAINED).isEmpty());
    }

    @Test
    @DisplayName("falling quality degrades a held lock; recovering quality restores it")
    void hysteresis() {
        assertEquals(LockState.DEGRADED,
                LockLifecycle.next(LockState.LOCKED, LockCause.QUALITY_FELL).orElseThrow());
        assertEquals(LockState.DEGRADED,
                LockLifecycle.next(LockState.DEGRADED, LockCause.QUALITY_FELL).orElseThrow());
        assertEquals(LockState.LOCKED,
                LockLifecycle.next(LockState.DEGRADED, LockCause.QUALITY_RECOVERED).orElseThrow());
        assertTrue(LockLifecycle.next(LockState.LOCKED, LockCause.QUALITY_RECOVERED).isEmpty());
    }

    @Test
    @DisplayName("interference degrades a lock and stalls an acquisition; it never breaks one outright")
    void interferenceDegradesRatherThanBreaks() {
        assertEquals(LockState.ACQUIRING,
                LockLifecycle.next(LockState.ACQUIRING, LockCause.INTERFERENCE).orElseThrow());
        assertEquals(LockState.DEGRADED,
                LockLifecycle.next(LockState.LOCKED, LockCause.INTERFERENCE).orElseThrow());
        assertEquals(LockState.DEGRADED,
                LockLifecycle.next(LockState.DEGRADED, LockCause.INTERFERENCE).orElseThrow());
        assertEquals(LockState.BROKEN,
                LockLifecycle.next(LockState.DEGRADED, LockCause.GRACE_EXPIRED).orElseThrow());
        assertTrue(LockLifecycle.next(LockState.LOCKED, LockCause.GRACE_EXPIRED).isEmpty());
    }

    @Test
    @DisplayName("a signal that collapses, or knowledge that goes, breaks the lock at once")
    void hardLoss() {
        for (LockState from : new LockState[] {
            LockState.ACQUIRING, LockState.LOCKED, LockState.DEGRADED
        }) {
            assertEquals(LockState.BROKEN,
                    LockLifecycle.next(from, LockCause.SIGNAL_LOST).orElseThrow());
            assertEquals(LockState.BROKEN,
                    LockLifecycle.next(from, LockCause.KNOWLEDGE_LOST).orElseThrow());
        }
    }

    @Test
    @DisplayName("a seat that stops designating breaks a retained lock the same way a signal loss does")
    void undesignating() {
        for (LockState from : new LockState[] {
            LockState.ACQUIRING, LockState.LOCKED, LockState.DEGRADED
        }) {
            assertEquals(LockState.BROKEN,
                    LockLifecycle.next(from, LockCause.UNDESIGNATED).orElseThrow());
        }
        assertTrue(LockLifecycle.next(LockState.UNLOCKED, LockCause.UNDESIGNATED).isEmpty());
        assertTrue(LockLifecycle.next(LockState.BROKEN, LockCause.UNDESIGNATED).isEmpty());
    }

    @Test
    @DisplayName("a broken lock is retained for a reacquisition, then released")
    void brokenIsRetainedBriefly() {
        assertEquals(LockState.BROKEN,
                LockLifecycle.next(LockState.BROKEN, LockCause.RETAINED).orElseThrow());
        assertEquals(LockState.ACQUIRING,
                LockLifecycle.next(LockState.BROKEN, LockCause.REACQUIRED).orElseThrow());
        assertEquals(LockState.RELEASED,
                LockLifecycle.next(LockState.BROKEN, LockCause.EXPIRED).orElseThrow());
        assertTrue(LockLifecycle.next(LockState.LOCKED, LockCause.EXPIRED).isEmpty());
        assertTrue(LockLifecycle.next(LockState.LOCKED, LockCause.REACQUIRED).isEmpty());
    }

    @Test
    @DisplayName("the target going, the crew letting go, or the seat ending releases from any state")
    void terminalCauses() {
        for (LockState from : HELD) {
            assertEquals(LockState.RELEASED,
                    LockLifecycle.next(from, LockCause.TARGET_GONE).orElseThrow());
            assertEquals(LockState.RELEASED,
                    LockLifecycle.next(from, LockCause.RELEASED_BY_CREW).orElseThrow());
            assertEquals(LockState.RELEASED,
                    LockLifecycle.next(from, LockCause.OBSERVER_RETIRED).orElseThrow());
        }
    }

    @Test
    @DisplayName("a released lock is terminal: nothing resurrects it")
    void releasedIsTerminal() {
        for (LockCause cause : LockCause.values()) {
            assertTrue(LockLifecycle.next(LockState.RELEASED, cause).isEmpty(),
                    cause + " must not resurrect a released lock");
        }
        assertTrue(LockLifecycle.transitionsFrom(LockState.RELEASED).isEmpty());
    }

    @Test
    @DisplayName("the table is total: every state has a row and every row is a legal map")
    void tableIsTotal() {
        for (LockState from : LockState.values()) {
            Map<LockCause, LockState> row = LockLifecycle.transitionsFrom(from);
            for (Map.Entry<LockCause, LockState> entry : row.entrySet()) {
                assertEquals(entry.getValue(),
                        LockLifecycle.next(from, entry.getKey()).orElseThrow());
            }
        }
    }

    @Test
    @DisplayName("only a held or degraded lock may guide a weapon")
    void guiding() {
        assertTrue(LockState.LOCKED.guiding());
        assertTrue(LockState.DEGRADED.guiding());
        assertTrue(!LockState.ACQUIRING.guiding());
        assertTrue(!LockState.BROKEN.guiding());
        assertTrue(!LockState.UNLOCKED.guiding());
        assertTrue(!LockState.RELEASED.guiding());
    }

    @Test
    @DisplayName("a lock record exists for every state but the two that hold nothing")
    void retained() {
        for (LockState from : HELD) {
            assertTrue(from.retained(), from + " must be retained");
        }
        assertTrue(!LockState.UNLOCKED.retained());
        assertTrue(!LockState.RELEASED.retained());
    }
}
