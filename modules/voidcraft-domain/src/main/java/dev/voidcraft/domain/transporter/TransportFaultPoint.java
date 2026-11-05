package dev.voidcraft.domain.transporter;

/**
 * The points of an operation where a crash is injected to prove recovery (plan section 19.6). Production installs no
 * hook; a test or the developer-only {@code voidcraft.transporter.faultPause} property does.
 */
public enum TransportFaultPoint {
    /** Just after the intent was appended, before the journal said it was durable. */
    BEFORE_INTENT_ACK,
    /** The tick the intent was found durable. */
    AFTER_INTENT_ACK,
    /** In P8, the commit marker set, before the adapter moved the passenger. */
    BEFORE_RELOCATE,
    /** In P8, after the move, before its {@code Committed} record was appended. */
    AFTER_RELOCATE_BEFORE_COMMITTED,
    /** In P8, after the {@code Committed} record was appended. */
    AFTER_COMMITTED
}
