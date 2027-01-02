package dev.voidcraft.client.profile;

import static org.junit.jupiter.api.Assertions.*;

import dev.voidcraft.contract.profile.FocusKind;
import dev.voidcraft.contract.profile.ProfileRequest;
import dev.voidcraft.contract.profile.ProfileView;
import dev.voidcraft.model.profile.TickWork;
import org.junit.jupiter.api.Test;

class SubscriptionPlanTest {
    private final SubscriptionPlan plan = new SubscriptionPlan();

    @Test
    void asksForTheOperatorViewFallsBackQuietlyAndRetriesEveryThirtySeconds() {
        assertEquals(ProfileView.OFF, plan.next(false, 0).view());
        assertEquals(ProfileView.OVERVIEW, plan.next(true, 0).view());
        plan.refused(1000);
        assertTrue(plan.limited());
        for (long t = 1000; t < 31_000; t += 500) {
            assertEquals(ProfileView.SUMMARY, plan.next(true, t).view(), "no flashing at " + t);
        }
        assertEquals(ProfileView.OVERVIEW, plan.next(true, 31_000).view());
        plan.refused(31_050);
        assertEquals(ProfileView.SUMMARY, plan.next(true, 40_000).view());
        plan.retryNow();
        assertEquals(ProfileView.OVERVIEW, plan.next(true, 40_001).view(), "turning it on asks again at once");
        plan.granted();
        assertFalse(plan.limited());
    }

    @Test
    void aFocusRidesOnTheOperatorViewOnly() {
        plan.focus(FocusKind.SYSTEM, TickWork.SENSORS.ordinal());
        assertEquals(ProfileRequest.focus(FocusKind.SYSTEM, TickWork.SENSORS.ordinal()), plan.next(true, 0));
        plan.refused(0);
        assertEquals(ProfileRequest.of(ProfileView.SUMMARY), plan.next(true, 1));
        assertThrows(IllegalArgumentException.class, () -> plan.focus(FocusKind.SHIP, 0));
        assertEquals(FocusKind.SYSTEM, plan.focusKind(), "a refused focus leaves the old one");
        plan.reset();
        assertEquals(ProfileRequest.of(ProfileView.OVERVIEW), plan.next(true, 0));
    }
}
