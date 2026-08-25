package dev.voidcraft.domain.hazard;

import dev.voidcraft.model.hazard.CombustionConditions;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;

/** Bounded server read of the atmosphere surrounding a localized hazard. */
@FunctionalInterface
public interface HazardEnvironment {
    CombustionConditions conditionsAt(ShipKey ship, BlockCell cell);
}
