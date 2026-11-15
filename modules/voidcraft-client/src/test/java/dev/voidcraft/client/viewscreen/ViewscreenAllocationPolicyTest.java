package dev.voidcraft.client.viewscreen;

import static org.junit.jupiter.api.Assertions.*;
import org.junit.jupiter.api.Test;

class ViewscreenAllocationPolicyTest {
    @Test
    void failureDescendsThroughPresetSizesAndStopsRetryingUntilConfigurationChanges() {
        ViewscreenAllocationPolicy policy = new ViewscreenAllocationPolicy();
        policy.configure(3840, 0);
        assertEquals(3840, policy.limit());
        policy.failed(3840);
        assertEquals(2560, policy.limit());
        policy.failed(2560);
        assertEquals(1920, policy.limit());
        policy.configure(3840, 0);
        assertEquals(1920, policy.limit(), "same configuration never retries failed allocations");
        policy.failed(1920);
        policy.failed(1280);
        policy.failed(768);
        policy.failed(512);
        assertEquals(0, policy.limit(), "no target is safer than crashing or retrying each frame");
        policy.configure(3840, 1);
        assertEquals(3840, policy.limit(), "a resource reload permits a deliberate retry");
    }

    @Test
    void profileLoweringAndLaterRaisingResetFailureCeiling() {
        ViewscreenAllocationPolicy policy = new ViewscreenAllocationPolicy();
        policy.configure(3840, 0);
        policy.failed(3840);
        policy.configure(512, 0);
        assertEquals(512, policy.limit());
        policy.configure(3840, 0);
        assertEquals(3840, policy.limit());
        policy.failed(1280);
        assertEquals(768, policy.limit(), "failure below requested cap also forbids larger attempts");
    }
}
