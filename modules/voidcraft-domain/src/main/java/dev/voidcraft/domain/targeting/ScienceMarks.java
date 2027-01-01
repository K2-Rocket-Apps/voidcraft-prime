package dev.voidcraft.domain.targeting;

import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.thread.CalledOn;
import dev.voidcraft.model.thread.ThreadRole;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * What each ship's Science seats have marked for Tactical (plan 3.4): at most one part a target, kept under the marking
 * ship's own key, so a mark reaches only that ship's own gunners.
 *
 * <p>The part is kept as the target's component identity, never as an index: indexes are each observer's own, so a
 * Tactical seat's {@code SCIENCE_MARK} aim is resolved by finding the same component in its own analysis, and resolves
 * to nothing when that seat was never told of it. Desired state, like a designation: it is not saved, and is cleared
 * with the ship.
 */
@CalledOn(ThreadRole.GAME)
public final class ScienceMarks {

    /** The most targets one ship keeps a mark on; past it the oldest is forgotten. */
    public static final int MAX_TARGETS_PER_SHIP = 32;

    private final Map<ShipKey, Map<ShipKey, ComponentKey>> marks = new HashMap<>();

    /**
     * Marks one part of a target for this ship's gunners, replacing any earlier mark on that target.
     *
     * @param ship the marking ship
     * @param target the target
     * @param component the part
     */
    public void mark(ShipKey ship, ShipKey target, ComponentKey component) {
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(target, "target");
        Objects.requireNonNull(component, "component");
        Map<ShipKey, ComponentKey> own = marks.computeIfAbsent(ship, ignored -> new java.util.LinkedHashMap<>());
        own.remove(target);
        own.put(target, component);
        while (own.size() > MAX_TARGETS_PER_SHIP) {
            own.remove(own.keySet().iterator().next());
        }
    }

    /**
     * Clears this ship's mark on a target.
     *
     * @param ship the marking ship
     * @param target the target
     */
    public void clear(ShipKey ship, ShipKey target) {
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(target, "target");
        Map<ShipKey, ComponentKey> own = marks.get(ship);
        if (own != null) {
            own.remove(target);
            if (own.isEmpty()) {
                marks.remove(ship);
            }
        }
    }

    /**
     * @param ship the marking ship
     * @param target the target
     * @return the marked part, if any
     */
    public Optional<ComponentKey> markOf(ShipKey ship, ShipKey target) {
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(target, "target");
        Map<ShipKey, ComponentKey> own = marks.get(ship);
        return own == null ? Optional.empty() : Optional.ofNullable(own.get(target));
    }

    /**
     * Forgets every mark a ship holds and every mark on her: she is gone.
     *
     * @param ship the ship
     */
    public void forgetShip(ShipKey ship) {
        Objects.requireNonNull(ship, "ship");
        marks.remove(ship);
        marks.values().removeIf(own -> {
            own.remove(ship);
            return own.isEmpty();
        });
    }
}
