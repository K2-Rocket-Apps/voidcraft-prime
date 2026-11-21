package dev.voidcraft.model.navigation;

/**
 * What an observer is told about one field (ADR-0169 D4): nothing, that something is there, or what it is.
 *
 * <p>An {@link #UNKNOWN} field carries no value and an {@link #UNCERTAIN} one no more than its category, so neither
 * can be read back into the truth it stands for. <b>Append-only.</b>
 */
public enum KnowledgeState {

    /** Not known: the destination is not surveyed, or the field is hidden. */
    UNKNOWN,

    /** Suspected: something of this category is there; what it is, is not known. */
    UNCERTAIN,

    /** Known as surveyed. */
    KNOWN
}
