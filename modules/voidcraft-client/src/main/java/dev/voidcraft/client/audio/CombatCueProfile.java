package dev.voidcraft.client.audio;

import dev.voidcraft.model.audio.CombatCue;
import java.util.Objects;

/**
 * The tuning of one one-shot cue: how loud it is at full scale, how low it is ever played, and the
 * budget {@link CueRateLimiter} spends on it.
 *
 * <p><b>The duration is the load-bearing number.</b> A one-shot occupies a voice from the tick it
 * starts until its sample ends, and the concurrency budget is only true if
 * {@link #maxDurationTicks()} is at least as long as the file actually plays. It is sized for the
 * cue's lowest pitch, because a sample played at 0.6 lasts 1/0.6 as long. {@code
 * ClientAssetCompletenessTest} reads each {@code .ogg}'s real length and fails when a file outruns
 * its profile, so this table cannot quietly drift from the assets.
 *
 * <p><b>The budget is per cue, not shared.</b> The per-tick and concurrent caps hold for one cue at a
 * time, so a flood of beam sparks can never crowd out the shield collapse that follows it. The
 * worst case the whole system can ever sound at once is the sum of {@link #maxConcurrent()} over
 * the one-shots, plus {@link ThrusterLoopController#MAX_LOOPS} loops.
 *
 * @param volume the cue's volume at full viewer volume, before any per-play weighting, in {@code (0, 1]}
 * @param minPitch the lowest pitch any play of this cue uses, which the duration is sized for
 * @param maxDurationTicks how many client ticks the longest sample lasts at {@code minPitch}
 * @param maxPerTick the most plays of this cue admitted in one tick
 * @param maxConcurrent the most voices of this cue admitted while earlier ones are still sounding
 */
public record CombatCueProfile(
        double volume, double minPitch, int maxDurationTicks, int maxPerTick, int maxConcurrent) {

    public CombatCueProfile {
        if (!(volume > 0.0) || volume > 1.0) {
            throw new IllegalArgumentException("volume must be in (0, 1], got " + volume);
        }
        if (!(minPitch >= 0.5) || minPitch > 2.0) {
            throw new IllegalArgumentException("minPitch must be in [0.5, 2], got " + minPitch);
        }
        if (maxDurationTicks <= 0 || maxPerTick <= 0 || maxConcurrent <= 0) {
            throw new IllegalArgumentException("a profile's budgets must be positive");
        }
    }

    /**
     * The profile of a one-shot cue.
     *
     * @param cue a cue that plays itself out
     * @return its tuning
     * @throws IllegalArgumentException if the cue is the looping engine burn, which is not budgeted
     *     per play but per ship by {@link ThrusterLoopController}
     */
    public static CombatCueProfile oneShot(CombatCue cue) {
        Objects.requireNonNull(cue, "cue");
        return switch (cue) {
            // Sample 0.50 s at pitch 0.6 (the spinal mount) -> 0.83 s -> 17 ticks.
            case BEAM_DISCHARGE -> new CombatCueProfile(1.0, 0.6, 17, 2, 4);
            // Sample 0.40 s at pitch 1.0 -> 8 ticks.
            case BEAM_IMPACT -> new CombatCueProfile(0.8, 1.0, 8, 2, 4);
            // Sample 0.70 s at pitch 1.0 -> 14 ticks. Severity scales it further, in the cue.
            case SHIELD_IMPACT -> new CombatCueProfile(1.0, 1.0, 14, 2, 3);
            // Sample 1.80 s at pitch 1.0 -> 36 ticks.
            case SHIELD_COLLAPSE -> new CombatCueProfile(1.0, 1.0, 36, 1, 2);
            // Sample 1.40 s at pitch 0.9 (the torpedo) -> 1.56 s -> 32 ticks.
            case TORPEDO_LAUNCH -> new CombatCueProfile(0.9, 0.9, 32, 2, 3);
            // Sample 0.60 s at pitch 1.0 -> 12 ticks.
            case PROJECTILE_IMPACT -> new CombatCueProfile(0.9, 1.0, 12, 2, 3);
            // Sample 2.40 s at pitch 1.0 -> 48 ticks.
            case EXPLOSION -> new CombatCueProfile(1.0, 1.0, 48, 1, 3);
            case THRUSTER_LOOP -> throw new IllegalArgumentException(
                    "the engine burn is a loop budgeted per ship by ThrusterLoopController, not a one-shot");
        };
    }
}
