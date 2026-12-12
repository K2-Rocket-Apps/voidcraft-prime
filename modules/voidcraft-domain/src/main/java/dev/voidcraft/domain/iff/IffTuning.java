package dev.voidcraft.domain.iff;

/**
 * How long an attack is remembered and how many are remembered at once.
 *
 * @param attackMemoryTicks how long after a hit its source still reads as hostile, positive
 * @param maxRememberedAttacks the most attacker-and-victim pairs held at once, positive; the oldest
 *     is forgotten first when a new one would exceed it
 * @param collisionsAreAttacks whether a collision alone (damage whose provenance names a witnessed contact, Issue
 *     #680) marks the other ship hostile; off by default, so a ram alone wakes no Return Fire or ENGAGE ALL
 */
public record IffTuning(long attackMemoryTicks, int maxRememberedAttacks, boolean collisionsAreAttacks) {

    /** One minute of memory, room for every pair a busy server plausibly has in play, and no ram as an attack. */
    public static final IffTuning DEFAULTS = new IffTuning(1200L, 4096, false);

    public IffTuning(long attackMemoryTicks, int maxRememberedAttacks) {
        this(attackMemoryTicks, maxRememberedAttacks, false);
    }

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
