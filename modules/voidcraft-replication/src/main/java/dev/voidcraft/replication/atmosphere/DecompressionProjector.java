package dev.voidcraft.replication.atmosphere;

import dev.voidcraft.contract.atmosphere.BulkheadProjection;
import dev.voidcraft.contract.atmosphere.DamageControlTaskProjection;
import dev.voidcraft.contract.atmosphere.DecompressionShipProjection;
import dev.voidcraft.contract.atmosphere.DecompressionSourceProjection;
import dev.voidcraft.contract.atmosphere.DecompressionWireBudget;
import dev.voidcraft.contract.component.ObserverRelation;
import dev.voidcraft.domain.atmosphere.DecompressionViewSource;
import dev.voidcraft.model.atmosphere.BulkheadStatus;
import dev.voidcraft.model.atmosphere.DamageControlTask;
import dev.voidcraft.model.atmosphere.DecompressionDegradeReason;
import dev.voidcraft.model.atmosphere.DecompressionShipView;
import dev.voidcraft.model.atmosphere.DecompressionSource;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/** Role-scoped, bounded, change-only decompression projection. */
public final class DecompressionProjector {

    public static final int MAX_SOURCES = DecompressionShipProjection.MAX_SOURCES;
    public static final int MAX_BULKHEADS = DecompressionShipProjection.MAX_BULKHEADS;
    public static final int MAX_TASKS = DecompressionShipProjection.MAX_TASKS;

    public DecompressionShipProjection project(
            DecompressionViewSource system,
            ShipKey ship,
            ObserverRelation relation,
            boolean damageControlPermitted) {
        Objects.requireNonNull(system, "system");
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(relation, "relation");
        if (!damageControlPermitted
                || (relation != ObserverRelation.OWNER && relation != ObserverRelation.ALLIED)) {
            return DecompressionShipProjection.omitted();
        }
        DecompressionShipView view = system.last(ship).orElse(null);
        if (view == null) {
            return DecompressionShipProjection.omitted();
        }
        List<DecompressionSourceProjection> sources = new ArrayList<>();
        for (DecompressionSource source : bounded(view.sources(), MAX_SOURCES)) {
            BlockCell cell = source.position().containingCell();
            sources.add(new DecompressionSourceProjection(
                    source.connection().value(),
                    source.kind().name(),
                    cell.x(),
                    cell.y(),
                    cell.z(),
                    source.vacuum(),
                    source.areaCells(),
                    source.pressureGradientPascals(),
                    source.severity()));
        }
        List<BulkheadProjection> bulkheads = new ArrayList<>();
        for (BulkheadStatus status : bounded(view.bulkheads(), MAX_BULKHEADS)) {
            bulkheads.add(new BulkheadProjection(
                    status.component().value(),
                    status.cell().x(),
                    status.cell().y(),
                    status.cell().z(),
                    status.controlMode().name(),
                    status.open(),
                    status.outcome().name(),
                    status.demandWatts(),
                    status.servedWatts()));
        }
        List<DamageControlTaskProjection> tasks = new ArrayList<>();
        for (DamageControlTask task : bounded(view.tasks(), MAX_TASKS)) {
            tasks.add(new DamageControlTaskProjection(
                    task.kind().name(),
                    task.cell().x(),
                    task.cell().y(),
                    task.cell().z(),
                    task.severity(),
                    task.context().causeRef(),
                    task.context().affectedSystems(),
                    task.context().prerequisites(),
                    task.context().equipment(),
                    task.context().accessibility().name(),
                    task.context().recommendedAction()));
        }
        boolean degraded = view.degrade() != DecompressionDegradeReason.NONE;
        return DecompressionWireBudget.fit(new DecompressionShipProjection(
                true,
                view.stateVersion(),
                view.topologyVersion(),
                degraded,
                degraded ? view.degrade().name() : "",
                sources,
                bulkheads,
                tasks,
                view.entityEffects().size(),
                view.sources().size() - sources.size(),
                view.bulkheads().size() - bulkheads.size(),
                view.tasks().size() - tasks.size(),
                view.sourceBudgetExhausted()
                        || view.entityBudgetExhausted()
                        || view.bulkheadBudgetExhausted()));
    }

    /** Nothing is emitted after the observer acknowledges an unchanged authoritative version. */
    public Optional<DecompressionShipProjection> projectChanged(
            DecompressionViewSource system,
            ShipKey ship,
            ObserverRelation relation,
            boolean damageControlPermitted,
            long acknowledgedStateVersion) {
        if (acknowledgedStateVersion < 0L) {
            throw new IllegalArgumentException("acknowledged state version must not be negative");
        }
        DecompressionShipProjection projection =
                project(system, ship, relation, damageControlPermitted);
        if (!projection.available()
                || projection.stateVersion() <= acknowledgedStateVersion) {
            return Optional.empty();
        }
        return Optional.of(projection);
    }

    private static <T> List<T> bounded(List<T> source, int maximum) {
        return source.subList(0, Math.min(source.size(), maximum));
    }
}
