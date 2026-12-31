package dev.voidcraft.model.tractor;

/**
 * Why a tractor engage was refused or a link ended (ADR-0072, plan section 5).
 *
 * <p>Every refusal and every break is named, and the same code is what {@code inspect tractor}
 * prints, what the causal journal records and what an alert is raised for: a crew that lost a tow
 * learns whether a hull crossed the beam, the target's shield came up, or the emitter cooked.
 *
 * <p>Two codes are not faults at all — {@link #RELEASED_BY_CREW} and {@link #PUSHED_CLEAR} end a
 * link the way it was meant to end — and {@link #isFault()} says so, which is what keeps a deliberate
 * release off the {@code TRACTOR_LOST} alert.
 *
 * <p><b>Declaration order is wire order</b>: the journal and the Tactical readiness row carry an ordinal,
 * so a new code is appended, never inserted.
 */
public enum TractorFaultCode {

    /**
     * The command did not come from the server: only a command the station pipeline admitted, or a
     * server-origin call, may move an emitter. A client never commands one directly.
     */
    UNAUTHORIZED_ORIGIN(true, false, true),

    /** The named component is not a tractor emitter aboard this ship. */
    NO_EMITTER(true, true, true),

    /** The emitter is inoperative. */
    EMITTER_OFFLINE(true, true, true),

    /** The emitter is destroyed, or its block was removed. */
    EMITTER_DESTROYED(true, true, true),

    /** A designated engage, and the seat has nothing designated it can still see. */
    NO_DESIGNATION(true, false, true),

    /** A designated engage, and the seat holds no guiding lock on its designation. */
    NO_LOCK(true, false, true),

    /** The engage would grab this ship itself. */
    SELF_TARGET(true, false, true),

    /** The ship, or the server, already holds as many links as it may. */
    LINK_CAP(true, false, true),

    /** The target is beyond range (engage), or beyond the break range (link). */
    OUT_OF_RANGE(true, true, true),

    /** The target is outside the engage cone (engage), or the wider hold cone (link). */
    OUT_OF_ARC(true, true, true),

    /** The firing ship's own hull is on the line. */
    OWN_HULL_OCCLUDED(true, true, true),

    /** Another ship's hull, or a third party's holding shield face, is on the line. */
    LINE_OCCLUDED(true, true, true),

    /** The target's own shield face the beam enters is up. Shields block a tractor; they do not resist it. */
    TARGET_SHIELDED(true, true, true),

    /** Nothing solid lies on the line within range: a decoy, a stale estimate, or empty space. */
    NO_HULL_ON_LINE(true, false, true),

    /** The server's protection policy refuses this interaction with the target. */
    TARGET_PROTECTED(true, false, true),

    /** The target has pulled against the beam past its strain limit. */
    OVERSTRAINED(false, true, true),

    /** The emitter has been under-served for longer than the tuning's grace. */
    POWER_LOST(true, true, true),

    /** The emitter's heat reached its trip. */
    EMITTER_OVERHEATED(true, true, true),

    /** The latched cell was destroyed and nothing of the target lies near it on the line. */
    ATTACHMENT_LOST(false, true, true),

    /** The target left the active set: retired, suspended, fenced, or moved dimension. */
    TARGET_GONE(false, true, true),

    /** This ship itself went through a lifecycle fence. */
    SOURCE_LIFECYCLE(false, true, true),

    /** One of the two ships has had no physics view for longer than the grace. */
    VIEW_LOST(false, true, true),

    /** A spring input or output was not a finite number. */
    NUMERIC_FAULT(false, true, true),

    /** The crew let go. Not a fault. */
    RELEASED_BY_CREW(false, true, false),

    /** A push reached its release length and let go. Not a fault. */
    PUSHED_CLEAR(false, true, false),

    /**
     * DOCK was asked of a ship that offers no dock point this emitter can lead a craft to: it has no
     * hangar bay a craft can be recovered into (ADR-0081 D3). Appended, so every earlier ordinal holds.
     */
    NO_DOCK_POINT(true, false, true),

    /** DOCK was asked for a hull that does not fit the dock point's bay (ADR-0081 D3). */
    DOCK_UNFIT(true, false, true),

    /**
     * Tractor v2's "Can't hold her": the hull strained a beam of this ship off a second time within
     * {@link TractorTuning#CANT_HOLD_TICKS}. Automatic re-latch does not answer it. Appended, so every earlier
     * ordinal holds.
     */
    CANT_HOLD(false, true, true),

    /**
     * Tractor v2's heat rotation: a beam past {@link TractorTuning#ROTATE_HEAT} handed its share to a fresh emitter of
     * its group, both held for {@link TractorTuning#ROTATE_OVERLAP_TICKS}, and it let go. Not a fault. Appended.
     */
    HANDOVER(false, true, false),

    /**
     * Tractor v2's auto catch: the listed ship is not her own crew's (owner's question 5), so she is never caught by
     * herself. A crew can still press a key to take her.
     */
    CATCH_CONSENT(true, false, true),

    /** Tractor v2: the auto catch list already names {@code TractorShipSettings.MAXIMUM_CATCHES} ships. */
    CATCH_LIST_FULL(true, false, true);

    private final boolean refusesEngage;
    private final boolean breaksLink;
    private final boolean fault;

    TractorFaultCode(boolean refusesEngage, boolean breaksLink, boolean fault) {
        this.refusesEngage = refusesEngage;
        this.breaksLink = breaksLink;
        this.fault = fault;
    }

    /** @return whether this code can refuse an engage request */
    public boolean refusesEngage() {
        return refusesEngage;
    }

    /** @return whether this code can end a latched link */
    public boolean breaksLink() {
        return breaksLink;
    }

    /** @return false for the two ways a link is meant to end */
    public boolean isFault() {
        return fault;
    }
}
