package dev.voidcraft.domain.component;

import dev.voidcraft.model.component.ComponentEvent;
import dev.voidcraft.model.component.ComponentHealth;
import dev.voidcraft.model.component.ComponentOperatingState;
import dev.voidcraft.model.component.ComponentRecord;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockRegion;
import dev.voidcraft.model.telemetry.CausalConsumer;
import dev.voidcraft.model.telemetry.CausalEntry;
import dev.voidcraft.model.telemetry.CausalKind;
import dev.voidcraft.model.telemetry.CausalOutcome;
import dev.voidcraft.model.telemetry.CausalSeverity;
import dev.voidcraft.model.topology.InvalidationSource;
import dev.voidcraft.model.topology.InvalidationTopic;
import dev.voidcraft.model.topology.TopologyInvalidation;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.Set;
import java.util.function.Supplier;

/** Turns committed component events into a causal fact and typed downstream invalidations. */
final class ComponentCausalPipeline implements ComponentListener {

    private static final Set<CausalConsumer> DIAGNOSTIC_CONSUMERS =
            Set.of(CausalConsumer.DIAGNOSTIC, CausalConsumer.TEST);

    private final ComponentDiscoveryCatalog catalog;
    private final BoundedCausalJournal journal;
    private final BoundedInvalidationQueue invalidations;
    private final Map<ShipKey, Long> invalidationVersion = new LinkedHashMap<>();
    private final Map<dev.voidcraft.model.component.ComponentKey, Long> lastMutationSequence =
            new LinkedHashMap<>();
    private final Map<dev.voidcraft.model.component.ComponentKey, ShipKey> ownerByComponent =
            new LinkedHashMap<>();
    private Optional<OwnershipParents> ownershipParents = Optional.empty();

    ComponentCausalPipeline(
            ComponentDiscoveryCatalog catalog,
            BoundedCausalJournal journal,
            BoundedInvalidationQueue invalidations) {
        this.catalog = catalog;
        this.journal = journal;
        this.invalidations = invalidations;
    }

    @Override
    public void onComponentEvent(ComponentEvent event) {
        if (event instanceof ComponentEvent.OwnershipTransferred transferred) {
            CausalEntry oldEntry = appendOwnership(
                    transferred, transferred.before().ship(), transferred.before());
            CausalEntry newEntry = appendOwnership(
                    transferred, transferred.after().ship(), transferred.after());
            lastMutationSequence.put(event.component(), newEntry.sequence());
            ownerByComponent.put(event.component(), transferred.after().ship());
            enqueue(
                    transferred.before(),
                    InvalidationSource.OWNERSHIP_MIGRATION,
                    oldEntry.sequence(),
                    event.tick());
            enqueue(
                    transferred.after(),
                    InvalidationSource.OWNERSHIP_MIGRATION,
                    newEntry.sequence(),
                    event.tick());
            return;
        }

        ComponentRecord before = beforeOf(event).orElse(null);
        ComponentRecord after = afterOf(event).orElse(null);
        ComponentRecord subject = after == null ? before : after;
        long beforeVersion = before == null ? 0L : before.revision().value();
        long afterVersion = after == null ? beforeVersion : after.revision().value();
        CausalOutcome.MutationKind mutationKind = mutationKind(event);
        CausalEntry entry = journal.append(new BoundedCausalJournal.Draft(
                subject.ship(),
                event.tick(),
                CausalKind.COMPONENT_MUTATION,
                event.cause().name(),
                InvalidationTopic.COMPONENT_INDEX,
                Optional.of(BlockRegion.of(subject.placement().cell())),
                Optional.of(subject.key()),
                beforeVersion,
                afterVersion,
                new CausalOutcome.ComponentMutation(
                        mutationKind,
                        Optional.ofNullable(before).map(ComponentRecord::health),
                        Optional.ofNullable(after).map(ComponentRecord::health),
                        Optional.ofNullable(before).map(ComponentRecord::operatingState),
                        Optional.ofNullable(after).map(ComponentRecord::operatingState),
                        event.cause()),
                DIAGNOSTIC_CONSUMERS,
                severity(before, after)));
        lastMutationSequence.put(event.component(), entry.sequence());
        ownerByComponent.put(event.component(), subject.ship());
        if (event instanceof ComponentEvent.Updated updated
                && !updated.before().placement().equals(updated.after().placement())) {
            enqueue(updated.before(), source(event), entry.sequence(), event.tick());
            enqueue(updated.after(), source(event), entry.sequence(), event.tick());
        } else {
            enqueue(subject, source(event), entry.sequence(), event.tick());
        }
        if (event instanceof ComponentEvent.Removed) {
            lastMutationSequence.remove(event.component());
            ownerByComponent.remove(event.component());
        }
    }

