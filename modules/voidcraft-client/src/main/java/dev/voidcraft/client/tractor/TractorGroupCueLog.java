package dev.voidcraft.client.tractor;

import dev.voidcraft.model.tractor.TractorGroupCue;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.Iterator;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Consumer;

/**
 * The tractor group events a client has been told (tractor v2): the newest {@value #CAPACITY}, in arrival order,
 * and the listeners that cut on them (the live cinematic's picker, the {@code =} movie's director, the console).
 *
 * <p>Client-thread confined; no Minecraft types. A listener that throws is skipped for that cue, never
 * unsubscribed and never allowed to stop the others.
 */
public final class TractorGroupCueLog {

    /** How many cues are kept. */
    public static final int CAPACITY = 64;

    private final Deque<Heard> recent = new ArrayDeque<>(CAPACITY);
    private final List<Consumer<Heard>> listeners = new CopyOnWriteArrayList<>();

    /**
     * Subscribes to every cue from now on.
     *
     * @param listener the listener
     * @return a handle that unsubscribes it
     */
    public Runnable subscribe(Consumer<Heard> listener) {
        Objects.requireNonNull(listener, "listener");
        listeners.add(listener);
        return () -> listeners.remove(listener);
    }

    /**
     * Takes one cue and tells every listener.
     *
     * @param cue the cue
     * @param clientTick the client tick it arrived on
     */
    public void accept(TractorGroupCue cue, long clientTick) {
        Objects.requireNonNull(cue, "cue");
        Heard heard = new Heard(cue, clientTick);
        if (recent.size() >= CAPACITY) {
            recent.removeFirst();
        }
        recent.addLast(heard);
        for (Consumer<Heard> listener : listeners) {
            try {
                listener.accept(heard);
            } catch (RuntimeException ignored) {
                // one broken listener must not take the cinematic or the console down with it
            }
        }
    }

    /** @return the kept cues, oldest first */
    public List<Heard> recent() {
        return new ArrayList<>(recent);
    }

    /**
     * The newest cue about one ship (as source or target) within a window.
     *
     * @param shipId the ship's Valkyrien Skies id
     * @param clientTick now
     * @param windowTicks how far back to look
     * @return the cue, or empty
     */
    public Optional<Heard> lastFor(long shipId, long clientTick, long windowTicks) {
        Iterator<Heard> newestFirst = recent.descendingIterator();
        while (newestFirst.hasNext()) {
            Heard heard = newestFirst.next();
            if (clientTick - heard.clientTick() > windowTicks) {
                return Optional.empty();
            }
            if (heard.cue().sourceId() == shipId || heard.cue().targetId() == shipId) {
                return Optional.of(heard);
            }
        }
        return Optional.empty();
    }

    /** Forgets every cue, as on a join or a disconnect. Listeners stay. */
    public void reset() {
        recent.clear();
    }

    /**
     * One cue with the client tick it arrived on.
     *
     * @param cue the cue
     * @param clientTick the client tick it arrived on
     */
    public record Heard(TractorGroupCue cue, long clientTick) {

        public Heard {
            Objects.requireNonNull(cue, "cue");
        }
    }
}
