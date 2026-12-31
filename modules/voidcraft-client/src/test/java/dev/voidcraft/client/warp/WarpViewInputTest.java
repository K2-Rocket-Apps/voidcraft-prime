package dev.voidcraft.client.warp;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

class WarpViewInputTest {

    /** Everything the owner named as blocked, by the bindings' own translation keys. */
    private static final List<String> HELD = new ArrayList<>(List.of(
            "key.forward", "key.back", "key.left", "key.right", "key.jump", "key.sneak", "key.sprint",
            "key.attack", "key.use", "key.pickItem", "key.drop", "key.swapOffhand", "key.inventory",
            "key.saveToolbarActivator", "key.loadToolbarActivator", "key.advancements", "key.smoothCamera",
            // Voidcraft's: the seat, the fighter, the Helm's flight keys, the throttle, the phaser, Lumen, the
            // communicator.
            "key.voidcraft.seat.throttle_up", "key.voidcraft.seat.release", "key.voidcraft.seat.fire_group",
            "key.voidcraft.seat.exterior_fpv", "key.voidcraft.seat.claim_helm", "key.voidcraft.seat.power_engines",
            "key.voidcraft.fighter.forward", "key.voidcraft.fighter.stand", "key.voidcraft.fighter.mode",
            "key.voidcraft.fighter.throttle_down", "key.voidcraft.fighter.free_look",
            "key.voidcraft.helm.flight_view", "key.voidcraft.helm.yaw_left", "key.voidcraft.helm.all_stop",
            "key.voidcraft.phaser.swap_cell", "key.voidcraft.phaser.settings", "key.voidcraft.lumen",
            "key.voidcraft.lumen_talk", "key.voidcraft.communicator_recall", "key.voidcraft.sight_body",
            // A binding nobody has listed yet is held, not let through.
            "key.othermod.jetpack"));

    static {
        for (int slot = 1; slot <= 9; slot++) {
            HELD.add("key.hotbar." + slot);
        }
    }

    private static final List<String> STILL_WORKING = List.of(
            "key.voidcraft.warp_camera", "key.voidcraft.warp_camera.previous", "key.voidcraft.warp_camera.next",
            "key.chat", "key.command", "key.screenshot", "key.fullscreen", "key.togglePerspective",
            "key.playerlist", "key.voidcraft.hud_density", "key.voidcraft.plot_page", "key.voidcraft.bug_recorder",
            "key.voidcraft.bug_recorder.mark");

    @Test
    void theOpenViewKeepsEveryControlFromThePlayerTheSeatAndTheShip() {
        WarpViewInput input = open();
        assertTrue(input.holds(false), "the mouse's turn and wheel are held too");
        for (String binding : HELD) {
            assertTrue(input.blocks(false, binding), binding + " reached the game from the view");
        }
    }

    @Test
    void itsOwnKeysChatAndTheDisplayKeysStillWork() {
        WarpViewInput input = open();
        for (String binding : STILL_WORKING) {
            assertFalse(input.blocks(false, binding), binding + " was kept from the game");
        }
        assertEquals(STILL_WORKING.size(), WarpViewInput.PASSING.size(), "nothing else is let through");
    }

    @Test
    void aClosedViewTouchesNothing() {
        WarpViewInput input = new WarpViewInput();
        assertFalse(input.holds(false));
        for (String binding : HELD) {
            assertFalse(input.blocks(false, binding), binding);
        }
        input.view(true);
        input.view(false);
        assertFalse(input.holds(false), "and nothing is left held once it has closed");
        for (String binding : HELD) {
            assertFalse(input.blocks(false, binding), binding + " was still held after the view closed");
        }
    }

    @Test
    void aScreenOverTheViewKeepsItsKeys() {
        WarpViewInput input = open();
        assertFalse(input.holds(true), "chat or the pause menu over the view");
        for (String binding : HELD) {
            assertFalse(input.blocks(true, binding), binding);
        }
        assertTrue(input.holds(false), "and the view holds them again once the screen has gone");
    }

    @Test
    void eachEdgeIsToldOnce() {
        WarpViewInput input = new WarpViewInput();
        assertEquals(WarpViewInput.Edge.NONE, input.view(false), "closing a view that was never open");
        assertEquals(WarpViewInput.Edge.OPENED, input.view(true));
        assertTrue(input.open());
        assertEquals(WarpViewInput.Edge.NONE, input.view(true));
        assertEquals(WarpViewInput.Edge.CLOSED, input.view(false));
        assertFalse(input.open());
        assertEquals(WarpViewInput.Edge.NONE, input.view(false), "the camera closes itself more than once");
        assertEquals(WarpViewInput.Edge.OPENED, input.view(true), "and opens again");
    }

    private static WarpViewInput open() {
        WarpViewInput input = new WarpViewInput();
        input.view(true);
        return input;
    }
}
