package dev.voidcraft.adapter.fabric.client.ownership;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** Invitation expiry copy for the inbox. */
class CrewInviteTextsTest {

    @Test
    @DisplayName("remaining time is shown in minutes, hours, or days, and past times are Expired")
    void formatsRemainingTime() {
        long now = 1_000_000L;
        assertEquals("Expired", CrewInviteTexts.expiry(now - 1, now));
        assertEquals("Expires in 1 minute", CrewInviteTexts.expiry(now + 60_000L, now));
        assertEquals("Expires in 45 minutes", CrewInviteTexts.expiry(now + 45L * 60_000L, now));
        assertEquals("Expires in 1 hour", CrewInviteTexts.expiry(now + 60L * 60_000L, now));
        assertEquals("Expires in 5 hours", CrewInviteTexts.expiry(now + 5L * 60L * 60_000L, now));
        assertEquals("Expires in 1 day", CrewInviteTexts.expiry(now + 24L * 60L * 60_000L, now));
        assertEquals("Expires in 3 days", CrewInviteTexts.expiry(now + 72L * 60L * 60_000L, now));
    }
}
