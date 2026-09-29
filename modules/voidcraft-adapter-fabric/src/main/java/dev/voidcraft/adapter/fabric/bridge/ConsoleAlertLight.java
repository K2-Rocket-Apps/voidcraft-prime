package dev.voidcraft.adapter.fabric.bridge;

import java.util.OptionalInt;

/**
 * When a console's alert light is written into its block state (Issue #279): on a real, lasting change,
 * and not otherwise.
 *
 * <p>The light is a block-state property, so every write re-meshes the chunk section the console stands in
 * for every client that can see it, and on a capital hull a section holds a great deal. The level it shows
 * is already steady at its source, since ADR-0068 D8 holds a caution back until it lasts. What was left was
 * the console's own answer when it could not read a level at all: a tick in which its binding or its status
 * came back empty turned the light off, and the next tick turned it back on. That is two writes per console
 * for nothing that happened to the ship. So a level that can be read is shown at once, and a light is put out
 * only once nothing has been readable for {@value #DARK_AFTER_TICKS} ticks.
 */
public final class ConsoleAlertLight {

    /** How long a console must have had no level to show before its light goes out. */
    public static final int DARK_AFTER_TICKS = 40;

    /** The highest level the block state holds. */
    static final int MAX_LEVEL = 3;

    private int shown = -1;
    private long unreadableSince = Long.MIN_VALUE;

    /**
     * One tick's reading.
     *
     * @param level the ship's alert level, empty when the console could read none this tick
     * @param now the game time
     * @return the level to write into the block state this tick, empty when nothing is to be written
     */
    public OptionalInt observe(OptionalInt level, long now) {
        if (level.isPresent()) {
            unreadableSince = Long.MIN_VALUE;
            int clamped = Math.max(0, Math.min(MAX_LEVEL, level.getAsInt()));
            if (clamped == shown) {
                return OptionalInt.empty();
            }
            shown = clamped;
            return OptionalInt.of(clamped);
        }
        if (unreadableSince == Long.MIN_VALUE) {
            unreadableSince = now;
        }
        if (shown == 0 || now - unreadableSince < DARK_AFTER_TICKS) {
            return OptionalInt.empty();
        }
        shown = 0;
        return OptionalInt.of(0);
    }
}
