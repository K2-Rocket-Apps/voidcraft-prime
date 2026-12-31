package dev.voidcraft.diagnostics.profile;

import static org.junit.jupiter.api.Assertions.*;

import dev.voidcraft.contract.profile.ProfilePage;
import dev.voidcraft.contract.profile.ProfileRequest;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class ProfileWatchTest {
    private final ProfileWatch watchers = new ProfileWatch();
    private final UUID id = new UUID(12, 54);
    private final ProfileRequest detail = new ProfileRequest(ProfilePage.SYSTEMS, 0, 0);
    private final ProfileRequest summary = new ProfileRequest(ProfilePage.SUMMARY, 0, 0);

    @Test
    void permissionsAreCheckedAtSubscribeAndDeliveryAndNothingSurvivesRevocation() {
        assertFalse(watchers.request(id, detail, false, true, 0));
        assertFalse(watchers.detailed());
        assertTrue(watchers.request(id, summary, false, true, 1_000_000_000L));
        assertEquals(summary, watchers.allowed(id, false, true, 2_000_000_000L).orElseThrow());
        assertFalse(watchers.detailed());
        assertTrue(watchers.request(id, detail, true, false, 3_000_000_000L));
        assertTrue(watchers.detailed());
        assertTrue(watchers.allowed(id, false, true, 4_000_000_000L).isEmpty());
        assertTrue(watchers.allowed(id, true, true, 5_000_000_000L).isEmpty());
        assertFalse(watchers.detailed());
    }

    @Test
    void requestsAreThrottledAndLeasesAreBounded() {
        assertTrue(watchers.request(id, detail, true, true, 0));
        assertFalse(watchers.request(id, summary, true, true, 1));
        assertTrue(watchers.allowed(id, true, true, 1_000_000_000L).isEmpty());
        assertTrue(watchers.allowed(id, true, true, 15_000_000_000L).isEmpty());
        assertTrue(watchers.request(id, detail, true, true, 16_000_000_000L));
        watchers.remove(id);
        assertFalse(watchers.detailed());
        assertFalse(watchers.request(id, summary, false, false, 17_000_000_000L));
    }

    @Test
    void togglingAndDenialDoNotBypassTheRequestLimit() {
        assertTrue(watchers.request(id, detail, true, true, 0));
        assertTrue(watchers.request(id, ProfileRequest.of(ProfilePage.OFF), true, true, 1));
        assertFalse(watchers.request(id, detail, true, true, 2));
        assertFalse(watchers.request(id, detail, false, true, 1_000_000_000L));
        assertFalse(watchers.request(id, detail, true, true, 1_000_000_001L));
    }

    @Test
    void rejectedDuplicateRenewalDoesNotStopAValidLease() {
        assertTrue(watchers.request(id, detail, true, true, 0));
        assertFalse(watchers.request(id, detail, true, true, 1));
        assertTrue(watchers.detailed());
    }
}
