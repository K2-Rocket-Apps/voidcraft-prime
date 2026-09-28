package dev.voidcraft.adapter.fabric.bridge;

import dev.voidcraft.model.station.SessionKey;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * Which of a ship's reactors — or sensor arrays — one Engineering or Science console commands, and
 * whether its next command goes to all of them (Issue #272, ADR-0071).
 *
 * <p>Held on the server, per console, and nowhere else: a key press asks for the next or previous
 * one, or for "apply to all" to be switched, by button id, and the console reports the selection back
 * through its synced status. The client never names a component. The selection is a component key, so
 * it follows its reactor when another is added or lost; when the selected one is gone the console
 * falls back to the first, which is what "the primary reactor" meant before a ship could have two.
 *
 * <p><b>Apply to all is bounded.</b> A command for all of them is one ordinary station command per
 * component, queued here and submitted {@value #APPLY_PER_TICK} a tick — under the station bus's own
 * eight-per-session rate limit, so a fleet-sized power plant is not refused for arriving at once — and
 * never more than {@value #MAXIMUM_QUEUED} queued. Each still passes the whole pipeline, and each is
 * answered on its own. Leaving the console forgets what that seat had queued.
 *
 * <p>Single-threaded by contract: the server game thread owns an instance.
 */
public final class ConsoleSelection {

    /** How many queued commands one console submits a tick. */
    public static final int APPLY_PER_TICK = 4;

    /** The most commands one console holds queued. */
    public static final int MAXIMUM_QUEUED = 64;

    private long selected;
    private boolean applyAll;
    private final Deque<Pending> queue = new ArrayDeque<>();

    /**
     * The component a single command goes to.
     *
     * @param keys the ship's components of this kind, in their stable order
     * @return the selected one while it exists, the first otherwise, empty when there are none
     */
    public Optional<Long> selected(List<Long> keys) {
        Objects.requireNonNull(keys, "keys");
        if (keys.isEmpty()) {
            return Optional.empty();
        }
        return Optional.of(keys.contains(selected) ? selected : keys.get(0));
    }

    /**
     * Where the selection sits, for the console's status line.
     *
     * @param keys the ship's components of this kind
     * @return 1-based, 0 when there are none
     */
    public int index(List<Long> keys) {
        return selected(keys).map(key -> keys.indexOf(key) + 1).orElse(0);
    }

    /**
     * Moves the selection, wrapping at either end.
     *
     * @param keys the ship's components of this kind
     * @param delta +1 for the next, -1 for the previous
     */
    public void step(List<Long> keys, int delta) {
        Optional<Long> current = selected(keys);
        if (current.isEmpty()) {
            return;
        }
        int size = keys.size();
        int next = Math.floorMod(keys.indexOf(current.get()) + delta, size);
        selected = keys.get(next);
    }

    /** Switches whether the next command goes to every component or to the selected one. */
    public void toggleApplyAll() {
        applyAll = !applyAll;
    }

    /** @return whether the next command goes to every component */
    public boolean applyAll() {
        return applyAll;
    }

    /**
     * The components one command goes to.
     *
     * @param keys the ship's components of this kind
     * @return every one when applying to all, otherwise the selected one; never more than
     *     {@value #MAXIMUM_QUEUED}
     */
    public List<Long> targets(List<Long> keys) {
        if (!applyAll) {
            return selected(keys).map(List::of).orElse(List.of());
        }
        return List.copyOf(keys.subList(0, Math.min(keys.size(), MAXIMUM_QUEUED)));
    }

    /**
     * Queues one command for every component it names.
     *
     * @param session the pressing seat
     * @param buttonId the command key pressed
     * @param components where it goes
     * @return false when the queue has no room for all of them, in which case none is queued
     */
    public boolean enqueue(SessionKey session, int buttonId, List<Long> components) {
        Objects.requireNonNull(session, "session");
        Objects.requireNonNull(components, "components");
        if (queue.size() + components.size() > MAXIMUM_QUEUED) {
            return false;
        }
        for (long component : components) {
            queue.addLast(new Pending(session, buttonId, component));
        }
        return true;
    }

    /**
     * Takes this tick's share of the queue.
     *
     * @return at most {@value #APPLY_PER_TICK} commands, oldest first
     */
    public List<Pending> drain() {
        List<Pending> out = new ArrayList<>(Math.min(APPLY_PER_TICK, queue.size()));
        while (out.size() < APPLY_PER_TICK && !queue.isEmpty()) {
            out.add(queue.pollFirst());
        }
        return out;
    }

    /**
     * Forgets what one seat had queued, when it leaves the console.
     *
     * @param session the departing seat
     */
    public void forget(SessionKey session) {
        queue.removeIf(pending -> pending.session().equals(session));
    }

    /** @return how many commands are still queued */
    public int pending() {
        return queue.size();
    }

    /**
     * One queued command.
     *
     * @param session the seat that pressed it
     * @param buttonId the key it pressed
     * @param component the component it goes to
     */
    public record Pending(SessionKey session, int buttonId, long component) {

        public Pending {
            Objects.requireNonNull(session, "session");
        }
    }
}
