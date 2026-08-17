package dev.voidcraft.model.station;

/**
 * What happened when an operator tried to sit down at a physical console.
 *
 * <p>The point of naming all five is that four of them used to be the same observable event —
 * right-click, nothing opens. A console that is not bound, a console whose ship has gone, a
 * session the protocol refused, and a lease someone else holds are four different problems with
 * four different fixes.
 */
public enum StationSeatDisposition {

    /** The operator holds a session and the station's control lease; the menu should open. */
    SEATED(true),

    /**
     * This console is not bound to a station, so there is nothing to seat anyone at.
     *
     * <p>{@link StationBindingDiagnosis} says why the binding did not happen.
     */
    NOT_BOUND(false),

    /** The console is bound, but no active ship owns its block right now. */
    NO_OWNING_SHIP(false),

    /** The station protocol refused to open the session; the fault code says why. */
    SESSION_REFUSED(false),

    /** The session opened but the control lease was refused; the fault code says why. */
    LEASE_REFUSED(false);

    private final boolean seated;

    StationSeatDisposition(boolean seated) {
        this.seated = seated;
    }

    /**
     * Whether the operator ended up seated.
     *
     * @return true only for {@link #SEATED}
     */
    public boolean isSeated() {
        return seated;
    }
}
