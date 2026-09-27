package dev.voidcraft.contract.systems;

import dev.voidcraft.model.shield.ShieldRegion;
import java.util.Objects;

/**
 * One face of the shield bank.
 *
 * @param region the face
 * @param chargePermille its charge against its capacity, in
 *     {@link ShipSystemsProjection#DISPLAY_STEP_PERMILLE} steps; zero when it has no capacity
 * @param capacity its capacity in the shield system's own energy units, rounded
 * @param enabled whether the crew has it raised
 * @param collapsed whether it has collapsed and is recovering
 * @param emitters how many emitters serve it
 */
public record SystemsShieldFace(
        ShieldRegion region, int chargePermille, int capacity, boolean enabled, boolean collapsed, int emitters) {

    public SystemsShieldFace {
        Objects.requireNonNull(region, "region");
        ShipSystemsProjection.requirePermille(chargePermille, "chargePermille");
        ShipSystemsProjection.requireRange(capacity, 0, Integer.MAX_VALUE, "capacity");
        ShipSystemsProjection.requireRange(emitters, 0, ShipSystemsProjection.MAXIMUM_EMITTERS, "emitters");
    }

    /**
     * Whether the face is actually protecting the hull: raised, not collapsed, with charge on it.
     *
     * @return true when holding
     */
    public boolean holding() {
        return enabled && !collapsed && chargePermille > 0;
    }
}
