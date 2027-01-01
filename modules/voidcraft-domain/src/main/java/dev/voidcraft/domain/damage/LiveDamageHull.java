package dev.voidcraft.domain.damage;

import dev.voidcraft.domain.component.ComponentRegistry;
import dev.voidcraft.domain.ship.ShipBlockPort;
import dev.voidcraft.domain.ship.ShipDirectory;
import dev.voidcraft.model.block.BlockMutation;
import dev.voidcraft.model.block.BlockMutationPlan;
import dev.voidcraft.model.block.BlockSample;
import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.block.PlanId;
import dev.voidcraft.model.component.ComponentEvent;
import dev.voidcraft.model.component.ComponentHealth;
import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.component.ComponentOperatingState;
import dev.voidcraft.model.component.ComponentRecord;
import dev.voidcraft.model.damage.ComponentStrike;
import dev.voidcraft.model.damage.DamageFault;
import dev.voidcraft.model.damage.DamageFaultCode;
import dev.voidcraft.model.damage.DamageKind;
import dev.voidcraft.model.damage.DamageOccupant;
import dev.voidcraft.model.damage.DamagePlan;
import dev.voidcraft.model.damage.DamageResult;
import dev.voidcraft.model.fault.FaultCode;
import dev.voidcraft.model.fault.ShipFault;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockRegion;
import dev.voidcraft.model.time.TickStamp;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.function.LongSupplier;

/**
 * Production hull backed by the Ship API and the authoritative component registry.
 *
 * <p>All reads are named-cell/indexed reads. Writes are one Ship API mutation plan followed by
 * revision-checked component updates on the same server thread. Any later failure restores both
 * sides before it escapes P8; no client or physics-thread entry point exists.
 */
public final class LiveDamageHull extends DamageHull {

    private final ShipDirectory directory;
    private final ShipBlockPort blocks;
    private final ComponentRegistry components;
    private final LongSupplier planIds;
    private int samples;

    public LiveDamageHull(
            ShipHandle handle,
            ShipDirectory directory,
            ShipBlockPort blocks,
            ComponentRegistry components,
            LongSupplier planIds) {
        super(handle);
        this.directory = Objects.requireNonNull(directory, "directory");
        this.blocks = Objects.requireNonNull(blocks, "blocks");
        this.components = Objects.requireNonNull(components, "components");
        this.planIds = Objects.requireNonNull(planIds, "planIds");
    }

    @Override
    public boolean loaded() {
        var resolved = directory.resolve(handle().ship());
        return resolved.isAvailable() && resolved.orElseThrow().equals(handle());
    }

    @Override
    public int sampleCount() {
        return samples;
    }

    @Override
    public DamageResult<BlockSample> sample(BlockCell cell) {
        samples++;
        var sampled = blocks.sample(handle(), Objects.requireNonNull(cell, "cell"));
        if (!sampled.isAvailable()) {
            // A cell beyond every block the ship has is empty, whether or not its chunk is loaded. A
            // ray walks its whole travel budget through the struck hull and out the far side, and
            // the Valkyrien Skies adapter keeps only two chunks around a hull resident (ADR-0030 D2,
            // fifth amendment; nine until then, for a beam's 128 cells). A spinal mount's ray walks 256, so its
            // far end read REGION_NOT_RESIDENT, the whole plan was refused and retried every tick,
            // and no spinal hit on a live ship ever committed (Issue #171, ADR-0057 D4). Only a
            // cell inside the ship's own extent that cannot be read is unknown, and that one still
            // refuses. The extent is asked for only on a refused read, at most once per cell walked.
            if (sampled.fault().orElseThrow().code() == FaultCode.REGION_NOT_RESIDENT) {
                var extent = blocks.extentOf(handle());
                if (extent.isAvailable() && !extent.orElseThrow().contains(cell)) {
                    return DamageResult.of(BlockSample.empty(cell));
                }
            }
            return DamageResult.unavailable(map(sampled.fault().orElseThrow()));
        }
        return DamageResult.of(sampled.orElseThrow());
    }

