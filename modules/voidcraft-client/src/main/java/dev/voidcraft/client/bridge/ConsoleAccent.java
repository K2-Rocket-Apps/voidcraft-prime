package dev.voidcraft.client.bridge;

/**
 * A console's own accent hue, the one colour that tells stations apart at a glance.
 *
 * <p>{@link ConsolePalette} deliberately leaves accents to the console, but Issue #162 requires the
 * Tactical console to carry no palette constant of its own, so its accent lives here in the shared
 * visual-language module beside every other colour it draws. The other consoles still declare
 * theirs locally and move here when they are next redesigned; this is not a reason to touch them.
 */
public enum ConsoleAccent {

    /**
     * Tactical: magenta, clear of Helm's cyan, Engineering's amber, the alert ramp, and the violet
     * {@code ConsoleState.LOCKED} reads as — a lock drawn on this console must not blend into its
     * own border.
     */
    TACTICAL(0xFFE85FC8, 0xFFF5B8E6),

    /**
     * Helm: the same cyan {@code HelmConsoleScreen} declared locally before Issue #166's redesign
     * moved it here, unchanged so the console's colour identity does not shift underneath a player
     * who already knows it.
     */
    HELM(0xFF40C8FF, 0xFF90E0FF);

    private final int borderArgb;
    private final int headingArgb;

    ConsoleAccent(int borderArgb, int headingArgb) {
        this.borderArgb = borderArgb;
        this.headingArgb = headingArgb;
    }

    /**
     * @return the accent for the panel border
     */
    public int borderArgb() {
        return borderArgb;
    }

    /**
     * @return the accent's lighter tint, for headings
     */
    public int headingArgb() {
        return headingArgb;
    }
}