    long lastMutationSequence(dev.voidcraft.model.component.ComponentKey component) {
        return lastMutationSequence.getOrDefault(component, 0L);
    }

    <T> T withOwnershipParents(
            ShipKey source,
            long sourceParent,
            ShipKey target,
            long targetParent,
            Supplier<T> mutation) {
        Objects.requireNonNull(source, "source");
        Objects.requireNonNull(target, "target");
        Objects.requireNonNull(mutation, "mutation");
        Optional<OwnershipParents> previous = ownershipParents;
        ownershipParents = Optional.of(new OwnershipParents(
                source, sourceParent, target, targetParent));
        try {
            return mutation.get();
        } finally {
            ownershipParents = previous;
        }
    }

    void enqueueExternal(
            ShipKey ship,
            Optional<BlockRegion> region,
            boolean wholeShip,
            InvalidationSource source,
            Set<InvalidationTopic> topics,
            long parentSequence,
            long causeCount,
            dev.voidcraft.model.time.TickStamp tick) {
        long version = invalidationVersion.merge(ship, 1L, Long::sum);
        TopologyInvalidation event = new TopologyInvalidation(
                ship,
                region,
                Optional.empty(),
                wholeShip,
                source,
                version,
                topics,
                tick,
                OptionalLong.of(parentSequence),
                causeCount);
        offerAndJournal(event, parentSequence);
    }

    void releaseShip(ShipKey ship) {
        invalidationVersion.remove(ship);
        Set<dev.voidcraft.model.component.ComponentKey> released = new LinkedHashSet<>();
        ownerByComponent.forEach((component, owner) -> {
            if (owner.equals(ship)) {
                released.add(component);
            }
        });
        released.forEach(ownerByComponent::remove);
        released.forEach(lastMutationSequence::remove);
    }

    private CausalEntry appendOwnership(
            ComponentEvent.OwnershipTransferred event, ShipKey ship, ComponentRecord localRecord) {
        ComponentRecord before = event.before();
        ComponentRecord after = event.after();
        BoundedCausalJournal.Draft draft = new BoundedCausalJournal.Draft(
                ship,
                event.tick(),
                CausalKind.COMPONENT_MUTATION,
                event.cause().name(),
                InvalidationTopic.COMPONENT_INDEX,
                Optional.of(BlockRegion.of(localRecord.placement().cell())),
                Optional.of(after.key()),
                before.revision().value(),
                after.revision().value(),
                new CausalOutcome.Ownership(before.ship(), Optional.of(after.ship()), true),
                DIAGNOSTIC_CONSUMERS,
                CausalSeverity.WARNING);
        long explicitParent = ownershipParents
                .map(parents -> parents.parentFor(ship))
                .orElse(0L);
        if (explicitParent > 0L) {
            return journal.withParent(
                    ship, explicitParent, () -> journal.append(draft));
        }
        return journal.append(draft);
    }

    private record OwnershipParents(
            ShipKey source, long sourceParent, ShipKey target, long targetParent) {

        private long parentFor(ShipKey ship) {
            if (ship.equals(source)) {
                return sourceParent;
            }
            if (ship.equals(target)) {
                return targetParent;
            }
            return 0L;
        }
    }

