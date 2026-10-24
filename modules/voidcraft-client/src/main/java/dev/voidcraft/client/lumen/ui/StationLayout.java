package dev.voidcraft.client.lumen.ui;

import dev.voidcraft.client.menu.Box;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * Where everything on the Computer Station's screen, and on the Lumen overlay over a console, goes: a header with the
 * computer's identity, its status and what it is doing, the conversation as the main area, the input line with its two
 * keys under it, and on the station the consoles panel, which folds away.
 *
 * <p>Decided from the GUI's size alone, in GUI pixels, so it holds at every GUI scale. The station fills the screen
 * up to a comfortable reading size; the overlay is a smaller panel over whatever was open. The consoles panel starts
 * open only where the conversation keeps most of the width beside it ({@link #consolesOpenByDefault}). The station's
 * header has a third row, which consoles the computer is running; the overlay's header does not.
 *
 * @param panel the whole screen's panel
 * @param identity the header's first line: the computer and the ship
 * @param status the header's second line: its state, its cores, where its answers come from
 * @param running the header's third line, on the station only: the consoles the computer has the controls of
 * @param state the activity pill: listening, thinking, executing, speaking or idle
 * @param consolesKey the key that opens and folds the consoles panel, on the station only
 * @param conversation the conversation
 * @param input the input line
 * @param cancel the Cancel key
 * @param clear the Clear key
 * @param consoles the consoles panel, while it is open
 */
public record StationLayout(Box panel, Box identity, Box status, Optional<Box> running, Box state,
        Optional<Box> consolesKey, Box conversation, Box input, Box cancel, Box clear, Optional<Box> consoles) {

    /** The input line's height, and its keys'. */
    public static final int INPUT_HEIGHT = 18;

    /** The activity pill's width. */
    public static final int STATE_WIDTH = 78;

    /** The consoles key's width. */
    public static final int CONSOLES_KEY_WIDTH = 72;

    /**
     * @param screenWidth the GUI's width
     * @return whether the consoles panel starts open: only where the conversation keeps 400 pixels beside it
     */
    public static boolean consolesOpenByDefault(int screenWidth) {
        return screenWidth >= 560;
    }

    /**
     * The Computer Station's screen.
     *
     * @param screenWidth the GUI's width
     * @param screenHeight the GUI's height
     * @param consolesOpen whether the consoles panel is open
     * @return the layout
     */
    public static StationLayout station(int screenWidth, int screenHeight, boolean consolesOpen) {
        int margin = screenWidth >= 560 ? 10 : 6;
        int width = Math.min(screenWidth - 2 * margin, 860);
        int height = Math.min(screenHeight - 2 * margin, 520);
        Box panel = new Box((screenWidth - width) / 2, (screenHeight - height) / 2, width, height);
        int left = panel.x() + 10;
        int right = panel.right() - 10;
        Box key = new Box(right - CONSOLES_KEY_WIDTH, panel.y() + 6, CONSOLES_KEY_WIDTH, 14);
        Box state = new Box(key.x() - 6 - STATE_WIDTH, panel.y() + 8, STATE_WIDTH, 11);
        Box identity = new Box(left, panel.y() + 9, state.x() - 8 - left, 10);
        Box status = new Box(left, panel.y() + 23, right - left, 10);
        Box running = new Box(left, panel.y() + 34, right - left, 10);
        int bodyTop = panel.y() + 51;
        int bodyBottom = panel.bottom() - 8;
        Optional<Box> consoles = Optional.empty();
        int chatRight = right;
        if (consolesOpen) {
            int consolesWidth = Math.max(136, Math.min(220, panel.width() * 3 / 10));
            consoles = Optional.of(new Box(right - consolesWidth, bodyTop, consolesWidth, bodyBottom - bodyTop));
            chatRight = right - consolesWidth - 8;
        }
        return body(panel, identity, status, Optional.of(running), state, Optional.of(key), left, chatRight, bodyTop,
                bodyBottom, consoles);
    }

    /**
     * The overlay that opens over a console or the deck.
     *
     * @param screenWidth the GUI's width
     * @param screenHeight the GUI's height
     * @return the layout
     */
    public static StationLayout overlay(int screenWidth, int screenHeight) {
        int width = Math.min(screenWidth - 24, 440);
        int height = Math.min(screenHeight - 24, 250);
        Box panel = new Box((screenWidth - width) / 2, (screenHeight - height) / 2, width, height);
        int left = panel.x() + 10;
        int right = panel.right() - 10;
        Box state = new Box(right - STATE_WIDTH, panel.y() + 8, STATE_WIDTH, 11);
        Box identity = new Box(left, panel.y() + 9, state.x() - 8 - left, 10);
        Box status = new Box(left, panel.y() + 23, right - left, 10);
        return body(panel, identity, status, Optional.empty(), state, Optional.empty(), left, right, panel.y() + 40,
                panel.bottom() - 8, Optional.empty());
    }

    private static StationLayout body(Box panel, Box identity, Box status, Optional<Box> running, Box state,
            Optional<Box> key, int left, int right, int top, int bottom, Optional<Box> consoles) {
        int inputY = bottom - INPUT_HEIGHT;
        Box clear = new Box(right - 44, inputY, 44, INPUT_HEIGHT);
        Box cancel = new Box(clear.x() - 4 - 52, inputY, 52, INPUT_HEIGHT);
        Box input = new Box(left, inputY, cancel.x() - 6 - left, INPUT_HEIGHT);
        Box conversation = new Box(left, top, right - left, inputY - 6 - top);
        return new StationLayout(panel, identity, status, running, state, key, conversation, input, cancel, clear,
                consoles);
    }

    /** @return every part of the screen, for checking that none overlaps another */
    public List<Box> parts() {
        List<Box> parts = new ArrayList<>(List.of(identity, status, state, conversation, input, cancel, clear));
        running.ifPresent(parts::add);
        consolesKey.ifPresent(parts::add);
        consoles.ifPresent(parts::add);
        return List.copyOf(parts);
    }
}
