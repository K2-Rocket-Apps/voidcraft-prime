package dev.voidcraft.domain.sensor;

import dev.voidcraft.domain.shield.ShieldSystem;
import dev.voidcraft.model.shield.ShieldBankSnapshot;
import dev.voidcraft.model.ship.ShipKey;
import java.util.Objects;
import java.util.Optional;

/**
 * Read-only access to a ship's authoritative shield bank.
 *
 * <p>A one-method view rather than the whole shield system, because the sensor package has no
 * business being able to change a shield it is scanning. {@link #of(ShieldSystem)} is the
 * production binding and it is one line, so this is a narrowing rather than an indirection with
 * nothing behind it.
 */
@FunctionalInterface
public interface ShieldSnapshotSource {

    /** A source for a world with no shield system installed at all. */
    ShieldSnapshotSource NONE = ship -> Optional.empty();

    /**
     * One ship's shield bank.
     *
     * @param ship the ship
     * @return the snapshot, empty when the ship has no shield bank
     */
    Optional<ShieldBankSnapshot> snapshotOf(ShipKey ship);

    /**
     * The production binding: the authoritative shield system, narrowed to reads.
     *
     * @param shields the shield system
     * @return a source backed by it
     */
    static ShieldSnapshotSource of(ShieldSystem shields) {
        Objects.requireNonNull(shields, "shields");
        return ship -> shields.snapshot(ship).value();
    }
}
