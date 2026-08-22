package dev.voidcraft.model.sensor;

/**
 * Why a knowledge query or update was refused.
 *
 * <p>Every reason here is deliberately uninformative about what exists. ADR-0002 merged target
 * existence and sensor entitlement into one reason for exactly this: an attacker who can tell
 * "no such contact" from "not yours" can enumerate the contacts of every other observer by
 * guessing tokens, which turns the confidentiality boundary into a directory service.
 */
public enum KnowledgeRefusal {

    /** The caller is not the observer whose knowledge this is, or the token names nothing. */
    CONTACT_UNAVAILABLE,

    /** The caller asked for a field their tier or role has not earned. */
    NOT_DISCLOSED,

    /** Too many queries this tick. */
    RATE_LIMITED,

    /** The caller's observer is not registered. */
    NO_SUCH_OBSERVER,

    /** The observer already holds its maximum number of contacts. */
    CONTACT_BUDGET_FULL,

    /** The query named a version older than the observer's acknowledged baseline. */
    STALE_VERSION,

    /** The query was structurally invalid: bad counts, bad ranges, or an unknown field. */
    MALFORMED
}
