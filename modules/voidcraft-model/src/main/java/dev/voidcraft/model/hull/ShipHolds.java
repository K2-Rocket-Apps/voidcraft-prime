package dev.voidcraft.model.hull;

import dev.voidcraft.model.ship.ShipKey;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/** Owned by one server world on its main thread. A repeated request renews the same hold. */
public final class ShipHolds {

    private final Map<ShipKey, EnumSet<HoldOwner>> active = new HashMap<>();

    /** Returns whether the engine should keep the ship still after the request. */
    public boolean set(ShipKey ship, HoldOwner owner, boolean still) {
        Objects.requireNonNull(ship);
        Objects.requireNonNull(owner);
        if (still) {
            active.computeIfAbsent(ship, ignored -> EnumSet.noneOf(HoldOwner.class)).add(owner);
            return true;
        }
        EnumSet<HoldOwner> owners = active.get(ship);
        if (owners == null) {
            return false;
        }
        owners.remove(owner);
        if (owners.isEmpty()) {
            active.remove(ship);
            return false;
        }
        return true;
    }

    public boolean held(ShipKey ship) {
        return active.containsKey(ship);
    }

    public Set<HoldOwner> owners(ShipKey ship) {
        EnumSet<HoldOwner> owners = active.get(ship);
        return owners == null ? Set.of() : Set.copyOf(owners);
    }

    public Set<ShipKey> ships() {
        return Set.copyOf(active.keySet());
    }

    /** Retirement clears every outstanding hold. */
    public void remove(ShipKey ship) {
        active.remove(ship);
    }
}
