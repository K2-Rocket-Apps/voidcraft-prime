package dev.voidcraft.client.lumen.ui;

import java.util.Locale;

/**
 * What the computer is doing, for the indicator in the Computer Station's header and the overlay's (Issue #526), read
 * from what the client already knows: whether push-to-talk is recording or transcribing, whether an agent turn is
 * running, whether a tool call is waiting for the ship's answer, and whether a reply is being spoken.
 *
 * <p>One state at a time, in this order of precedence: hearing the player comes first, then a command in flight, then
 * the voice, then thinking. A reply spoken while the turn goes on reads as speaking, because that is what the player
 * hears.
 */
public enum ComputerActivity {
    /** Nothing in progress. */
    IDLE,
    /** Push-to-talk is recording, or what it heard is being transcribed. */
    LISTENING,
    /** An agent turn is running and waiting on the model. */
    THINKING,
    /** A tool call has gone to the ship and is waiting for its answer. */
    EXECUTING,
    /** A reply is being spoken. */
    SPEAKING;

    /**
     * @param listening whether push-to-talk is recording
     * @param transcribing whether what it recorded is being transcribed
     * @param busy whether an agent turn is running
     * @param executing whether a tool call is waiting for the ship's answer
     * @param speaking whether a reply is being spoken
     * @return the one state to show
     */
    public static ComputerActivity of(boolean listening, boolean transcribing, boolean busy, boolean executing,
            boolean speaking) {
        if (listening || transcribing) {
            return LISTENING;
        }
        if (executing) {
            return EXECUTING;
        }
        if (speaking) {
            return SPEAKING;
        }
        return busy ? THINKING : IDLE;
    }

    /** @return its translation key */
    public String key() {
        return "screen.voidcraft.lumen.activity." + name().toLowerCase(Locale.ROOT);
    }
}
