package dev.voidcraft.replication.damage;

import dev.voidcraft.domain.component.ComponentRegistry;
import dev.voidcraft.domain.damage.DamagePipeline;
import dev.voidcraft.domain.ship.ShipBlockPort;
import dev.voidcraft.model.component.ComponentRecord;
import dev.voidcraft.model.component.ComponentResult;
import dev.voidcraft.model.component.ComponentTypeId;
import dev.voidcraft.model.damage.ComponentStrike;
import dev.voidcraft.model.damage.DamageCommit;
import dev.voidcraft.model.damage.DamagePlan;
import dev.voidcraft.model.fault.ShipResult;
import dev.voidcraft.model.shield.ShieldFieldGeometry;
import dev.voidcraft.model.shield.ShieldRegion;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockRegion;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.ModelVector;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * Reduces a ship's most recently committed hull damage to a {@link HullImpactSummary}, for
 * Issue #158's presentation.
 *
 * <p>Read-only against {@link DamagePipeline}: it calls only {@link DamagePipeline#lastCommit()},
 * a method the pipeline already exposed for {@code DamageProjector}. Nothing here changes the
 * pipeline, the plan, or any committed value — Issue #158's own scope forbids touching damage
 * resolution, and this class only ever looks at what already happened.
 *
 * <p><b>Why a per-hit summary rather than extending {@code DamageShipProjection}.</b>
 * {@code DamageShipProjection} is an aggregate per-ship energy/mutation ledger; it has no notion of
 * "where" because an aggregate has no single position. A visible, located effect needs a position,
 * so this is a narrow, event-shaped read instead — the same shape {@code ShieldImpactEvent} already
 * uses for shield ripples, for the same reason.
 *
 * <p><b>Region.</b> Classified against the same {@link ShieldFieldGeometry#fittedTo} box shields
 * fit to a hull's own block extent, picking the face whose outward axis the struck cell's
 * normalized offset agrees with most — the model-space equivalent of {@code ShieldClassifier}'s
 * dominant-axis rule, without shields' world-frame round trip: the point is already ship-local, so
 * classifying it needs no {@code ShipFrame} at all.
 *
 * <p><b>System.</b> The most-damaged {@link ComponentStrike} in the plan, resolved to its
 * {@link ComponentTypeId} through the live {@link ComponentRegistry}. The strike's raw
 * {@code ComponentKey} never leaves this class: {@code ComponentKey}'s own documentation says it is
 * not a client-facing identifier, and a "system" readout only ever needs the type, never the
 * specific component's identity.
 */
public final class HullImpactProjector {

    /**
     * Summarizes the ship's last committed hit, if any, and if it actually dirtied a cell.
     *
     * @param pipeline the ship's damage pipeline
     * @param ship the ship being summarized
     * @param blocks the port a hull's block extent is fitted from, for region classification
     * @param components the live registry a struck component's type is resolved through
     * @return the summary, or empty when there is no commit for this ship yet, or the last commit
     *     for this ship dirtied no cell
     */
    public Optional<HullImpactSummary> summarize(
            DamagePipeline pipeline, ShipKey ship, ShipBlockPort blocks, ComponentRegistry components) {
        Objects.requireNonNull(pipeline, "pipeline");
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(blocks, "blocks");
        Objects.requireNonNull(components, "components");
        Optional<DamageCommit> committed = pipeline.lastCommit();
        if (committed.isEmpty() || !committed.get().plan().ship().ship().equals(ship)) {
            return Optional.empty();
        }
        DamagePlan plan = committed.get().plan();
        if (plan.dirtyCells().isEmpty()) {
            // A plan that changed nothing (fully stopped before reaching a real cell) has nothing
            // to show: presentation must never draw damage that did not happen.
            return Optional.empty();
        }
        BlockCell struck = plan.dirtyCells().get(0);
        ModelPoint localPoint = struck.centreInModel();
        ShieldRegion region = classify(localPoint, blocks, plan.ship());
        Optional<ComponentTypeId> affectedSystem = mostDamagedSystem(plan.componentStrikes(), components);
        return Optional.of(new HullImpactSummary(
                ship,
                plan.sequence(),
                struck,
                localPoint,
                region,
                plan.mutationUnits(),
                plan.energy().residual(),
                affectedSystem));
    }

    /** Package-visible so {@code HullImpactProjectorTest} can pin region classification directly. */
    static ShieldRegion classify(ModelPoint localPoint, ShipBlockPort blocks, ShipHandle handle) {
        ShipResult<BlockRegion> extent = blocks.extentOf(handle);
        ShieldFieldGeometry geometry = extent.isAvailable()
                ? ShieldFieldGeometry.fittedTo(extent.orElseThrow(), ShieldFieldGeometry.standard())
                : ShieldFieldGeometry.standard();
        ModelVector offset = localPoint.minus(geometry.origin());
        ModelVector normalized = new ModelVector(
                offset.x() / geometry.halfExtents().x(),
                offset.y() / geometry.halfExtents().y(),
                offset.z() / geometry.halfExtents().z());
        return dominantFace(normalized);
    }

    /**
     * The face whose outward axis the offset agrees with most, ties broken by
     * {@link ShieldRegion#DEFAULT_TIE_ORDER}.
     *
     * <p>Equivalent to {@code ShieldClassifier}'s dominant-axis rule for an axis-aligned unit
     * vector: the axis with the largest signed component is exactly the axis with the largest dot
     * product against a unit vector, so this reproduces the same face without needing
     * {@code ShieldClassifier}'s world-point/{@code ShipFrame} entry point for a value that is
     * already ship-local.
     */
    static ShieldRegion dominantFace(ModelVector normalized) {
        ShieldRegion best = ShieldRegion.DEFAULT_TIE_ORDER.get(0);
        double bestDot = Double.NEGATIVE_INFINITY;
        for (ShieldRegion region : ShieldRegion.DEFAULT_TIE_ORDER) {
            ModelVector axis = region.outwardAxis();
            double dot = normalized.x() * axis.x() + normalized.y() * axis.y() + normalized.z() * axis.z();
            if (dot > bestDot) {
                bestDot = dot;
                best = region;
            }
        }
        return best;
    }

    /** Package-visible so {@code HullImpactProjectorTest} can pin system resolution directly. */
    static Optional<ComponentTypeId> mostDamagedSystem(
            List<ComponentStrike> strikes, ComponentRegistry components) {
        ComponentStrike worst = null;
        int worstDelta = -1;
        for (ComponentStrike strike : strikes) {
            int delta = strike.healthBefore().current() - strike.healthAfter().current();
            if (delta > worstDelta) {
                worstDelta = delta;
                worst = strike;
            }
        }
        if (worst == null) {
            return Optional.empty();
        }
        ComponentResult<ComponentRecord> record = components.get(worst.key());
        return record.isAvailable() ? Optional.of(record.orElseThrow().typeId()) : Optional.empty();
    }
}
