package dev.voidcraft.model.damage;

import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.DimensionKey;
import java.util.Objects;
import java.util.Optional;

/** The other body named by an authoritative contact witness. */
public record ContactSource(DimensionKey dimension, Optional<ShipHandle> otherShip, Optional<BlockCell> terrainCell) {
    public ContactSource {
        Objects.requireNonNull(dimension, "dimension");
        Objects.requireNonNull(otherShip, "otherShip");
        Objects.requireNonNull(terrainCell, "terrainCell");
        if (otherShip.isPresent() == terrainCell.isPresent()) {
            throw new IllegalArgumentException("contact needs exactly one other body");
        }
    }

    public static ContactSource ship(DimensionKey dimension, ShipHandle ship) {
        return new ContactSource(dimension, Optional.of(ship), Optional.empty());
    }

    public static ContactSource terrain(DimensionKey dimension, BlockCell cell) {
        return new ContactSource(dimension, Optional.empty(), Optional.of(cell));
    }
}
