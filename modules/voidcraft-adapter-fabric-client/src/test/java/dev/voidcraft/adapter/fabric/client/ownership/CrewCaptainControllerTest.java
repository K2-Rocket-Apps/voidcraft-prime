package dev.voidcraft.adapter.fabric.client.ownership;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.adapter.fabric.ownership.CrewChannels;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** The Captain crew page's presses: role, cancel, and a confirmed transfer. */
class CrewCaptainControllerTest {

    private final CrewCaptainController controls = new CrewCaptainController();

    @Test
    @DisplayName("role cycles guest → crew → officer → captain and Set sends ROLE with that rank")
    void roleChangeUsesSelectedRank() {
        assertEquals("crew", controls.selectedRole());
        assertEquals("officer", controls.cycleRole());
        assertEquals("captain", controls.cycleRole());
        assertEquals("guest", controls.cycleRole());
        assertEquals("crew", controls.cycleRole());
        CrewCaptainController.Action set = controls.setRole("OwnB").orElseThrow();
        assertEquals(CrewChannels.ROLE, set.verb());
        assertEquals("OwnB", set.name());
        assertEquals("crew", set.role());
        assertTrue(controls.setRole("  ").isEmpty());
    }

    @Test
    @DisplayName("cancel sends its verb; blank names are refused locally")
    void cancel() {
        CrewCaptainController.Action cancel = controls.cancel("OwnB").orElseThrow();
        assertEquals(CrewChannels.CANCEL, cancel.verb());
        assertEquals("OwnB", cancel.name());
        assertTrue(controls.cancel("").isEmpty());
    }

    @Test
    @DisplayName("remove arms on the first press and only sends after a second confirm for the same name")
    void removeNeedsConfirmation() {
        long now = 2_000L;
        assertTrue(controls.remove("OwnB", now).isEmpty());
        assertTrue(controls.removeConfirming("OwnB", now + 10));
        assertFalse(controls.removeConfirming("OwnC", now + 10));
        CrewCaptainController.Action sent = controls.remove("OwnB", now + 20).orElseThrow();
        assertEquals(CrewChannels.REMOVE, sent.verb());
        assertEquals("OwnB", sent.name());
        assertEquals(CrewChannels.REMOVE, controls.removeNow("OwnB").orElseThrow().verb());
    }

    @Test
    @DisplayName("transfer arms on the first press and only sends after a second confirm for the same name")
    void transferNeedsConfirmation() {
        long now = 1_000L;
        assertTrue(controls.transfer("OwnB", now).isEmpty());
        assertTrue(controls.transferConfirming("OwnB", now + 10));
        assertFalse(controls.transferConfirming("OwnC", now + 10));
        Optional<CrewCaptainController.Action> sent = controls.transfer("OwnB", now + 20);
        assertTrue(sent.isPresent());
        assertEquals(CrewChannels.TRANSFER, sent.get().verb());
        assertEquals("OwnB", sent.get().name());
        assertTrue(controls.transfer("OwnB", now + CrewCaptainController.CONFIRM_MILLIS + 50).isEmpty(),
                "a late second click re-arms instead of sending");
    }

    @Test
    @DisplayName("Withdraw clears an armed Transfer instead of sending CANCEL")
    void withdrawClearsTransferConfirm() {
        long now = 5_000L;
        assertTrue(controls.transfer("OwnB", now).isEmpty());
        assertTrue(controls.transferConfirming("OwnB", now + 10));
        assertTrue(controls.withdrawOrClearTransfer("OwnB", now + 20).isEmpty());
        assertFalse(controls.transferConfirming("OwnB", now + 30));
        assertEquals(CrewChannels.CANCEL, controls.withdrawOrClearTransfer("OwnB", now + 40).orElseThrow().verb());
    }

    @Test
    @DisplayName("the page never pretends to know permissions: every verb is still a server action")
    void clientDoesNotEncodePermissions() {
        controls.cycleRole();
        assertEquals(CrewChannels.ROLE, controls.setRole("OfficerOnly").orElseThrow().verb());
        assertEquals(CrewChannels.CANCEL, controls.cancel("Anyone").orElseThrow().verb());
        controls.transfer("Anyone", 5);
        assertEquals(CrewChannels.TRANSFER, controls.transfer("Anyone", 15).orElseThrow().verb());
        assertEquals(CrewChannels.POLICY, controls.policy("helm", false).verb());
    }
}
