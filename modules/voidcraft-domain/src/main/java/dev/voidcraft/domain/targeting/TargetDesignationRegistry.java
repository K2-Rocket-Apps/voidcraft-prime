package dev.voidcraft.domain.targeting;

import dev.voidcraft.model.sensor.ObserverId;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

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
 */
public final class TargetDesignationRegistry {

    private final Map<ObserverId, TargetDesignation> designations = new LinkedHashMap<>();

    /**
     * Replaces one observer's designation.
     *
     * @param observer who designated
     * @param designation what they designated
     */
    public void designate(ObserverId observer, TargetDesignation designation) {
        Objects.requireNonNull(observer, "observer");
        Objects.requireNonNull(designation, "designation");
        designations.put(observer, designation);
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
     * Drops one observer's designation.
     *
     * @param observer the observer
     * @return true when there was one to drop
     */
    public boolean clear(ObserverId observer) {
        Objects.requireNonNull(observer, "observer");
        return designations.remove(observer) != null;
    }

    /** @return how many observers currently have a designation */
    public int size() {
        return designations.size();
    }
}
