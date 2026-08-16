package dev.voidcraft.domain.damage;

import dev.voidcraft.model.damage.DamageCommit;
import dev.voidcraft.model.damage.DamageFault;
import dev.voidcraft.model.damage.DamageFaultCode;
import dev.voidcraft.model.damage.DamageHit;
import dev.voidcraft.model.damage.DamageOrigin;
import dev.voidcraft.model.damage.DamagePlan;
import dev.voidcraft.model.damage.DamageResult;
import dev.voidcraft.model.damage.ProtectionVerdict;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.time.TickStamp;
import java.util.List;
import java.util.Objects;

/**
 * Origin gate in front of {@link DamagePipeline}.
 *
 * <p>A CLIENT origin cannot resolve a hit, commit a plan, or name affected cells. The hit record
 * itself has no cell list; {@link #claimCells} exists so a spoofed block list has nowhere to live
 * except a method that always refuses.
 */
public final class DamageCommands {

    private final DamagePipeline pipeline;

    /**
     * @param pipeline the authoritative pipeline
     */
    public DamageCommands(DamagePipeline pipeline) {
        this.pipeline = Objects.requireNonNull(pipeline, "pipeline");
    }

    /**
     * Resolves a hit if {@code origin} is allowed to classify.
     *
     * @param origin where the command came from
     * @param hit the hit
     * @param protection the server-owned gate
     * @return a P7 plan, or {@code UNAUTHORIZED_ORIGIN}
     */
    public DamageResult<DamagePlan> resolve(
            DamageOrigin origin, DamageHit hit, ProtectionVerdict protection) {
        if (origin != DamageOrigin.SERVER) {
            Objects.requireNonNull(hit, "hit");
            return DamageResult.unavailable(
                    DamageFault.of(DamageFaultCode.UNAUTHORIZED_ORIGIN, hit.ship()));
        }
        return pipeline.resolve(origin, hit, protection);
    }

    /**
     * Commits a P7 plan if {@code origin} is allowed to mutate.
     *
     * @param origin where the command came from
     * @param plan the plan
     * @param tick the committing tick
     * @return the commit proof
     */
    public DamageResult<DamageCommit> commit(DamageOrigin origin, DamagePlan plan, TickStamp tick) {
        if (origin != DamageOrigin.SERVER) {
            Objects.requireNonNull(plan, "plan");
            return DamageResult.unavailable(
                    DamageFault.of(DamageFaultCode.UNAUTHORIZED_ORIGIN, plan.ship()));
        }
        return pipeline.commit(origin, plan, tick);
    }

    /**
     * A client-submitted affected-block list. Always refused; the list is not read.
     *
     * @param origin where the command came from
     * @param ship the incarnation
     * @param claimed the cells the client wanted
     * @return {@code UNAUTHORIZED_ORIGIN}
     */
    public DamageResult<DamagePlan> claimCells(
            DamageOrigin origin, ShipHandle ship, List<BlockCell> claimed) {
        Objects.requireNonNull(origin, "origin");
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(claimed, "claimed");
        return DamageResult.unavailable(DamageFault.of(DamageFaultCode.UNAUTHORIZED_ORIGIN, ship));
    }
}
