package dev.voidcraft.client.warp;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.function.Consumer;
import java.util.function.Predicate;

/** Finite sounds that belong to the listener's current crew. */
public final class WarpCrewSounds<S> {

    private static final int LIMIT = 32;
    private final Deque<S> active = new ArrayDeque<>();

    /** Keep only sounds the manager still owns. Bound the list even if they all keep playing. */
    public void heard(S sound, Predicate<S> playing, Consumer<S> stop) {
        active.removeIf(playing.negate());
        if (active.size() == LIMIT) {
            stop.accept(active.removeFirst());
        }
        active.addLast(sound);
    }

    /** Stop this crew's sounds once, leaving exterior events alone. */
    public void clear(Consumer<S> stop) {
        while (!active.isEmpty()) {
            stop.accept(active.removeFirst());
        }
    }
}
