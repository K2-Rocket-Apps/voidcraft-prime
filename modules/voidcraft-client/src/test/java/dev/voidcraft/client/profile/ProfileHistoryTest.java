package dev.voidcraft.client.profile;

import static org.junit.jupiter.api.Assertions.*;

import dev.voidcraft.contract.profile.ProfileFrame;
import dev.voidcraft.contract.profile.TickSummary;
import java.util.Optional;
import org.junit.jupiter.api.Test;

class ProfileHistoryTest {
    private final ProfileHistory history = new ProfileHistory();

    private ProfileFrame frame(int sequence) {
        var sample = new TickSummary(18, 19, 20, 55, 4000, 1000, 2000, 4000, 4000, 0);
        return new ProfileFrame(sequence, sequence * 1000L, sample, Optional.empty(), false);
    }

    @Test
    void boundedHistoryIgnoresOlderFramesAndFreezeNeverRebindsToANewSample() {
        assertEquals(ProfileHistory.State.WARMING, history.state(0));
        for (int i = 1; i <= 320; i++) {
            history.accept(frame(i), i * 1000L);
        }
        assertEquals(300, history.samples().size());
        history.freeze();
        history.accept(frame(322), 322000);
        history.accept(frame(321), 323000);
        assertEquals(320, history.latest().sequence());
        assertEquals(3000, history.age(323000));
        assertEquals(ProfileHistory.State.FROZEN, history.state(323000));
        history.freeze();
        assertEquals(322, history.latest().sequence());
        var fresh = new ProfileFrame(1, 1000, frame(1).summary(), Optional.empty(), false, 2, 1000);
        history.accept(fresh, 322000);
        assertEquals(1, history.samples().size());
        assertEquals(fresh, history.latest());
        history.accept(frame(323), 322500);
        assertEquals(fresh, history.latest());
        assertEquals(ProfileHistory.State.STALE, history.state(326000));
        history.clear();
        assertNull(history.latest());
    }

    @Test
    void ignoresDelayedDenialFromAPreviousRequestButClearsOnRealRevocation() {
        history.expect(20);
        history.accept(ProfileFrame.DENIED.forRequest(19), 1000);
        history.accept(frame(2).forRequest(20), 1200);
        assertEquals(ProfileHistory.State.LIVE, history.state(1200));
        history.freeze();
        history.accept(ProfileFrame.DENIED.forRequest(20), 1300);
        assertNull(history.latest());
        assertEquals(ProfileHistory.State.DENIED, history.state(1300));
    }

    @Test
    void denialAndLeaseTimeoutAlsoClearFrozenData() {
        history.accept(frame(1), 1000);
        history.freeze();
        history.accept(ProfileFrame.DENIED, 2000);
        assertEquals(ProfileHistory.State.DENIED, history.state(2200));
        assertNull(history.latest());
        history.clear();
        history.accept(frame(2), 3000);
        history.freeze();
        assertEquals(ProfileHistory.State.STALE, history.state(16000));
        assertNull(history.latest());
    }
}
