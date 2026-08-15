package dev.voidcraft.model.power;

import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import java.util.Objects;

/**
 * One node in a ship's power graph.
 *
 * <p>A damaged node does not conduct. Issue #16 reads {@link #declaredCapacity()} as generation,
 * storage, or demand according to {@link #role()}; topology never turns that number into a flow.
 *
 * @param id stable node identity
 * @param ship owning ship
 * @param cell ship-local placement
 * @param role generation, storage, consumer, conduit, or breaker
 * @param declaredCapacity watts of generation or demand, or watt-ticks of storage capacity
 * @param damaged whether the node is isolated from conduction
 */
public record PowerNode(
        PowerNodeId id,
        ShipKey ship,
        BlockCell cell,
        PowerNodeRole role,
        int declaredCapacity,
        boolean damaged) {

    public PowerNode {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(cell, "cell");
        Objects.requireNonNull(role, "role");
        if (declaredCapacity < 0) {
            throw new IllegalArgumentException("declared capacity must not be negative, got "
                    + declaredCapacity);
        }
    }

    /** Whether this node may belong to a conducting network. */
    public boolean conducting() {
        return !damaged;
    }

    /**
     * A copy with a different damage flag.
     *
     * @param nextDamaged the new flag
     * @return a node with the same identity and placement
     */
    public PowerNode withDamaged(boolean nextDamaged) {
        return new PowerNode(id, ship, cell, role, declaredCapacity, nextDamaged);
    }

    /**
     * A copy owned by a different ship, used during explicit ownership migration.
     *
     * @param nextShip the successor ship
     * @return a node with the same identity and local cell
     */
    public PowerNode withShip(ShipKey nextShip) {
        return new PowerNode(id, nextShip, cell, role, declaredCapacity, damaged);
    }
}
