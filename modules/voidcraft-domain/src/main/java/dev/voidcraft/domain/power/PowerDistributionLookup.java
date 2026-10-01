package dev.voidcraft.domain.power;

import dev.voidcraft.model.power.PowerDistribution;
import dev.voidcraft.model.ship.ShipKey;

/**
 * Where a system reads a ship's power distribution from (task #35, ADR-0098): the Helm keeps it, and the shield,
 * weapon, launcher, allocation and propulsion systems each scale what they do by their family's factor.
 */
@FunctionalInterface
public interface PowerDistributionLookup {

    /** Every ship balanced: what a system without a Helm to ask sees, and how every ship ran before. */
    PowerDistributionLookup BALANCED = ship -> PowerDistribution.BALANCED;

    /**
     * @param ship a ship
     * @return her distribution; balanced when her Helm has never set one
     */
    PowerDistribution distributionOf(ShipKey ship);
}
