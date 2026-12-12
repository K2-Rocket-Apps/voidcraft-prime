package dev.voidcraft.model.drone;

import dev.voidcraft.model.damage.DamageProvenance;
import dev.voidcraft.model.space.WorldPoint;
import java.util.Optional;
import java.util.UUID;

/** Server binding from one projected airframe to its carrier incarnation, claims and authoritative health. */
public interface DroneWeaponTarget {

    /** Remaining HP this shooter may hit. A protected or docked airframe takes no energy from a passing ray. */
    int exposedHealth(Optional<UUID> player, DamageProvenance source, WorldPoint impact);

    /** Rechecks the target at impact and applies the points to the fleet. */
    boolean strike(Optional<UUID> player, DamageProvenance source, WorldPoint impact, int points);
}
