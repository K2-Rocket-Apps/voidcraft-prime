package dev.voidcraft.contract.helm;

import dev.voidcraft.model.helm.AssistFlags;
import dev.voidcraft.model.helm.HelmStatus;
import dev.voidcraft.model.physics.Wrench;
import dev.voidcraft.model.propulsion.AllocationOutcome;
import java.util.Objects;
import java.util.Optional;

/**
 * What one entitled observer may see of control authority.
 *
 * <p>Unauthorized observers receive {@link #omitted()}: no residual, no token, no assist flags.
 * Owners and allies receive the allocator outcome and residual so saturation is visible. The
 * projection tells entitled observers whether a token is held, not the server-minted id — that
 * id is an Issue #18 placeholder carried on the grant acknowledgement, not this delta.
 *
 * @param present whether this observer is entitled
 * @param status session/allocator label
 * @param outcome last allocation outcome
 * @param residual last residual wrench
 * @param saturated whether any actuator was pinned
 * @param feasibleCount actuators the solver saw
 * @param excludedCount actuators removed before solving
 * @param assists last admitted assist flags
 * @param tokenHeld whether a control token is live
 */
public record ControlAuthorityProjection(
        boolean present,
        HelmStatus status,
        Optional<AllocationOutcome> outcome,
        Wrench residual,
        boolean saturated,
        int feasibleCount,
        int excludedCount,
        AssistFlags assists,
        boolean tokenHeld) {

    public ControlAuthorityProjection {
        Objects.requireNonNull(status, "status");
        Objects.requireNonNull(outcome, "outcome");
        Objects.requireNonNull(residual, "residual");
        Objects.requireNonNull(assists, "assists");
        if (!present) {
            if (tokenHeld
                    || saturated
                    || feasibleCount != 0
                    || excludedCount != 0
                    || status != HelmStatus.IDLE
                    || outcome.isPresent()
                    || !residual.equals(Wrench.ZERO)
                    || assists.any()) {
                throw new IllegalArgumentException("an omitted projection cannot carry authority");
            }
        }
        if (feasibleCount < 0 || excludedCount < 0) {
            throw new IllegalArgumentException("actuator counts must not be negative");
        }
    }

    /**
     * An omitted projection: unauthorized observers receive this, not redacted rows.
     *
     * @return empty authority
     */
    public static ControlAuthorityProjection omitted() {
        return new ControlAuthorityProjection(
                false,
                HelmStatus.IDLE,
                Optional.empty(),
                Wrench.ZERO,
                false,
                0,
                0,
                AssistFlags.NONE,
                false);
    }
}