    @Override
    public BlockTypeId typeAt(BlockCell cell) {
        DamageResult<BlockSample> sampled = sample(cell);
        if (!sampled.isAvailable()) {
            throw new CommitRefused(sampled.fault().orElseThrow());
        }
        return sampled.orElseThrow().type();
    }

    @Override
    public List<DamageOccupant> occupantsAt(BlockCell cell) {
        var result = components.inRegion(handle().ship(), BlockRegion.of(cell));
        if (!result.isAvailable()) {
            throw new CommitRefused(DamageFault.of(DamageFaultCode.INVALID_HIT, handle()));
        }
        return result.orElseThrow().stream()
                .filter(record -> record.placement().cell().equals(cell))
                .sorted(java.util.Comparator.comparingLong(record -> record.key().value()))
                .map(record -> new DamageOccupant(record.key(), cell, record.health()))
                .toList();
    }

    @Override
    public Optional<ComponentHealth> healthOf(ComponentKey key) {
        var found = components.get(key, handle().ship());
        return found.isAvailable()
                ? Optional.of(found.orElseThrow().health())
                : Optional.empty();
    }

    @Override
    public int occupiedCount() {
        // A live count would be a whole-ship scan. Diagnostics use -1 as "not enumerated".
        return -1;
    }

    @Override
    public void applyBlock(BlockCell cell, BlockTypeId type) {
        throw new UnsupportedOperationException("live damage commits one batch through ShipBlockPort");
    }

    @Override
    public void applyHealth(ComponentKey key, ComponentHealth health) {
        throw new UnsupportedOperationException("live damage commits a revision-checked batch");
    }

    /** Applies one admitted production plan and returns its bounded inverse. */
    LiveUndo apply(DamagePlan plan, TickStamp tick) {
        if (!loaded()) {
            throw new CommitRefused(DamageFault.of(DamageFaultCode.SHIP_NOT_LOADED, handle()));
        }
        Map<BlockCell, BlockSample> sampledTypes = new LinkedHashMap<>();
        for (dev.voidcraft.model.damage.BlockIntegrityChange change : plan.integrityChanges()) {
            DamageResult<BlockSample> sampled = sample(change.cell());
            if (!sampled.isAvailable()) {
                throw new CommitRefused(sampled.fault().orElseThrow());
            }
            BlockSample live = sampled.orElseThrow();
            if (!live.solid() || !live.type().equals(change.type())) {
                throw new CommitRefused(
                        DamageFault.of(DamageFaultCode.BUDGET_DEFERRED, handle()));
            }
            sampledTypes.put(change.cell(), live);
        }
        List<ComponentRecord> beforeComponents = new ArrayList<>(plan.componentStrikes().size());
        for (ComponentStrike strike : plan.componentStrikes()) {
            var found = components.get(strike.key(), handle().ship());
            if (!found.isAvailable()) {
                throw new CommitRefused(
                        DamageFault.of(DamageFaultCode.BUDGET_DEFERRED, handle()));
            }
            ComponentRecord record = found.orElseThrow();
            if (!record.placement().cell().equals(strike.cell())
                    || !record.health().equals(strike.healthBefore())) {
                throw new CommitRefused(
                        DamageFault.of(DamageFaultCode.BUDGET_DEFERRED, handle()));
            }
            beforeComponents.add(record);
        }

        if (plan.kind() == DamageKind.CONTACT) {
            return applyContact(plan, tick, beforeComponents);
        }

        List<BlockMutation> inverseBlocks = new ArrayList<>(plan.mutations().size());
        for (BlockMutation mutation : plan.mutations()) {
            BlockSample sampled = sampledTypes.get(mutation.cell());
            if (sampled == null) {
                DamageResult<BlockSample> result = sample(mutation.cell());
                if (!result.isAvailable()) {
                    throw new CommitRefused(result.fault().orElseThrow());
                }
                sampled = result.orElseThrow();
            }
            BlockCell cell = mutation.cell();
            if (sampled.type().equals(BlockTypeId.AIR)) {
                inverseBlocks.add(new BlockMutation.RemoveBlock(cell));
            } else {
                inverseBlocks.add(new BlockMutation.SetBlock(cell, sampled.type(), sampled.facing()));
            }
        }

        PlanId forwardId = nextPlanId();
        boolean blocksCommitted = false;
        List<ComponentRecord> changed = new ArrayList<>(beforeComponents.size());
        try {
            blocksCommitted = commitBlocks(plan, forwardId);
            for (int i = 0; i < plan.componentStrikes().size(); i++) {
                ComponentStrike strike = plan.componentStrikes().get(i);
                ComponentRecord before = beforeComponents.get(i);
                ComponentOperatingState nextState = nextState(before, strike.healthAfter());
                var updated = components.update(
                        before.key(),
                        before.ship(),
                        before.revision(),
                        strike.healthAfter(),
                        nextState,
                        before.extension(),
                        dev.voidcraft.model.component.ComponentCause.DAMAGE,
                        tick);
                if (!updated.isAvailable()) {
                    throw new CommitRefused(
                            DamageFault.of(DamageFaultCode.BUDGET_DEFERRED, handle()));
                }
                changed.add(updated.orElseThrow());
            }
            return new LiveUndo(inverseBlocks, List.copyOf(beforeComponents), List.of());
        } catch (RuntimeException failed) {
            RuntimeException rollbackFailure = null;
            try {
                rollbackComponents(beforeComponents, changed, tick);
            } catch (RuntimeException componentFailure) {
                rollbackFailure = componentFailure;
            }
            try {
                if (blocksCommitted) {
                    restoreBlocks(inverseBlocks);
                }
            } catch (RuntimeException blockFailure) {
                if (rollbackFailure == null) {
                    rollbackFailure = blockFailure;
                } else {
                    rollbackFailure.addSuppressed(blockFailure);
                }
            }
            if (rollbackFailure != null) {
                rollbackFailure.addSuppressed(failed);
                throw rollbackFailure;
            }
            throw failed;
        }
    }

