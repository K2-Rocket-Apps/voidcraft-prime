package dev.voidcraft.client.tactical;

/**
 * What the Tactical console's target viewport says it is showing (ADR-0135), so the caption never claims more than the
 * seat's own report does, and never contradicts the read-out beside it ({@link TargetStatus}).
 */
public enum TargetViewportCaption {

    /** No report has reached this seat: the read-out says there is no picture. */
    NO_PICTURE("voidcraft.tactical.target_view.caption.no_picture"),
    /** The seat has a designation its report no longer holds a contact for: the read-out says the target is lost. */
    LOST("voidcraft.tactical.target_view.caption.lost"),
    /** Nothing is designated. */
    NONE("voidcraft.tactical.target_view.caption.none"),
    /** The class glyph: the contact's own shape has not been disclosed. */
    CLASS("voidcraft.tactical.target_view.caption.class"),
    /** The contact's own disclosed exterior shell (ADR-0134). */
    SHAPE("voidcraft.tactical.target_view.caption.shape");

    private final String key;

    TargetViewportCaption(String key) {
        this.key = key;
    }

    /** @return the caption's translation key */
    public String key() {
        return key;
    }

    /** @return whether a hologram of a contact is drawn above the caption */
    public boolean drawsContact() {
        return this == CLASS || this == SHAPE;
    }

    /**
     * @param reportPresent whether this seat holds a Science report
     * @param designationHeld whether that report names a designation (its firing solution)
     * @param selectedContact whether that report holds the designated contact
     * @param shapeShown whether the contact's disclosed shell may be drawn
     *     ({@code HullSilhouetteClientState.shown})
     * @return what the viewport shows
     */
    public static TargetViewportCaption of(boolean reportPresent, boolean designationHeld, boolean selectedContact,
            boolean shapeShown) {
        if (!reportPresent) {
            return NO_PICTURE;
        }
        if (selectedContact) {
            return shapeShown ? SHAPE : CLASS;
        }
        return designationHeld ? LOST : NONE;
    }
}
