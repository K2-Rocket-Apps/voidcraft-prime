package dev.voidcraft.adapter.fabric.profile;

import java.util.function.Consumer;

/**
 * Where a save inside a server tick has got to, for the slow-tick log ({@code -Dvoidcraft.slowTickLog}): the save's
 * mixins report the end of each part (the players, a level's saved data, its chunks, its entities, {@code level.dat})
 * and nothing listens unless that log is on. Measurement only; it changes nothing the save does. Server thread only.
 */
public final class SavePhases {

    private static volatile Consumer<String> listener;

    private SavePhases() {
    }

    /**
     * @param parts told the name of each part as it ends, or {@code null} to stop listening
     */
    public static void listen(Consumer<String> parts) {
        listener = parts;
    }

    /** @return whether anything listens, so a part's name need not be built otherwise */
    public static boolean listening() {
        return listener != null;
    }

    /**
     * @param part the part of the save that has just ended
     */
    public static void reached(String part) {
        Consumer<String> parts = listener;
        if (parts != null) {
            parts.accept(part);
        }
    }
}