    private LiveUndo applyContact(DamagePlan plan, TickStamp tick, List<ComponentRecord> beforeComponents) {
        PlanId blockPlanId = nextPlanId();
        var batch = components.applyDamageBatch(beforeComponents, plan.componentStrikes(), tick);
        if (batch.isEmpty()) {
            throw new CommitRefused(DamageFault.of(
                    DamageFaultCode.BUDGET_DEFERRED, handle(), "CONTACT_COMPONENT_CHANGED"));
        }
        var applied = new LiveUndo(List.of(), List.of(), batch.orElseThrow());
        try {
            commitBlocks(plan, blockPlanId);
        } catch (RuntimeException failed) {
            components.rollbackDamageBatch(applied.contactEvents());
            throw failed;
        }
        return applied;
    }

    private boolean commitBlocks(DamagePlan plan, PlanId id) {
        if (plan.mutations().isEmpty()) {
            return false;
        }
        var committed = blocks.commitWithoutStructureNotification(
                new BlockMutationPlan(handle(), id, plan.mutations()));
        if (!committed.isAvailable()) {
            throw new CommitRefused(map(committed.fault().orElseThrow()));
        }
        return true;
    }

    int publish(LiveUndo undo) {
        return components.publishDamageBatch(undo.contactEvents());
    }

