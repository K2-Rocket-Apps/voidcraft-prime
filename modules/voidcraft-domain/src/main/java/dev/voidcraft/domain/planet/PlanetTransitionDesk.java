package dev.voidcraft.domain.planet;

import dev.voidcraft.domain.planet.PlanetTransitionRequests.Answer;
import dev.voidcraft.domain.planet.PlanetTransitionRequests.Ask;
import dev.voidcraft.model.planet.PlanetTransition;
import dev.voidcraft.model.ship.ShipKey;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * Issue #41, ADR-0170 D3: the queue of accepted requests behind the one transfer in flight, and replay detection.
 * At most one request a ship and {@link PlanetTransition#MAX_QUEUED} in all; a request key already answered is
 * answered again the same way, so a replayed press can never queue a second crossing. Not durable: a request that
 * has not begun a transfer is withdrawn by a restart, and its crew is told so on their next sight of the ship.
 * Owner thread only.
 */
public final class PlanetTransitionDesk {
    /** Answers remembered for replay detection. */
    public static final int REMEMBERED = 256;

    /** An accepted request and the request number its crew is told. */
    public record Entry(long number, Ask ask) { }

    private final Deque<Entry> queue = new ArrayDeque<>();
    private final LinkedHashMap<String, Answer> answered = new LinkedHashMap<>(16, 0.75f, false) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, Answer> eldest) { return size() > REMEMBERED; }
    };
    private long numbers;

    /** The earlier answer to this key, marked as a duplicate. */
    public Optional<Answer> replay(String key) {
        Answer earlier = answered.get(Objects.requireNonNull(key, "key"));
        return earlier == null ? Optional.empty()
                : Optional.of(new Answer(earlier.refusal(), true, positionOf(key), earlier.detail()));
    }

    /**
     * Records an answer for replay; an accepted request to enter or leave orbit is queued at the back and its number
     * returned (a cancel is answered, never queued).
     */
    public long record(Ask ask, Answer answer) {
        long number = 0;
        if (answer.accepted() && ask.intent() != PlanetTransition.Intent.CANCEL) {
            number = ++numbers;
            queue.addLast(new Entry(number, ask));
        }
        answered.put(ask.key(), answer);
        return number;
    }

    /**
     * Remembers an accepted request that does not wait in the queue (ADR-0181: an orbit entry is flown, and only its
     * crossing takes the transfer slot), numbering it as the queue would, so a replay answers the same.
     *
     * @param ask the request
     * @param answer the accepted answer
     * @return the request's number
     */
    public long recordUnqueued(Ask ask, Answer answer) {
        Objects.requireNonNull(ask, "ask");
        if (!Objects.requireNonNull(answer, "answer").accepted()) {
            throw new IllegalArgumentException("only an accepted request is numbered");
        }
        answered.put(ask.key(), answer);
        return ++numbers;
    }

    /** Replaces a remembered answer, when a queued request is refused at its turn: a replay then says so. */
    public void amend(String key, Answer answer) {
        Objects.requireNonNull(answer, "answer");
        if (answered.containsKey(Objects.requireNonNull(key, "key"))) { answered.put(key, answer); }
    }

    public boolean queued(ShipKey ship) {
        return queue.stream().anyMatch(e -> e.ask().ship().ship().equals(ship));
    }

    public int size() { return queue.size(); }

    /** 1-based place in the queue, or 0. */
    public int position(ShipKey ship) {
        int i = 0;
        for (Entry entry : queue) {
            i++;
            if (entry.ask().ship().ship().equals(ship)) { return i; }
        }
        return 0;
    }

    private int positionOf(String key) {
        int i = 0;
        for (Entry entry : queue) {
            i++;
            if (entry.ask().key().equals(key)) { return i; }
        }
        return 0;
    }

    public Optional<Entry> head() { return Optional.ofNullable(queue.peekFirst()); }

    public Optional<Entry> poll() { return Optional.ofNullable(queue.pollFirst()); }

    /** Withdraws a ship's queued request. */
    public Optional<Entry> withdraw(ShipKey ship) {
        for (Entry entry : List.copyOf(queue)) {
            if (entry.ask().ship().ship().equals(ship)) {
                queue.remove(entry);
                return Optional.of(entry);
            }
        }
        return Optional.empty();
    }

    public List<Entry> entries() { return List.copyOf(new ArrayList<>(queue)); }
}
