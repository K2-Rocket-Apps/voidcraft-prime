package dev.voidcraft.client.warp;

import java.util.function.Consumer;
import java.util.function.Predicate;

/** Finite sounds that belong to the listener's current crew. */
public final class WarpCrewSounds<S> {

    public void heard(S sound, Predicate<S> playing, Consumer<S> stop) {
    }

    public void clear(Consumer<S> stop) {
    }
}
