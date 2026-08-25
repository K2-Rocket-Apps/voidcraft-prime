package dev.voidcraft.model.projectile;

import java.util.Objects;

/** Fixed per-munition-kind balance, looked up by kind, not persisted — mirrors WeaponTuning. */
public record ProjectileTuning(PropulsionSpec propulsion, WarheadSpec warhead, GuidanceMode guidanceMode) {
    public ProjectileTuning {
        Objects.requireNonNull(propulsion, "propulsion");
        Objects.requireNonNull(warhead, "warhead");
        Objects.requireNonNull(guidanceMode, "guidanceMode");
    }

    public static ProjectileTuning torpedoDefaults() {
        return new ProjectileTuning(
                PropulsionSpec.torpedoDefaults(), WarheadSpec.torpedoDefaults(), GuidanceMode.LOCK_FOLLOWING);
    }

    public static ProjectileTuning missileDefaults() {
        return new ProjectileTuning(
                PropulsionSpec.missileDefaults(), WarheadSpec.missileDefaults(), GuidanceMode.LOCK_FOLLOWING);
    }
}
