package dev.voidcraft.model.damage;

import java.util.Objects;

/**
 * Per-tick damage mutation budget for one ship. The first admitted plan of a tick
 * may exceed {@code softLimit} and even {@code hardLimit}; later plans that would
 * exceed {@code hardLimit} are deferred and must be re-resolved (ADR-0002 D7, D13).
 *
 * @param softLimit warning threshold
 * @param hardLimit later-plan admission ceiling
 */
public record DamageBudget(int softLimit, int hardLimit) {

    public DamageBudget {
        if (softLimit < 1 || hardLimit < softLimit) {
            throw new IllegalArgumentException("invalid damage budget " + softLimit + "/" + hardLimit);
        }
    }

    public static DamageBudget of(int softLimit, int hardLimit) {
        return new DamageBudget(softLimit, hardLimit);
    }

    public static DamageBudget forTier(DamageTier tier) {
        Objects.requireNonNull(tier, "tier");
        return switch (tier) {
            case S -> of(64, 96);
            case L -> of(192, 384);
            case M -> of(320, 640);
            case FLEET -> of(256, 512);
        };
    }
}
