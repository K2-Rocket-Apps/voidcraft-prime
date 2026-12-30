package dev.voidcraft.domain.targeting;

import dev.voidcraft.model.sensor.ContactToken;
import dev.voidcraft.model.sensor.ObserverId;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/**
 * What each observer currently has designated.
 *
 * <p>One designation per observer, replaced rather than accumulated: a Tactical officer is aiming
 * at one thing, and a stack of past designations would be a queue nobody asked for. The registry
 * holds no solution — only the designation — so a designation that has gone stale, been decayed
 * away, or lost its entitlement produces a refusal the next time it is solved rather than a
 * cached answer that outlives the knowledge behind it.
 *
 * <p>Bounded by the observer set: an entry exists only for an observer who designated something,
 * and {@link #clear} drops it when the seat is given up.
 *
 * <p><b>Tracks</b> (ADR-0106). Beside its one designation a seat may hold a short list of other contacts it
 * tracks: the ones ENGAGE ALL is fighting or return fire is answering. Every tracked contact is fed a
 * fire-control lock as the designation is, so a torpedo at any of them steers by a lock of its own, and a spread
 * press fires at all of them. The list is replaced, never accumulated, and holds at most {@link #MAX_TRACKS}.
 */
public final class TargetDesignationRegistry {

    /** The most contacts one seat tracks beside its designation (ADR-0106). */
    public static final int MAX_TRACKS = dev.voidcraft.model.station.CommandPayload.TargetTracksPayload.MAX_TRACKS;

    private final Map<ObserverId, TargetDesignation> designations = new LinkedHashMap<>();
    private final Map<ObserverId, List<ContactToken>> tracks = new LinkedHashMap<>();
    private final List<java.util.function.Consumer<ObserverId>> releaseHooks = new java.util.ArrayList<>();

    /** Notify transient controls when their contact is released or replaced, even within one tick. */
    public void onRelease(java.util.function.Consumer<ObserverId> hook) {
        releaseHooks.add(Objects.requireNonNull(hook, "hook"));
    }

    /**
     * Replaces one observer's designation.
     *
     * @param observer who designated
     * @param designation what they designated
     */
    public void designate(ObserverId observer, TargetDesignation designation) {
        Objects.requireNonNull(observer, "observer");
        Objects.requireNonNull(designation, "designation");
        TargetDesignation before = designations.put(observer, designation);
        if (before != null && !before.contact().equals(designation.contact())) {
            releaseHooks.forEach(hook -> hook.accept(observer));
        }
    }

    /**
     * One observer's designation.
     *
     * @param observer who is asking
     * @return their designation, empty when they have none
     */
    public Optional<TargetDesignation> of(ObserverId observer) {
        Objects.requireNonNull(observer, "observer");
        return Optional.ofNullable(designations.get(observer));
    }

    /**
     * Replaces the contacts one observer tracks beside its designation (ADR-0106): the first
     * {@link #MAX_TRACKS} distinct ones, in the order given.
     *
     * @param observer who tracks them
     * @param contacts their own tokens, most important first; empty to track none
     */
    public void track(ObserverId observer, List<ContactToken> contacts) {
        Objects.requireNonNull(observer, "observer");
        Objects.requireNonNull(contacts, "contacts");
        Set<ContactToken> distinct = new LinkedHashSet<>();
        for (ContactToken contact : contacts) {
            if (distinct.size() >= MAX_TRACKS) {
                break;
            }
            distinct.add(Objects.requireNonNull(contact, "contact"));
        }
        if (distinct.isEmpty()) {
            tracks.remove(observer);
        } else {
            tracks.put(observer, List.copyOf(distinct));
        }
    }

    /**
     * The contacts one observer tracks beside its designation.
     *
     * @param observer who is asking
     * @return their tokens, most important first; empty when they track none
     */
    public List<ContactToken> tracks(ObserverId observer) {
        Objects.requireNonNull(observer, "observer");
        return tracks.getOrDefault(observer, List.of());
    }

    /**
     * Drops one observer's designation and every contact it tracks.
     *
     * @param observer the observer
     * @return true when there was a designation to drop
     */
    public boolean clear(ObserverId observer) {
        Objects.requireNonNull(observer, "observer");
        tracks.remove(observer);
        if (designations.remove(observer) == null) {
            return false;
        }
        releaseHooks.forEach(hook -> hook.accept(observer));
        return true;
    }

    /** @return how many observers currently have a designation */
    public int size() {
        return designations.size();
    }
}