    /** Restores a plan that failed before publication. */
    void rollback(LiveUndo undo, TickStamp tick) {
        components.rollbackDamageBatch(undo.contactEvents());
        List<ComponentRecord> live = new ArrayList<>();
        for (ComponentRecord before : undo.components()) {
            var found = components.get(before.key(), before.ship());
            if (!found.isAvailable()) {
                throw new IllegalStateException(
                        "could not find component " + before.key().value() + " for rollback");
            }
            live.add(found.orElseThrow());
        }
        RuntimeException rollbackFailure = null;
        try {
            rollbackComponents(undo.components(), live, tick);
        } catch (RuntimeException componentFailure) {
            rollbackFailure = componentFailure;
        }
        try {
            restoreBlocks(undo.blocks());
        } catch (RuntimeException blockFailure) {
            if (rollbackFailure == null) {
                rollbackFailure = blockFailure;
            } else {
                rollbackFailure.addSuppressed(blockFailure);
            }
        }
        if (rollbackFailure != null) {
            throw rollbackFailure;
        }
    }

    private void rollbackComponents(
            List<ComponentRecord> beforeComponents,
            List<ComponentRecord> changed,
            TickStamp tick) {
        for (int i = changed.size() - 1; i >= 0; i--) {
            ComponentRecord current = changed.get(i);
            ComponentRecord before = beforeComponents.get(i);
            var restored = components.update(
                    current.key(),
                    current.ship(),
                    current.revision(),
                    before.health(),
                    before.operatingState(),
                    before.extension(),
                    dev.voidcraft.model.component.ComponentCause.DAMAGE,
                    tick);
            if (!restored.isAvailable()) {
                throw new IllegalStateException(
                        "could not roll back component " + current.key().value());
            }
        }
    }

    private void restoreBlocks(List<BlockMutation> inverse) {
        if (inverse.isEmpty()) {
            return;
        }
        var restored = blocks.commitWithoutStructureNotification(
                new BlockMutationPlan(handle(), nextPlanId(), inverse));
        if (!restored.isAvailable()) {
            throw new IllegalStateException(
                    "could not roll back live block plan: " + restored.fault().orElseThrow().code());
        }
    }

    private PlanId nextPlanId() {
        long id = planIds.getAsLong();
        if (id <= 0L) {
            throw new IllegalStateException("damage block-plan id source must stay positive");
        }
        return new PlanId(id);
    }

    private static ComponentOperatingState nextState(
            ComponentRecord before, ComponentHealth health) {
        if (!health.isIntact()) {
            return ComponentOperatingState.DESTROYED;
        }
        if (health.current() < before.health().current()
                && before.operatingState() == ComponentOperatingState.OPERATIONAL) {
            return ComponentOperatingState.DEGRADED;
        }
        return before.operatingState();
    }

    private DamageFault map(ShipFault fault) {
        DamageFaultCode code = switch (fault.code()) {
            case EPOCH_SUPERSEDED -> DamageFaultCode.EPOCH_SUPERSEDED;
            case REGION_NOT_RESIDENT -> DamageFaultCode.REGION_NOT_RESIDENT;
            case SHIP_NOT_LOADED, SHIP_UNKNOWN, SHIP_QUARANTINED, LIFECYCLE_BUSY ->
                    DamageFaultCode.SHIP_NOT_LOADED;
            case REQUEST_TOO_LARGE, UNSUPPORTED_SHIP_SCALE, IDENTITY_COLLISION,
                    ADAPTER_CONTRACT_BROKEN, PHYSICS_VIEW_UNAVAILABLE ->
                    DamageFaultCode.INVALID_HIT;
        };
        return DamageFault.of(code, handle());
    }

    /** Inverse block mutations and unpublished component changes for the owning transaction. */
    record LiveUndo(
            List<BlockMutation> blocks,
            List<ComponentRecord> components,
            List<ComponentEvent.Updated> contactEvents) {

        LiveUndo {
            blocks = List.copyOf(blocks);
            components = List.copyOf(components);
            contactEvents = List.copyOf(contactEvents);
        }
    }

    static final class CommitRefused extends RuntimeException {
        private static final long serialVersionUID = 1L;

        private final DamageFault fault;

        CommitRefused(DamageFault fault) {
            super(fault.code().name());
            this.fault = Objects.requireNonNull(fault, "fault");
        }

        DamageFault fault() {
            return fault;
        }
    }
}
