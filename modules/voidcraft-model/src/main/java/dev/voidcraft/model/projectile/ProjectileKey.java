package dev.voidcraft.model.projectile;

/** Voidcraft's stable identity for one live projectile. Positive; zero refused, mirroring ComponentKey/ShipKey. */
public record ProjectileKey(long value) {
    public ProjectileKey {
        if (value <= 0L) {
            throw new IllegalArgumentException("projectile key must be positive, got " + value);
        }
    }

    @Override
    public String toString() {
        return "projectile#" + value;
    }
}
