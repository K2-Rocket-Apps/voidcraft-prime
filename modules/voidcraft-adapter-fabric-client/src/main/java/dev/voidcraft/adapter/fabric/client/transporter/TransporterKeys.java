package dev.voidcraft.adapter.fabric.client.transporter;

import org.lwjgl.glfw.GLFW;

/**
 * The transporter console's focused-view keys (ADR-0152 Amendment 6, plan section 6.8): 1, 2 and 3 for the mode, R or
 * Home to reset, [ and ] or Page Up and Page Down for the deck, the arrows to orbit, + and - to zoom, V for the list
 * view, Enter to choose the focused marker, L, Shift+E and Delete for LOCK, ENERGIZE and ABORT. They are read only
 * while the console's screen is open, straight from the key codes as the Automation Console's are, and are not
 * registered as key bindings: a binding on 1, 2, 3, L or E would compete with the hotbar and the inventory in
 * vanilla's one-binding-a-key map, and could take E from the inventory everywhere.
 */
public final class TransporterKeys {

    private TransporterKeys() {
    }

    /** What a key press on the focused view means. */
    public enum Action {
        /** Physical mode. */
        PHYSICAL,
        /** Technical mode. */
        TECHNICAL,
        /** Cutaway mode. */
        CUTAWAY,
        /** Reset the view. */
        RESET,
        /** The deck below. */
        DECK_DOWN,
        /** The deck above. */
        DECK_UP,
        /** LOCK. */
        LOCK,
        /** ENERGIZE. */
        ENERGIZE,
        /** ABORT. */
        ABORT,
        /** Orbit left, from the keyboard (plan section 6.8). */
        ORBIT_LEFT,
        /** Orbit right. */
        ORBIT_RIGHT,
        /** Tilt up. */
        ORBIT_UP,
        /** Tilt down. */
        ORBIT_DOWN,
        /** Zoom in. */
        ZOOM_IN,
        /** Zoom out. */
        ZOOM_OUT,
        /** The no-hologram list view, on or off. */
        LIST,
        /** Activate the focused control: choose the Tab-focused marker again. */
        ACTIVATE
    }

    /**
     * @param keyCode the key
     * @param scanCode its scan code, unused
     * @return what it does on the focused view, or null for nothing
     */
    public static Action actionOf(int keyCode, int scanCode) {
        return switch (keyCode) {
            case GLFW.GLFW_KEY_1 -> Action.PHYSICAL;
            case GLFW.GLFW_KEY_2 -> Action.TECHNICAL;
            case GLFW.GLFW_KEY_3 -> Action.CUTAWAY;
            case GLFW.GLFW_KEY_HOME, GLFW.GLFW_KEY_R -> Action.RESET;
            case GLFW.GLFW_KEY_PAGE_DOWN, GLFW.GLFW_KEY_LEFT_BRACKET -> Action.DECK_DOWN;
            case GLFW.GLFW_KEY_PAGE_UP, GLFW.GLFW_KEY_RIGHT_BRACKET -> Action.DECK_UP;
            case GLFW.GLFW_KEY_LEFT -> Action.ORBIT_LEFT;
            case GLFW.GLFW_KEY_RIGHT -> Action.ORBIT_RIGHT;
            case GLFW.GLFW_KEY_UP -> Action.ORBIT_UP;
            case GLFW.GLFW_KEY_DOWN -> Action.ORBIT_DOWN;
            case GLFW.GLFW_KEY_EQUAL, GLFW.GLFW_KEY_KP_ADD -> Action.ZOOM_IN;
            case GLFW.GLFW_KEY_MINUS, GLFW.GLFW_KEY_KP_SUBTRACT -> Action.ZOOM_OUT;
            case GLFW.GLFW_KEY_V -> Action.LIST;
            case GLFW.GLFW_KEY_ENTER, GLFW.GLFW_KEY_KP_ENTER -> Action.ACTIVATE;
            case GLFW.GLFW_KEY_L -> Action.LOCK;
            case GLFW.GLFW_KEY_E -> Action.ENERGIZE;
            case GLFW.GLFW_KEY_DELETE -> Action.ABORT;
            default -> null;
        };
    }
}
