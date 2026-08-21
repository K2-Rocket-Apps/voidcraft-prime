package dev.voidcraft.replication.damage;

import dev.voidcraft.contract.component.ObserverRelation;
import dev.voidcraft.contract.damage.DamageShipProjection;
import dev.voidcraft.domain.damage.DamagePipeline;
import dev.voidcraft.model.damage.DamageCommit;
import dev.voidcraft.model.damage.DamagePlan;
import dev.voidcraft.model.ship.ShipKey;
import java.util.Objects;
import java.util.Optional;

/**
 * Builds per-observer damage projections from the last committed plan.
 *
 * <p>Unauthorized observers receive {@link DamageShipProjection#omitted()}: no energy, no
 * mutation counts, no partition. Owners and allies receive aggregates. A client-claimed cell
 * list never appears here because it never reaches the pipeline.
 */
public final class DamageProjector {

    /**
     * Projects one ship's last committed hit for an observer.
     *
     * @param pipeline the authoritative pipeline
     * @param ship the ship
     * @param relation the observer's relationship
     * @return the projection
     */
    public DamageShipProjection project(
            DamagePipeline pipeline, ShipKey ship, ObserverRelation relation) {
        Objects.requireNonNull(pipeline, "pipeline");
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(relation, "relation");
        if (relation != ObserverRelation.OWNER && relation != ObserverRelation.ALLIED) {
            return DamageShipProjection.omitted();
        }
        Optional<DamageCommit> committed = pipeline.lastCommit();
        if (committed.isEmpty() || !committed.get().plan().ship().ship().equals(ship)) {
            return DamageShipProjection.omitted();
        }
        DamagePlan plan = committed.get().plan();
        return new DamageShipProjection(
                true,
                plan.sequence(),
                plan.energy().incoming(),
                plan.energy().residual(),
                plan.mutationUnits(),
                Optional.of(plan.partition()));
    }

    /**
     * Change-only projection for a replication loop. An acknowledged sequence coalesces all
     * unchanged ticks; unauthorized observers still receive one explicit omitted value.
     */
    public Optional<DamageShipProjection> projectChanged(
            DamagePipeline pipeline,
            ShipKey ship,
            ObserverRelation relation,
            long acknowledgedSequence) {
        if (acknowledgedSequence < 0L) {
            throw new IllegalArgumentException("acknowledged sequence must not be negative");
        }
        DamageShipProjection projection = project(pipeline, ship, relation);
        if (projection.available() && projection.sequence() <= acknowledgedSequence) {
            return Optional.empty();
        }
        return Optional.of(projection);
    }
}
