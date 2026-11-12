package dev.voidcraft.model.combat;

/** Which of ADR-0121 D3's two rules destroyed a ship. */
public enum DestructionKind {

    /** Every generator she ever fielded is destroyed, inoperative or gone. */
    CORE_LOSS,

    /** Her hull has lost at least the structural threshold of the most blocks it ever held. */
    STRUCTURAL
}
