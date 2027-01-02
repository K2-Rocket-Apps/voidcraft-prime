package dev.voidcraft.client.schematic;

/**
 * The swap key between the Captain's two consoles, and what a swap carries to the console it opens.
 *
 * <p>A held key swaps once: its repeats, and the press still held when the other console opens, do nothing until it
 * is let go. A console opened afresh, not by a swap, starts with the key up, because a key let go while no console
 * was open never reached one. A swap made while the crew page was showing opens the other console on it, and only
 * that swap's console: a console opened afresh starts on the ship.
 */
public final class CaptainConsoleSwap {

    private boolean down;
    private boolean swapping;
    private boolean crew;

    /**
     * The swap key went down, or repeated while held.
     *
     * @return whether to swap now
     */
    public boolean pressed() {
        if (down) {
            return false;
        }
        down = true;
        return true;
    }

    /** The swap key was let go. */
    public void released() {
        down = false;
    }

    /**
     * A swap is opening the other console.
     *
     * @param crewShowing whether the console swapped away from was showing the crew page
     */
    public void swapping(boolean crewShowing) {
        swapping = true;
        crew = crewShowing;
    }

    /**
     * A Captain's console opened for the first time, by a swap or afresh.
     *
     * @return whether it opens on the crew page
     */
    public boolean opened() {
        boolean onCrew = swapping && crew;
        if (!swapping) {
            down = false;
        }
        swapping = false;
        crew = false;
        return onCrew;
    }
}
