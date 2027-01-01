package dev.voidcraft.model.shield;

/**
 * How one resolved shield impact should read to bridge and exterior presentation.
 *
 * <p>Derived purely from the committed {@link ShieldImpactOutcome}, never invented by a
 * presentation layer: a hit that bypassed everything and absorbed nothing is {@link #NONE}, one
 * that drained more charge than the region held is {@link #OVERLOAD}, and one that pushed the
 * region past {@link ShieldPowerMath}'s existing collapse threshold is {@link #COLLAPSE} — the
 * same collapse Issue #21 already defines, not a second one.
 */
public enum ShieldImpactSeverity {

    /**
     * No energy reached the shield: a full bypass, or a zero-energy stimulus. A region with
     * nothing left to give that is still hit by non-bypassed energy reports {@link #OVERLOAD},
     * not this — the energy still overflowed, it just had nothing to absorb it. The exception is a
     * face with no emitter and no charge ({@link ShieldFrequencyMath#nothingToBreak}): there is no
     * shield there at all, so its hit is this, not an overload or a collapse.
     */
    NONE,

    /** A light hit: some energy absorbed, below the tuned heavy-impact threshold. */
    WEAK,

    /** A heavy hit: absorbed energy at or above the tuned heavy-impact threshold. */
    HEAVY,

    /** Absorbed energy exceeded the region's remaining charge without collapsing it. */
    OVERLOAD,

    /** The impact collapsed the region. */
    COLLAPSE
}
