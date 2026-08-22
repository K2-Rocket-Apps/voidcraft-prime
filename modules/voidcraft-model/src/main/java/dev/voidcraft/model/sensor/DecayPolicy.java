package dev.voidcraft.model.sensor;

/**
 * How fast knowledge goes bad when nobody refreshes it.
 *
 * <p>Decay is deterministic and expressed in ticks, so replaying the same observation history
 * produces the same states — a property the persistence and reconnect tests depend on, because a
 * contact restored from disk has to age exactly as it would have aged in memory.
 *
 * <p>Depth decays before the track does. A contact sheds one {@link ScanTier} every
 * {@code tierDropTicks} without a refresh, so a deep analysis becomes a classification and then a
 * detection while the track itself is still healthy. That ordering is the whole reason a
 * shield-frequency reading is a perishable advantage rather than a permanent one.
 *
 * @param degradeAfterTicks ticks without a refresh before a track degrades
 * @param staleAfterTicks ticks before a degraded track goes stale
 * @param loseAfterTicks ticks before a stale track is lost
 * @param forgetAfterTicks ticks since the last observation after which a lost contact is dropped
 * @param tierDropTicks ticks without a refresh that cost one scan tier
 * @param confidenceDecayPermillePerTick confidence lost per tick without a refresh
 */
public record DecayPolicy(
        int degradeAfterTicks,
        int staleAfterTicks,
        int loseAfterTicks,
        int forgetAfterTicks,
        int tierDropTicks,
        int confidenceDecayPermillePerTick) {

    /**
     * The approved default. Every threshold is measured from the last observation, not from the
     * previous state change: a track degrades 2 s after its last return, goes stale at 6 s, is
     * lost at 15 s, and is dropped at 60 s — so a lost contact is retained for the 45 s between
     * those last two. It sheds a scan tier every 5 s and 8 permille of confidence a tick, so at 20
     * ticks per second a full-confidence contact reaches zero at 6.25 s, which the constructor
     * requires to fall between the stale and lost thresholds.
     */
    public static final DecayPolicy DEFAULT = new DecayPolicy(40, 120, 300, 1200, 100, 8);

    public DecayPolicy {
        requirePositive(degradeAfterTicks, "degradeAfterTicks");
        requirePositive(staleAfterTicks, "staleAfterTicks");
        requirePositive(loseAfterTicks, "loseAfterTicks");
        requirePositive(forgetAfterTicks, "forgetAfterTicks");
        requirePositive(tierDropTicks, "tierDropTicks");
        requirePositive(confidenceDecayPermillePerTick, "confidenceDecayPermillePerTick");
        if (degradeAfterTicks >= staleAfterTicks
                || staleAfterTicks >= loseAfterTicks
                || loseAfterTicks >= forgetAfterTicks) {
            throw new IllegalArgumentException(
                    "decay thresholds must strictly increase: degrade < stale < lose < forget");
        }
        if (confidenceDecayPermillePerTick > 1000) {
            throw new IllegalArgumentException(
                    "confidence decay per tick cannot exceed the whole scale");
        }
        int confidenceFloorTicks = ceilingDivide(1000, confidenceDecayPermillePerTick);
        if (confidenceFloorTicks < staleAfterTicks || confidenceFloorTicks >= loseAfterTicks) {
            throw new IllegalArgumentException(
                    "confidence must reach zero between the stale and lost thresholds, but it"
                            + " reaches it at " + confidenceFloorTicks + " ticks against stale "
                            + staleAfterTicks + " and lost " + loseAfterTicks);
        }
    }

    /**
     * How long a full-confidence contact takes to reach zero confidence.
     *
     * @return the tick count, which the constructor requires to sit between stale and lost
     */
    public int confidenceFloorTicks() {
        return ceilingDivide(1000, confidenceDecayPermillePerTick);
    }

    private static int ceilingDivide(int numerator, int denominator) {
        return (numerator + denominator - 1) / denominator;
    }

    /**
     * The state a contact of a given age should hold, ignoring observations.
     *
     * <p>This is the pure form of the ageing rule. The ledger applies it through
     * {@link ContactLifecycle} one step at a time so that every change still has a cause; this
     * method exists so a test can state the intended shape without replaying a tick loop.
     *
     * @param ageTicks ticks since the last observation, non-negative
     * @return the state age alone implies
     */
    public ContactState stateAfter(int ageTicks) {
        if (ageTicks < 0) {
            throw new IllegalArgumentException("age must not be negative, got " + ageTicks);
        }
        if (ageTicks >= forgetAfterTicks) {
            return ContactState.DROPPED;
        }
        if (ageTicks >= loseAfterTicks) {
            return ContactState.LOST;
        }
        if (ageTicks >= staleAfterTicks) {
            return ContactState.STALE;
        }
        if (ageTicks >= degradeAfterTicks) {
            return ContactState.DEGRADED;
        }
        return ContactState.TRACKED;
    }

    /**
     * The tier a contact holds after ageing, given the tier it was observed at.
     *
     * @param observed the tier the last observation earned
     * @param ageTicks ticks since that observation, non-negative
     * @return the tier that survives, never deeper than {@code observed}
     */
    public ScanTier tierAfter(ScanTier observed, int ageTicks) {
        if (ageTicks < 0) {
            throw new IllegalArgumentException("age must not be negative, got " + ageTicks);
        }
        ScanTier tier = observed;
        for (int steps = ageTicks / tierDropTicks; steps > 0 && tier != ScanTier.NONE; steps--) {
            tier = tier.shallower();
        }
        return tier;
    }

    /**
     * The confidence that survives ageing.
     *
     * @param observed the confidence the last observation earned
     * @param ageTicks ticks since that observation, non-negative
     * @return the decayed confidence
     */
    public Confidence confidenceAfter(Confidence observed, int ageTicks) {
        if (ageTicks < 0) {
            throw new IllegalArgumentException("age must not be negative, got " + ageTicks);
        }
        long decay = (long) confidenceDecayPermillePerTick * ageTicks;
        return observed.decayedBy((int) Math.min(1000L, decay));
    }

    private static void requirePositive(int value, String name) {
        if (value < 1) {
            throw new IllegalArgumentException(name + " must be positive, got " + value);
        }
    }
}
