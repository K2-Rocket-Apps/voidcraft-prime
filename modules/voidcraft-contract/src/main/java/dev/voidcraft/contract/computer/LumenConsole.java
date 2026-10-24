package dev.voidcraft.contract.computer;

import java.nio.charset.StandardCharsets;
import java.util.Objects;

/**
 * Who has one console's controls, as the ship's computer sees them (ADR-0140 D3): what the model is told so it knows
 * which consoles it can work through without asking, and what the Computer Station shows beside the conversation.
 *
 * <p>It names a console role and a state word; a crew member is named only by the player name every crew member
 * aboard already sees at that console, and only when one sits there.
 *
 * @param console the console's role path, such as {@code helm}
 * @param state who has it: {@code FREE}, {@code COMPUTER}, {@code CREWED}, {@code AUTOMATION}, {@code CAPTAIN} or
 *     {@code LOCKED}
 * @param holder the crew member at it when {@code CREWED}, empty otherwise
 */
public record LumenConsole(String console, String state, String holder) {

    /** The longest console or state word, in characters. */
    public static final int MAX_WORD_CHARS = 32;

    /** The longest holder name, in UTF-8 bytes. */
    public static final int MAX_HOLDER_BYTES = 64;

    /** The most consoles one catalog lists. */
    public static final int MAX_CONSOLES = 12;

    public LumenConsole {
        Objects.requireNonNull(console, "console");
        Objects.requireNonNull(state, "state");
        Objects.requireNonNull(holder, "holder");
        if (console.isEmpty() || console.length() > MAX_WORD_CHARS || state.isEmpty()
                || state.length() > MAX_WORD_CHARS) {
            throw new IllegalArgumentException("console word out of range");
        }
        if (holder.getBytes(StandardCharsets.UTF_8).length > MAX_HOLDER_BYTES) {
            throw new IllegalArgumentException("holder name too long");
        }
    }
}
