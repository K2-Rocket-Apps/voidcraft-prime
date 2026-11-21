package dev.voidcraft.client.tactical.holo;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.lock.LockState;
import java.util.Set;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** ADR-0135 Amendment 3: the reticle's motion follows what the seat's report says, and only when it changes. */
class ReticleMotionTest {

    @Test
    @DisplayName("the first frame records what is held and cues nothing: an open console does not replay history")
    void firstFrameIsSilent() {
        ReticleMotion motion = new ReticleMotion();
        assertEquals(Set.of(), motion.update(7, LockState.LOCKED, 1_000));
        assertEquals(7, motion.token());
        assertEquals(-1.0, motion.snap(1_000));
        assertEquals(1.0, motion.fly(1_000));
        assertEquals(1.0, motion.slam(1_000));
    }

    @Test
    @DisplayName("a new designation cues once, flies from the contact held before, and slams its brackets shut")
    void designationFliesAndSlams() {
        ReticleMotion motion = new ReticleMotion();
        motion.update(ReticleMotion.NONE, LockState.UNLOCKED, 0);
        motion.update(3, LockState.ACQUIRING, 100);
        assertEquals(Set.of(ReticleMotion.Cue.DESIGNATED), motion.update(4, LockState.ACQUIRING, 1_000));
        assertEquals(3, motion.previous());
        assertEquals(0.0, motion.fly(1_000));
        assertTrue(motion.slam(1_000) > 2.5);
        assertTrue(motion.fly(1_000 + ReticleMotion.FLY_MS / 2) > 0.4);
        assertEquals(1.0, motion.fly(1_000 + ReticleMotion.FLY_MS));
        assertEquals(1.0, motion.slam(1_000 + ReticleMotion.SLAM_MS));
        assertEquals(Set.of(), motion.update(4, LockState.ACQUIRING, 1_050), "the same report cues nothing again");
    }

    @Test
    @DisplayName("the brackets overshoot once on the way in: smaller than settled before they settle")
    void slamOvershoots() {
        ReticleMotion motion = new ReticleMotion();
        motion.update(ReticleMotion.NONE, LockState.UNLOCKED, 0);
        motion.update(9, LockState.ACQUIRING, 0);
        boolean under = false;
        for (long at = 0; at < ReticleMotion.SLAM_MS; at += 10) {
            under |= motion.slam(at) < 1.0;
        }
        assertTrue(under);
    }

    @Test
    @DisplayName("a lock made cues LOCKED and snaps for SNAP_MS; a degraded one cues DEGRADED")
    void lockSnaps() {
        ReticleMotion motion = new ReticleMotion();
        motion.update(5, LockState.ACQUIRING, 0);
        assertEquals(Set.of(ReticleMotion.Cue.LOCKED), motion.update(5, LockState.LOCKED, 2_000));
        assertEquals(0.0, motion.snap(2_000));
        assertEquals(0.5, motion.snap(2_000 + ReticleMotion.SNAP_MS / 2), 0.01);
        assertEquals(-1.0, motion.snap(2_000 + ReticleMotion.SNAP_MS));
        assertEquals(Set.of(ReticleMotion.Cue.DEGRADED), motion.update(5, LockState.DEGRADED, 3_000));
        assertEquals(Set.of(ReticleMotion.Cue.LOCKED), motion.update(5, LockState.LOCKED, 4_000));
    }

    @Test
    @DisplayName("a release, or a made lock breaking, cues LOST and shatters where the contact was")
    void lossShatters() {
        ReticleMotion motion = new ReticleMotion();
        motion.update(5, LockState.LOCKED, 0);
        assertEquals(Set.of(ReticleMotion.Cue.LOST), motion.update(ReticleMotion.NONE, LockState.UNLOCKED, 500));
        assertEquals(5, motion.lost());
        assertEquals(0.0, motion.shatter(500));
        assertEquals(-1.0, motion.shatter(500 + ReticleMotion.SHATTER_MS));
        motion.update(6, LockState.LOCKED, 1_000);
        assertEquals(Set.of(ReticleMotion.Cue.LOST), motion.update(6, LockState.BROKEN, 1_500));
        assertEquals(6, motion.lost());
    }

    @Test
    @DisplayName("an acquisition that never locked and then lapses is not a lost lock")
    void anUnmadeLockIsNotLost() {
        ReticleMotion motion = new ReticleMotion();
        motion.update(5, LockState.ACQUIRING, 0);
        assertEquals(Set.of(), motion.update(5, LockState.BROKEN, 500));
        assertEquals(ReticleMotion.NONE, motion.lost());
    }

    @Test
    @DisplayName("a contact designated already locked snaps without a second cue")
    void designatedLocked() {
        ReticleMotion motion = new ReticleMotion();
        motion.update(ReticleMotion.NONE, LockState.UNLOCKED, 0);
        assertEquals(Set.of(ReticleMotion.Cue.DESIGNATED), motion.update(8, LockState.LOCKED, 100));
        assertEquals(0.0, motion.snap(100));
    }
}
