package dev.voidcraft.client.warp;

import java.util.Set;

/**
 * What still reaches the game while the Warp camera's view is open (the owner, 2026-12-28: "in the view it is just
 * watching, unless you go out of it"). It is the same for every warp, Transwarp and Riptide included, because it reads
 * only whether the view is open.
 *
 * <p>While the view is open and no screen has taken the keys, it holds the world's input: no binding is pressed or held
 * but the view's own three, chat and commands, and the keys that change only what is shown. A binding it does not name,
 * a new Voidcraft key or another mod's, is held too, so nothing new can steer her from behind the camera by accident.
 * Escape, F1 and F3 are not bindings at all and are never held. A screen opened over the view (chat, the pause menu)
 * keeps every key it is given, as it always does.
 *
 * <p>It also tells the edges apart, once each: as the view opens, held keys are let go exactly as a screen lets them
 * go; as it closes, nothing pressed while it was open is replayed.
 */
public final class WarpViewInput {

    /** The bindings that still work while the view is open, by their translation keys. */
    public static final Set<String> PASSING = Set.of(
            // The view's own: open and close it, and the two angle keys.
            "key.voidcraft.warp_camera", "key.voidcraft.warp_camera.previous", "key.voidcraft.warp_camera.next",
            // Talking: chat and commands.
            "key.chat", "key.command",
            // Display only: screenshot, full screen, the third-person key, the player list.
            "key.screenshot", "key.fullscreen", "key.togglePerspective", "key.playerlist",
            // Voidcraft's display-only keys: the combat HUD's density and the contact plot's page.
            "key.voidcraft.hud_density", "key.voidcraft.plot_page",
            // The Bug Recorder, so a fault seen from the view can still be marked and saved.
            "key.voidcraft.bug_recorder", "key.voidcraft.bug_recorder.mark");

    /** What one change of the view's state is. */
    public enum Edge {
        /** Nothing changed. */
        NONE,
        /** The view has just opened: let every held key go. */
        OPENED,
        /** The view has just closed: control is the pilot's again. */
        CLOSED
    }

    private boolean open;

    /**
     * Records whether the view is open now.
     *
     * @param nowOpen whether it is open
     * @return the edge this makes, {@link Edge#NONE} when it was already so
     */
    public Edge view(boolean nowOpen) {
        if (nowOpen == open) {
            return Edge.NONE;
        }
        open = nowOpen;
        return nowOpen ? Edge.OPENED : Edge.CLOSED;
    }

    /** @return whether the view is open */
    public boolean open() {
        return open;
    }

    /**
     * @param screenOpen whether a screen is open over the world
     * @return whether the view holds the world's input now: the mouse's turn and wheel, and every held binding
     */
    public boolean holds(boolean screenOpen) {
        return open && !screenOpen;
    }

    /**
     * @param screenOpen whether a screen is open over the world
     * @param binding a binding's translation key, such as {@code key.forward}
     * @return whether a press or hold of that binding is kept from the game now
     */
    public boolean blocks(boolean screenOpen, String binding) {
        return holds(screenOpen) && !PASSING.contains(binding);
    }
}
