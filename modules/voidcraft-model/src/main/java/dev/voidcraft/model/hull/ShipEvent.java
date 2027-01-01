package dev.voidcraft.model.hull;

import java.util.Objects;
import java.util.Optional;

/** A lifecycle transition at an absolute region step. Split and join name the continuing ship first. */
public record ShipEvent(long step, ShipId ship, Kind kind, Optional<ShipId> other, Optional<RegionId> destination) {

    public enum Kind {
        SPAWNED, REMOVED, SPLIT, JOINED, WOKE, RESTED, STORED, CHANGED_WORLD
    }

    public ShipEvent {
        Objects.requireNonNull(ship);
        Objects.requireNonNull(kind);
        Objects.requireNonNull(other);
        Objects.requireNonNull(destination);
        boolean pair = kind == Kind.SPLIT || kind == Kind.JOINED;
        if (step < 0 || pair != other.isPresent() || other.filter(ship::equals).isPresent()
                || (kind == Kind.CHANGED_WORLD) != destination.isPresent()) {
            throw new IllegalArgumentException("invalid participants or step for " + kind);
        }
    }

    public static ShipEvent of(long step, ShipId ship, Kind kind) {
        return new ShipEvent(step, ship, kind, Optional.empty(), Optional.empty());
    }

    public static ShipEvent split(long step, ShipId parent, ShipId child) {
        return new ShipEvent(step, parent, Kind.SPLIT, Optional.of(child), Optional.empty());
    }

    public static ShipEvent joined(long step, ShipId kept, ShipId retired) {
        return new ShipEvent(step, kept, Kind.JOINED, Optional.of(retired), Optional.empty());
    }

    public static ShipEvent moved(long step, ShipId ship, RegionId destination) {
        return new ShipEvent(step, ship, Kind.CHANGED_WORLD, Optional.empty(), Optional.of(destination));
    }
}
