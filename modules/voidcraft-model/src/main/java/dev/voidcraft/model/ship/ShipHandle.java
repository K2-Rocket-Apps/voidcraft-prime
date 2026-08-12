package dev.voidcraft.model.ship;

import java.util.Objects;

/**
 * A lifecycle-safe reference to one incarnation of one ship.
 *
 * <p>This is the {@code VoidShipRef} the architecture plan named: every Ship API call takes a
 * handle rather than a ship id, so a caller holding a reference across a reload is refused with
 * {@code EPOCH_SUPERSEDED} instead of silently addressing the new incarnation. The plan is explicit
 * that "returning a nullable live Valkyrien Skies object and hoping it remains valid is not an
 * acceptable contract"; a handle is the opposite of that — it names an incarnation and grants no
 * access to anything.
 *
 * @param ship the stable Voidcraft identity
 * @param epoch the incarnation this reference was taken during
 */
public record ShipHandle(ShipKey ship, ShipEpoch epoch) {

    public ShipHandle {
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(epoch, "epoch");
    }

    /**
     * Whether this handle names a later incarnation of the <i>same</i> ship.
     *
     * <p>Two different ships never supersede one another however their epochs compare, which is
     * why this is not simply an epoch comparison.
     *
     * @param other the handle to compare against
     * @return true when both name the same ship and this handle's epoch is later
     */
    public boolean supersedes(ShipHandle other) {
        return ship.equals(other.ship) && epoch.isAfter(other.epoch);
    }

    @Override
    public String toString() {
        return ship + "@" + epoch.value();
    }
}
