package dev.voidcraft.model.navigation;

/**
 * How much of one feature a survey sees (ADR-0169 D4). Knowledge is never perfect: a concealed feature is
 * disclosed as uncertain, and a hidden one not at all, so "none detected" is never "none".
 *
 * <p><b>Append-only.</b>
 */
public enum Concealment {

    /** A survey sees it exactly: its kind, label and severity. */
    NONE,

    /** A survey sees that something of this category is there, and nothing more. */
    PARTIAL,

    /** No survey sees it. Only the server's truth holds it; nothing discloses it. */
    HIDDEN
}
