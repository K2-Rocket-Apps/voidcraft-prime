package dev.voidcraft.contract.tactical;

import dev.voidcraft.model.tractor.TractorEmitterPhase;
import dev.voidcraft.model.tractor.TractorEmitterSample;
import java.util.Objects;

/**
 * Tractor v2: where one emitter is in its cycle, for the Operations page (readiness v6): the words {@code BOOTING 62%},
 * {@code CHARGING 0.8 s}, {@code QUICK START}, {@code WARM 3.4 s}, the role (lead, called, standby) and the group.
 *
 * @param phase its phase
 * @param progressPercent how far a timed phase has gone, 0 to 100; 0 for a phase that is not timed
 * @param flags {@link TractorEmitterSample}'s flags: quick, stay armed, lead, auto re-latch, can't hold, standby,
 *     called, sync hold
 * @param groupId its group's number aboard, 1 to 255, or 0 for none
 * @param heat its heat, 0 to {@link TractorEmitterSample#MAX_HEAT}
 */
public record TractorCycleReadiness(TractorEmitterPhase phase, int progressPercent, int flags, int groupId,
        int heat) {

    /** An emitter at rest, cold. */
    public static final TractorCycleReadiness COLD = new TractorCycleReadiness(TractorEmitterPhase.COLD, 0, 0, 0, 0);

    public TractorCycleReadiness {
        Objects.requireNonNull(phase, "phase");
        TacticalReadinessProjection.requireRange(progressPercent, 0, 100, "progressPercent");
        TacticalReadinessProjection.requireRange(flags, 0, 0xFF, "flags");
        TacticalReadinessProjection.requireRange(groupId, 0, 0xFF, "groupId");
        TacticalReadinessProjection.requireRange(heat, 0, TractorEmitterSample.MAX_HEAT, "heat");
    }

    /**
     * The page's row from the emitter's own sample.
     *
     * @param sample the sample
     * @return its cycle
     */
    public static TractorCycleReadiness of(TractorEmitterSample sample) {
        Objects.requireNonNull(sample, "sample");
        int percent = sample.phaseTicks() <= 0 ? 0
                : (int) Math.max(0, Math.min(100, (long) sample.elapsedTicks() * 100 / sample.phaseTicks()));
        return new TractorCycleReadiness(sample.phase(), percent, sample.flags() & 0xFF, sample.groupId(),
                Math.max(0, Math.min(TractorEmitterSample.MAX_HEAT, sample.heat())));
    }
}
