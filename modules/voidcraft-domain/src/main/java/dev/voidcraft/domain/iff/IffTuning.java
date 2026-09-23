package dev.voidcraft.domain.iff;

/**
 * How long an attack is remembered and how many are remembered at once.
 *
 * @param attackMemoryTicks how long after a hit its source still reads as hostile, positive
 * @param maxRememberedAttacks the most attacker-and-victim pairs held at once, positive; the oldest
 *     is forgotten first when a new one would exceed it
 */
public record IffTuning(long attackMemoryTicks, int maxRememberedAttacks) {

    /** One minute of memory, and room for every pair a busy server plausibly has in play. */
    public static final IffTuning DEFAULTS = new IffTuning(1200L, 4096);

    public IffTuning {
        if (attackMemoryTicks <= 0L) {
            throw new IllegalArgumentException("attackMemoryTicks must be positive, got " + attackMemoryTicks);
        }
        if (maxRememberedAttacks <= 0) {
            throw new IllegalArgumentException(
                    "maxRememberedAttacks must be positive, got " + maxRememberedAttacks);
        }
    }
}