    private void enqueue(
            ComponentRecord record,
            InvalidationSource source,
            long parentSequence,
            dev.voidcraft.model.time.TickStamp tick) {
        Set<InvalidationTopic> topics = new LinkedHashSet<>(catalog.topicsFor(record.typeId()));
        topics.add(InvalidationTopic.COMPONENT_INDEX);
        long version = invalidationVersion.merge(record.ship(), 1L, Long::sum);
        TopologyInvalidation event = new TopologyInvalidation(
                record.ship(),
                Optional.of(BlockRegion.of(record.placement().cell())),
                Optional.of(record.key()),
                false,
                source,
                version,
                topics,
                tick,
                OptionalLong.of(parentSequence),
                1L);
        offerAndJournal(event, parentSequence);
    }

    private void offerAndJournal(TopologyInvalidation event, long parentSequence) {
        BoundedInvalidationQueue.OfferResult result = invalidations.offer(event);
        if (result == BoundedInvalidationQueue.OfferResult.REJECTED) {
            journal.withParent(event.ship(), parentSequence, () -> journal.append(
                    new BoundedCausalJournal.Draft(
                            event.ship(),
                            event.tick(),
                            CausalKind.QUEUE_OVERLOAD,
                            "invalidation-capacity",
                            event.topics().iterator().next(),
                            event.region(),
                            event.component(),
                            event.version() - 1L,
                            event.version(),
                            new CausalOutcome.Invalidation(
                                    event.source(), event.topics(), event.causeCount()),
                            DIAGNOSTIC_CONSUMERS,
                            CausalSeverity.CRITICAL)));
            return;
        }
        journal.withParent(event.ship(), parentSequence, () -> journal.append(
                new BoundedCausalJournal.Draft(
                        event.ship(),
                        event.tick(),
                        CausalKind.INVALIDATION_QUEUED,
                        event.source().name(),
                        event.topics().iterator().next(),
                        event.region(),
                        event.component(),
                        event.version() - 1L,
                        event.version(),
                        new CausalOutcome.Invalidation(
                                event.source(), event.topics(), event.causeCount()),
                        DIAGNOSTIC_CONSUMERS,
                        CausalSeverity.INFO)));
    }

    private static Optional<ComponentRecord> beforeOf(ComponentEvent event) {
        if (event instanceof ComponentEvent.Updated updated) {
            return Optional.of(updated.before());
        }
        if (event instanceof ComponentEvent.Removed removed) {
            return Optional.of(removed.record());
        }
        return Optional.empty();
    }

    private static Optional<ComponentRecord> afterOf(ComponentEvent event) {
        if (event instanceof ComponentEvent.Registered registered) {
            return Optional.of(registered.record());
        }
        if (event instanceof ComponentEvent.Updated updated) {
            return Optional.of(updated.after());
        }
        return Optional.empty();
    }

    private static CausalOutcome.MutationKind mutationKind(ComponentEvent event) {
        if (event instanceof ComponentEvent.Registered) {
            return CausalOutcome.MutationKind.REGISTERED;
        }
        if (event instanceof ComponentEvent.Removed) {
            return CausalOutcome.MutationKind.REMOVED;
        }
        return CausalOutcome.MutationKind.UPDATED;
    }

    private static InvalidationSource source(ComponentEvent event) {
        if (event instanceof ComponentEvent.Registered) {
            return InvalidationSource.COMPONENT_DISCOVERED;
        }
        if (event instanceof ComponentEvent.Removed) {
            return InvalidationSource.COMPONENT_REMOVED;
        }
        return InvalidationSource.COMPONENT_TRANSITION;
    }

    private static CausalSeverity severity(ComponentRecord before, ComponentRecord after) {
        ComponentHealth health = after == null ? before.health() : after.health();
        ComponentOperatingState state = after == null ? before.operatingState() : after.operatingState();
        if (!health.isIntact() || state == ComponentOperatingState.DESTROYED) {
            return CausalSeverity.CRITICAL;
        }
        if (after == null || state != ComponentOperatingState.OPERATIONAL) {
            return CausalSeverity.WARNING;
        }
        return CausalSeverity.INFO;
    }
}
