package dev.voidcraft.client.bridge;

/**
 * The four text roles a bridge console panel draws, so every screen tells a heading from a label
 * from a value from a unit the same way rather than each choosing its own colour ad hoc.
 *
 * <p>{@link #emphasized()} is the one size/weight distinction this vocabulary makes: a heading is
 * drawn with a drop shadow, everything else is not, matching how tightly packed a 216x196 console
 * panel already is — a bigger font scale would clip text Issue #19 already fit exactly. {@link
 * ConsolePalette#textArgb(ConsoleTypography)} is the colour half of each role; {@link #HEADING}'s
 * own accent hue (Engineering's amber, Helm's cyan) still comes from the caller, because that hue
 * is the one thing that tells the two stations apart at a glance.
 */
public enum ConsoleTypography {
    /** The console's own title, drawn in its accent colour. */
    HEADING(true),
    /** A field name beside a value, or a bar's caption. */
    LABEL(false),
    /** The reading itself: the number or word a crew member reads first. */
    VALUE(false),
    /** A unit or the least important text on a row. */
    UNIT(false);

    private final boolean emphasized;

    ConsoleTypography(boolean emphasized) {
        this.emphasized = emphasized;
    }

    /**
     * Whether this role draws with a drop shadow.
     *
     * @return true for {@link #HEADING}, false otherwise
     */
    public boolean emphasized() {
        return emphasized;
    }
}
