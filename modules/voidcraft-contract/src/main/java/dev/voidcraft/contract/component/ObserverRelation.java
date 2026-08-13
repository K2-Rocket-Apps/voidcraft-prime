package dev.voidcraft.contract.component;

/**
 * The observer's relationship to a ship, for component disclosure.
 *
 * <p>Issue #9 needs this distinction to prove that enemy component details are not generically
 * replicated. The richer per-observer contact model is Issue #34's.
 */
public enum ObserverRelation {

    /** The observer owns or crews the ship; they may see core component state. */
    OWNER,

    /** The observer is allied; they may see the same core state as an owner for this issue. */
    ALLIED,

    /** The observer is not entitled; component details are omitted entirely. */
    UNAUTHORIZED
}
