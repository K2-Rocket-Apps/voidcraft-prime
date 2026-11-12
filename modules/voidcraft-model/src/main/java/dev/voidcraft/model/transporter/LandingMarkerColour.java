package dev.voidcraft.model.transporter;

/**
 * A landing marker's state as the server last evaluated it (ADR-0152 Amendment 7, plan section 7.2), shown by colour
 * and by shape so it never rests on colour alone. Append only: on the wire.
 */
public enum LandingMarkerColour {
    /** Every check passed; the transport could commit now. Drawn as a filled circle. */
    GREEN("●"),
    /** Passes, but conditionally or unstably. Drawn as a triangle. */
    AMBER("▲"),
    /** Known to be blocked. Drawn as a cross. */
    RED("✖"),
    /** Unknown or unavailable. Drawn as a hollow circle. */
    GREY("○");

    private final String glyph;

    LandingMarkerColour(String glyph) {
        this.glyph = glyph;
    }

    /** @return the shape that carries the state without its colour */
    public String glyph() {
        return glyph;
    }
}
