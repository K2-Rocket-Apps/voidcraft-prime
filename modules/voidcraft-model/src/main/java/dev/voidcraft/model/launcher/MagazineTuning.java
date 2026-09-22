package dev.voidcraft.model.launcher;

import dev.voidcraft.model.projectile.MunitionKind;
import java.util.Objects;

/**
 * Fixed per-magazine-family balance constants. Not persisted — every mount of a family shares one
 * tuning, looked up by family at the call site, exactly like {@link LauncherTuning}.
 *
 * @param capacity maximum rounds the magazine can hold
 * @param reloadTicksPerRound ticks required to restore one round while below capacity
 */
public record MagazineTuning(int capacity, int reloadTicksPerRound) {

    public MagazineTuning {
        requirePositive(capacity, "capacity");
        requirePositive(reloadTicksPerRound, "reloadTicksPerRound");
    }

    /**
     * A torpedo magazine: small capacity, long per-round reload — heavy ordnance is bulky and
     * slow to rack.
     */
    public static MagazineTuning torpedoMagazineDefaults() {
        return new MagazineTuning(4, 200);
    }

    /**
     * A missile magazine: larger capacity, shorter per-round reload — lighter rounds rack
     * faster.
     */
    public static MagazineTuning missileMagazineDefaults() {
        return new MagazineTuning(12, 60);
    }

    /**
     * The one tuning every magazine holding a munition kind shares.
     *
     * @param kind the loaded munition
     * @return that family's tuning
     */
    public static MagazineTuning forKind(MunitionKind kind) {
        Objects.requireNonNull(kind, "kind");
        return switch (kind) {
            case TORPEDO -> torpedoMagazineDefaults();
            case MISSILE -> missileMagazineDefaults();
        };
    }

    private static void requirePositive(int value, String name) {
        if (value <= 0) {
            throw new IllegalArgumentException(name + " must be positive, got " + value);
        }
    }
}
