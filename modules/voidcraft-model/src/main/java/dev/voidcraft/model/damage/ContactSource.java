package dev.voidcraft.model.damage;

import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.DimensionKey;
import java.util.Objects;
import java.util.Optional;

/**
 * The other body named by an authoritative contact witness, and who is responsible for the contact as the server
 * measured it (Issue #670, C3), from the point of view of the ship the damage is for.
 *
 * @param dimension the dimension of the contact
 * @param otherShip the other ship, when the other body is a ship
 * @param terrainCell the world cell, when the other body is terrain
 * @param responsibility who drove the bodies together, from the damaged ship's point of view
 */
public record ContactSource(DimensionKey dimension, Optional<ShipHandle> otherShip, Optional<BlockCell> terrainCell,
        Responsibility responsibility) {

    /**
     * Who drove a contact, from the damaged ship's point of view. Computed only from server state: each body's own
     * share of the closing speed along the contact normal (ADR-0178).
     */
    public enum Responsibility {
        /** The damaged ship drove into the other body; the other contributed little or nothing. */
        TARGET,
        /** The other body drove into the damaged ship, which contributed little or nothing. */
        OTHER,
        /** Both drove into each other (a head-on). */
        BOTH,
        /** Neither was closing under its own motion (the contact has no measured driver). */
        NEITHER,
        /** Not measured; protection treats this as "the damaged ship is not responsible" (fail closed). */
        UNKNOWN;

        /** @return whether the damaged ship is responsible for its own damage */
        public boolean targetResponsible() {
            return this == TARGET || this == BOTH;
        }
    }

    public ContactSource {
        Objects.requireNonNull(dimension, "dimension");
        Objects.requireNonNull(otherShip, "otherShip");
        Objects.requireNonNull(terrainCell, "terrainCell");
        Objects.requireNonNull(responsibility, "responsibility");
        if (otherShip.isPresent() == terrainCell.isPresent()) {
            throw new IllegalArgumentException("contact needs exactly one other body");
        }
    }

    /** A contact whose responsibility was not measured. */
    public ContactSource(DimensionKey dimension, Optional<ShipHandle> otherShip, Optional<BlockCell> terrainCell) {
        this(dimension, otherShip, terrainCell, Responsibility.UNKNOWN);
    }

    public static ContactSource ship(DimensionKey dimension, ShipHandle ship) {
        return new ContactSource(dimension, Optional.of(ship), Optional.empty());
    }

    public static ContactSource ship(DimensionKey dimension, ShipHandle ship, Responsibility responsibility) {
        return new ContactSource(dimension, Optional.of(ship), Optional.empty(), responsibility);
    }

    /** A ship is always responsible for its own contact with terrain. */
    public static ContactSource terrain(DimensionKey dimension, BlockCell cell) {
        return new ContactSource(dimension, Optional.empty(), Optional.of(cell), Responsibility.TARGET);
    }
}
