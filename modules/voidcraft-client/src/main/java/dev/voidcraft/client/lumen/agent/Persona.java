package dev.voidcraft.client.lumen.agent;

import java.util.Locale;
import java.util.Objects;

/**
 * How Lumen speaks to one player (ADR-0136 D12): kept on their own machine, never sent to the server, and sent to a
 * model only as part of the system prompt. It changes the voice of the answers, never what the computer may do.
 *
 * @param name what the computer calls itself, at most {@value #MAX_NAME_CHARS} characters
 * @param tone how it speaks
 * @param address how it addresses the player, such as "Captain", at most {@value #MAX_NAME_CHARS} characters; empty for
 *     no form of address
 * @param notes the player's own standing instructions ("use metric", "be brief"), at most {@value #MAX_NOTES_CHARS}
 *     characters
 */
public record Persona(String name, Tone tone, String address, String notes) {

    /** The longest name or form of address. */
    public static final int MAX_NAME_CHARS = 24;

    /** The longest standing instructions. */
    public static final int MAX_NOTES_CHARS = 400;

    /** The default persona. */
    public static final Persona DEFAULT = new Persona("Lumen", Tone.CALM, "", "");

    /** How the computer speaks. */
    public enum Tone {
        /** Measured and precise, like a starship's computer. */
        CALM,
        /** Warm and conversational. */
        FRIENDLY,
        /** As few words as possible. */
        TERSE,
        /** Formal naval register. */
        FORMAL;

        String instruction() {
            return switch (this) {
                case CALM -> "Speak calmly and precisely, like a starship's computer.";
                case FRIENDLY -> "Be warm and conversational, but stay brief.";
                case TERSE -> "Use as few words as possible: report, confirm, done.";
                case FORMAL -> "Use a formal naval register.";
            };
        }

        /** @return its name in lower case, for settings files */
        public String id() {
            return name().toLowerCase(Locale.ROOT);
        }
    }

    public Persona {
        Objects.requireNonNull(tone, "tone");
        name = clean(name, MAX_NAME_CHARS);
        address = clean(address, MAX_NAME_CHARS);
        notes = clean(notes, MAX_NOTES_CHARS);
        if (name.isBlank()) {
            name = "Lumen";
        }
    }

    /** Strips control characters and caps the length: this text goes into a prompt. */
    private static String clean(String text, int max) {
        String cleaned = Objects.requireNonNull(text, "text").replaceAll("\\p{Cntrl}", " ").strip();
        return cleaned.length() > max ? cleaned.substring(0, max) : cleaned;
    }
}
