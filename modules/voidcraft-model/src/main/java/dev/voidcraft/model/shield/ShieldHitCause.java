package dev.voidcraft.model.shield;

/**
 * Why an authoritative shield hit was resolved.
 *
 * <p>Ordinals are append-only. This issue records classification provenance; weapon families and
 * absorption arithmetic are later issues.
 */
public enum ShieldHitCause {

    /** An authoritative server-side interaction with a world-space impact. */
    AUTHORITATIVE_IMPACT,

    /** A fixture or golden test installed a classified hit. */
    FIXTURE
}
