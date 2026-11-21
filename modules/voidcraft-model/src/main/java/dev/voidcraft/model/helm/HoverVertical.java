package dev.voidcraft.model.helm;

/**
 * How hover's Up and Down keys fly a ship vertically (ADR-0064 Amendment 1).
 *
 * <p>The Helm keeps one of these for the ship, as it keeps the throttle lever: a relieving pilot finds it where the
 * last one left it. Both modes hold her altitude when Up and Down are released, keep her level and carry her weight;
 * they differ only in what a held key asks for.
 *
 * <p>Every Helm starts {@link #FINE}, so every hull flies as it did before; the three Endeavours' fit-out sets theirs
 * {@link #FULL}, and any pilot may switch either way with the Helm's FINE HOVER key.
 */
public enum HoverVertical {

    /**
     * Up and Down ask for everything her lift (and, braking or sinking, her downward thrust) can give, scaled by the
     * throttle, toward the Helm's admitted speed envelope ({@link FlightController#FULL_CLIMB_METRES_PER_SECOND}).
     * What the Endeavours fly.
     */
    FULL,

    /**
     * Up and Down fly a steady {@link FlightController#HOVER_CLIMB_METRES_PER_SECOND} (scaled by the throttle): the
     * precise hover for landing and positioning, the law the autopilot plans on, and what every Helm starts at.
     */
    FINE;

    /** @return the other mode */
    public HoverVertical toggled() {
        return this == FULL ? FINE : FULL;
    }
}
