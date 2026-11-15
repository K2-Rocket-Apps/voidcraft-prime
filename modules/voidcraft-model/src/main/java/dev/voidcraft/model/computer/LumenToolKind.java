package dev.voidcraft.model.computer;

/** What a ship computer tool does (ADR-0136 D5). */
public enum LumenToolKind {

    /** Reads what the caller's own seat is already told; changes nothing. */
    READ,

    /** Asks for exactly one registered station command, decided by the station pipeline like a key press. */
    ACTION
}
