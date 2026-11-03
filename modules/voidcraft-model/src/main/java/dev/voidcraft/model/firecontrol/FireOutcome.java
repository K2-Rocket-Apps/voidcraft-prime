package dev.voidcraft.model.firecontrol;

/**
 * What became of one press of a Tactical seat's fire or launch key, as the server resolved it.
 *
 * <p>Every value is decided from committed server state (ADR-0067): a station refusal, a weapon or
 * launcher refusal, the shot's resolved geometry, or the damage pipeline's committed plan. None is
 * inferred from anything a client drew.
 */
public enum FireOutcome {
    /** Nothing was fired: the press was refused, and {@link FireRefusal} says why. */
    REFUSED,
    /** The shot struck a ship and its damage has not resolved yet. */
    FIRED,
    /** A round left its launcher and is in flight. */
    LAUNCHED,
    /** The shot or round struck a shield face, which absorbed all of it that reached the face. */
    HIT_SHIELD,
    /** The shot or round reached a hull: through a face that gave way, or where there was none. */
    HIT_HULL,
    /** The shot struck the firing ship's own hull first. */
    HIT_OWN_HULL,
    /** The shot's whole line was clear of every hull and field; it went to its maximum range. */
    MISS,
    /**
     * The shot or round struck a ship the server's damage claims do not let this seat's actor
     * damage, so nothing on it changed: not its shield, not its hull.
     */
    NOT_AUTHORISED,
    /** The shot was paid for but could not be resolved, for example the mount was lost first. */
    UNRESOLVED,
    /** A round met a hull before its warhead armed, and stopped there without detonating. */
    DUD,
    /** A round was destroyed in flight by point defense. */
    INTERCEPTED,
    /** A round reached the end of its range without meeting anything. */
    EXPIRED,
    /** A shot or armed round ended at an ordinary world block. */
    HIT_WORLD_BLOCK,
    /** An energy shot was stopped by the living bodies on its line before it reached anything else (ADR-0149). */
    HIT_PERSONNEL;

    /** @return whether this outcome can still change: a shot or round whose end is not known yet */
    public boolean interim() {
        return this == FIRED || this == LAUNCHED;
    }
}
