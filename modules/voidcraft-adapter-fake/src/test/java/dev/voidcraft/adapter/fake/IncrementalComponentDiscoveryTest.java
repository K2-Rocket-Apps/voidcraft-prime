package dev.voidcraft.adapter.fake;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.component.ComponentDiscoveryCatalog;
import dev.voidcraft.domain.component.BoundedCausalJournal;
import dev.voidcraft.domain.component.BoundedInvalidationQueue;
import dev.voidcraft.domain.component.CausalJournalLimits;
import dev.voidcraft.domain.component.ComponentRegistry;
import dev.voidcraft.domain.component.DiscoveredComponent;
import dev.voidcraft.domain.component.DiscoveryTickResult;
import dev.voidcraft.domain.component.IncrementalComponentDiscovery;
import dev.voidcraft.domain.component.fixture.ProbeTypes;
import dev.voidcraft.model.block.BlockMutation;
import dev.voidcraft.model.block.BlockMutationPlan;
import dev.voidcraft.model.block.PlanId;
import dev.voidcraft.model.block.ShipStructureChange;
import dev.voidcraft.model.block.StructureChangeKind;
import dev.voidcraft.model.component.ComponentCause;
import dev.voidcraft.model.component.ComponentHealth;
import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.component.ComponentOperatingState;
import dev.voidcraft.model.component.ComponentPlacement;
import dev.voidcraft.model.component.ComponentRecord;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockRegion;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.time.TickStamp;
import dev.voidcraft.model.topology.InvalidationTopic;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Random;
import java.util.Set;
import org.junit.jupiter.api.Test;

class IncrementalComponentDiscoveryTest {

    private static final ComponentHealth FULL = new ComponentHealth(10, 10);

    @Test
    void assemblyAndEditsTouchOnlyQueuedRegionsAndIdleDoesNoWork() {
        Fixture fixture = fixtureWithOneShip();
        assertFalse(fixture.discovery().readyForActivation(
                fixture.world().handleOf(fixture.first())));
        drainDiscovery(fixture.discovery(), fixture.world().tick(), 17);
        assertTrue(fixture.discovery().readyForActivation(
                fixture.world().handleOf(fixture.first())));

        assertEquals(255, fixture.registry().recordsOf(fixture.first()).size());
        ComponentRecord original = at(fixture.registry(), fixture.first(), new BlockCell(0, 8, 0));
        assertTrue(fixture.discovery().provenanceOf(original.key()).isPresent());
        DiscoveryTickResult idle = fixture.discovery().processDiscovery(fixture.world().tick(), 17);
        assertEquals(0, idle.examinedCells());
        assertEquals(0, idle.componentMutations());

        fixture.world().authorBlockChange(
                fixture.first(), new BlockMutation.RemoveBlock(original.placement().cell()));
        fixture.world().authorBlockChange(
                fixture.first(),
                new BlockMutation.SetBlock(original.placement().cell(), FakeShipWorld.STONE));
        DiscoveryTickResult rapid = fixture.discovery().processDiscovery(fixture.world().tick(), 1);
        assertEquals(1, rapid.examinedCells());
        assertEquals(0, rapid.componentMutations());
        assertEquals(original.key(), at(
                        fixture.registry(), fixture.first(), original.placement().cell())
                .key());

        fixture.world().blocks().commit(new BlockMutationPlan(
                fixture.world().handleOf(fixture.first()),
                new PlanId(3L),
                List.of(new BlockMutation.RemoveBlock(original.placement().cell())))).orElseThrow();
        DiscoveryTickResult removed = fixture.discovery().processDiscovery(fixture.world().tick(), 1);
        assertEquals(1, removed.componentMutations());
        assertEquals(254, fixture.registry().recordsOf(fixture.first()).size());

        fixture.world().blocks().commit(new BlockMutationPlan(
                fixture.world().handleOf(fixture.first()),
                new PlanId(4L),
                List.of(new BlockMutation.SetBlock(original.placement().cell(), FakeShipWorld.STONE))))
                .orElseThrow();
        fixture.discovery().processDiscovery(fixture.world().tick(), 1);
        ComponentRecord recreated = at(
                fixture.registry(), fixture.first(), original.placement().cell());
        assertNotEquals(original.key(), recreated.key());
    }

    @Test
    void aBlockPlacedOnAShipUnderSustainedFireIsStillDiscovered() {
        // The owner's Endeavour, close to the USS Cosco: every hit on her hull is a structure change, every
        // tick, and a phaser placed on her meanwhile was never registered. A structure change used to restart
        // the ship's discovery walk from the start of its region, so a walk that needed more than one tick's
        // budget was restarted before it reached the new block, every tick, for as long as the fire went on.
        Fixture fixture = fixtureWithOneShip();
        drainDiscovery(fixture.discovery(), fixture.world().tick(), 31);
        BlockCell hit = new BlockCell(0, 8, 0);
        BlockCell farHit = new BlockCell(15, 8, 15);
        fixture.world().authorBlockChange(fixture.first(), new BlockMutation.RemoveBlock(farHit));
        fixture.world().authorBlockChange(
                fixture.first(), new BlockMutation.SetBlock(FakeShipWorld.PLATE_HATCH, FakeShipWorld.STONE));
        boolean present = true;
        for (int tick = 0; tick < 200; tick++) {
            present = !present;
            fixture.world().authorBlockChange(fixture.first(), present
                    ? new BlockMutation.SetBlock(hit, FakeShipWorld.STONE)
                    : new BlockMutation.RemoveBlock(hit));
            fixture.discovery().processDiscovery(fixture.world().tick(), 17);
        }
        assertFalse(fixture.registry().inRegion(fixture.first(), BlockRegion.of(FakeShipWorld.PLATE_HATCH))
                .orElseThrow().isEmpty(), "the block placed under fire was discovered");
        assertTrue(fixture.registry().inRegion(fixture.first(), BlockRegion.of(farHit)).orElseThrow().isEmpty(),
                "and the block shot away under fire was removed");
    }

    @Test
    void coalescedPathologicalBurstConvergesToOfflineReconstructionOracle() {
        Fixture fixture = fixtureWithOneShip();
        drainDiscovery(fixture.discovery(), fixture.world().tick(), 31);
        Set<BlockCell> oracle = occupiedPlateCells();
        Random random = new Random(10L);
        long plan = 1L;

        for (int batch = 0; batch < 100; batch++) {
            Map<BlockCell, BlockMutation> mutations = new LinkedHashMap<>();
            while (mutations.size() < 12) {
                BlockCell cell = new BlockCell(random.nextInt(16), 8, random.nextInt(16));
                if (random.nextBoolean()) {
                    oracle.add(cell);
                    mutations.put(cell, new BlockMutation.SetBlock(cell, FakeShipWorld.STONE));
                } else {
                    oracle.remove(cell);
                    mutations.put(cell, new BlockMutation.RemoveBlock(cell));
                }
            }
            fixture.world().blocks().commit(new BlockMutationPlan(
                    fixture.world().handleOf(fixture.first()),
                    new PlanId(plan++),
                    List.copyOf(mutations.values()))).orElseThrow();
        }

        int guard = 0;
        while (fixture.discovery().hasPendingDiscovery()) {
            DiscoveryTickResult result =
                    fixture.discovery().processDiscovery(fixture.world().tick(), 13);
            assertTrue(result.examinedCells() <= 13);
            assertTrue(++guard < 100);
        }
        Set<BlockCell> incremental = new LinkedHashSet<>();
        for (ComponentRecord record : fixture.registry().recordsOf(fixture.first())) {
            incremental.add(record.placement().cell());
        }
        assertEquals(oracle, incremental);
        assertTrue(fixture.discovery().invalidations().maxObserved()
                <= fixture.discovery().invalidations().capacity());
    }

    @Test
    void discoveryAdmissionOverflowRetainsAWholeShipRetryAndEventuallyConverges() {
        FakeShipWorld world = new FakeShipWorld();
        ShipKey first = world.addPlateShip(
                FakeShipWorld.OVERWORLD,
                new dev.voidcraft.model.space.WorldPoint(0, 70, 0),
                1.0);
        ShipKey second = world.addPlateShip(
                FakeShipWorld.OVERWORLD,
                new dev.voidcraft.model.space.WorldPoint(100, 70, 0),
                1.0);
        ComponentRegistry registry = new ComponentRegistry(ProbeTypes.catalog());
        IncrementalComponentDiscovery discovery = new IncrementalComponentDiscovery(
                registry,
                discoveryCatalog(),
                world.blocks(),
                world.lifecycle(),
                1,
                262_144L,
                new dev.voidcraft.domain.component.BoundedInvalidationQueue(8),
                new dev.voidcraft.domain.component.BoundedCausalJournal(
                        dev.voidcraft.domain.component.CausalJournalLimits.patrol()));

        assertTrue(discovery.scheduleAssembly(world.handleOf(first), world.tick()));
        assertTrue(discovery.scheduleAssembly(world.handleOf(second), world.tick()));
        assertTrue(discovery.discoveryDegraded(second));
        drainDiscovery(discovery, world.tick(), 17);

        assertEquals(255, registry.countOf(first));
        assertEquals(255, registry.countOf(second));
        assertFalse(discovery.discoveryDegraded(second));
    }

    @Test
    void unloadReloadPreservesKeysAndUnresolvedSplitInvalidatesWithoutDeleting() {
        Fixture fixture = fixtureWithOneShip();
        drainDiscovery(fixture.discovery(), fixture.world().tick(), 32);
        ComponentRecord before = at(fixture.registry(), fixture.first(), new BlockCell(1, 8, 1));
        int count = fixture.registry().recordsOf(fixture.first()).size();

        fixture.world().advanceTick();
        fixture.world().suspend(fixture.first());
        fixture.world().reload(fixture.first());
        drainDiscovery(fixture.discovery(), fixture.world().tick(), 19);

        assertEquals(before.key(), at(
                        fixture.registry(), fixture.first(), before.placement().cell())
                .key());
        assertEquals(count, fixture.registry().recordsOf(fixture.first()).size());

        fixture.world().unresolvedSplit(fixture.first());
        assertTrue(fixture.discovery().ownershipInvalidated(fixture.first()));
        assertEquals(count, fixture.registry().recordsOf(fixture.first()).size());
    }

    @Test
    void splitAndMergeMigrationIsBudgetedAndPreservesStableComponentKeys() {
        FakeShipWorld world = new FakeShipWorld();
        ShipKey source = world.addPlateShip(
                FakeShipWorld.OVERWORLD,
                new dev.voidcraft.model.space.WorldPoint(0, 70, 0),
                1.0);
        ShipKey target = world.addPlateShip(
                FakeShipWorld.OVERWORLD,
                new dev.voidcraft.model.space.WorldPoint(100, 70, 0),
                1.0);
        ComponentRegistry registry = new ComponentRegistry(ProbeTypes.catalog(), 1L, 64);
        IncrementalComponentDiscovery discovery = discovery(world, registry);
        assertTrue(discovery.scheduleAssembly(world.handleOf(source), world.tick()));
        assertTrue(discovery.scheduleAssembly(world.handleOf(target), world.tick()));
        drainDiscovery(discovery, world.tick(), 37);

        BlockRegion migratedRegion = BlockRegion.between(
                new BlockCell(0, 8, 0), new BlockCell(7, 8, 15));
        ComponentRecord explicit = registry.register(
                source,
                ProbeTypes.MARKER,
                new ComponentPlacement(new BlockCell(0, 8, 0), new ModelVector(0, 1, 0)),
                FULL,
                ComponentOperatingState.OPERATIONAL,
                Optional.empty(),
                ComponentCause.EXPLICIT_MUTATION,
                world.tick()).orElseThrow();
        Set<ComponentKey> originalKeys = registry.recordsOf(source).stream()
                .filter(record -> migratedRegion.contains(record.placement().cell()))
                .map(ComponentRecord::key)
                .collect(java.util.stream.Collectors.toSet());
        assertEquals(129, originalKeys.size());
        world.advanceTick();
        assertTrue(discovery.enqueueOwnershipMigration(
                source,
                target,
                migratedRegion,
                record -> new ComponentPlacement(
                        record.placement().cell().offset(32, 0, 0),
                        record.placement().forward()),
                world.tick()));
        assertTrue(discovery.ownershipInvalidated(source));
        assertTrue(discovery.ownershipInvalidated(target));

        int guard = 0;
        while (discovery.hasPendingOwnership()) {
            DiscoveryTickResult result = discovery.processOwnership(world.tick(), 7);
            assertTrue(result.componentMutations() <= 7);
            assertTrue(result.examinedCells() <= 7);
            assertTrue(++guard < 50);
        }
        assertTrue(originalKeys.stream().allMatch(key -> registry.get(key, target).isAvailable()));
        assertTrue(originalKeys.stream().allMatch(key ->
                registry.get(key, target).orElseThrow().placement().cell().x() >= 32));
        assertEquals(
                dev.voidcraft.model.component.ComponentOrigin.EXPLICIT,
                registry.get(explicit.key(), target).orElseThrow().origin());
        assertEquals(127, registry.recordsOf(source).size());
        assertEquals(384, registry.recordsOf(target).size());

        ComponentKey explainedKey = originalKeys.stream()
                .min(java.util.Comparator.comparingLong(ComponentKey::value))
                .orElseThrow();
        ComponentRecord moved = registry.get(explainedKey, target).orElseThrow();
        world.advanceTick();
        registry.update(
                moved.key(),
                target,
                moved.revision(),
                new ComponentHealth(8, 10),
                ComponentOperatingState.DEGRADED,
                moved.extension(),
                ComponentCause.DAMAGE,
                world.tick()).orElseThrow();
        List<dev.voidcraft.model.telemetry.CausalEntry> explanation =
                discovery.explain(explainedKey, 16);
        assertFalse(explanation.isEmpty());
        assertTrue(explanation.stream().allMatch(entry -> entry.ship().equals(target)));
        assertTrue(explanation.stream().anyMatch(entry -> entry.causeRef().equals(ComponentCause.DAMAGE.name())));
        assertTrue(discovery.journal().details(source).stream()
                .filter(entry -> entry.component().filter(explainedKey::equals).isPresent())
                .filter(entry -> entry.outcome()
                        instanceof dev.voidcraft.model.telemetry.CausalOutcome.Ownership)
                .anyMatch(entry -> entry.region().orElseThrow()
                        .contains(moved.placement().cell().offset(-32, 0, 0))));
        dev.voidcraft.model.telemetry.CausalEntry targetOwnership = discovery.journal().details(target).stream()
                .filter(entry -> entry.component().filter(explainedKey::equals).isPresent())
                .filter(entry -> entry.outcome()
                        instanceof dev.voidcraft.model.telemetry.CausalOutcome.Ownership)
                .findFirst()
                .orElseThrow();
        assertTrue(targetOwnership.region().orElseThrow().contains(moved.placement().cell()));
        assertTrue(targetOwnership.parentSequence().isPresent());
        assertTrue(discovery.journal().details(target).stream().anyMatch(entry ->
                entry.sequence() == targetOwnership.parentSequence().getAsLong()
                        && entry.causeRef().equals("ownership-migration")
                        && entry.region().isEmpty()));

        discovery.markOwnershipResolved(source, world.tick());
        discovery.markOwnershipResolved(target, world.tick());
        assertFalse(discovery.ownershipInvalidated(source));
        assertFalse(discovery.ownershipInvalidated(target));
    }

    @Test
    void aThrowingOwnershipMapperDoesNotAdvancePastUnprocessedRecords() {
        FakeShipWorld world = new FakeShipWorld();
        ShipKey source = world.addPlateShip(
                FakeShipWorld.OVERWORLD,
                new dev.voidcraft.model.space.WorldPoint(0, 70, 0),
                1.0);
        ShipKey target = world.addPlateShip(
                FakeShipWorld.OVERWORLD,
                new dev.voidcraft.model.space.WorldPoint(100, 70, 0),
                1.0);
        ComponentRegistry registry = new ComponentRegistry(ProbeTypes.catalog());
        IncrementalComponentDiscovery discovery = discovery(world, registry);
        discovery.scheduleAssembly(world.handleOf(source), world.tick());
        discovery.scheduleAssembly(world.handleOf(target), world.tick());
        drainDiscovery(discovery, world.tick(), 64);
        BlockRegion region = BlockRegion.between(
                new BlockCell(0, 8, 0), new BlockCell(1, 8, 0));
        Set<ComponentKey> expected = registry.recordsOf(source).stream()
                .filter(record -> region.contains(record.placement().cell()))
                .map(ComponentRecord::key)
                .collect(java.util.stream.Collectors.toSet());
        java.util.concurrent.atomic.AtomicBoolean throwOnce =
                new java.util.concurrent.atomic.AtomicBoolean(true);
        discovery.enqueueOwnershipMigration(
                source,
                target,
                region,
                record -> {
                    if (throwOnce.getAndSet(false)) {
                        throw new IllegalStateException("transient mapper failure");
                    }
                    return record.placement();
                },
                world.tick());

        org.junit.jupiter.api.Assertions.assertThrows(
                IllegalStateException.class,
                () -> discovery.processOwnership(world.tick(), 8));
        while (discovery.hasPendingOwnership()) {
            discovery.processOwnership(world.tick(), 1);
        }
        assertTrue(expected.stream().allMatch(key -> registry.get(key, target).isAvailable()));
    }

    @Test
    void relocationInvalidatesBothOldAndNewShipLocalCells() {
        Fixture fixture = fixtureWithOneShip();
        drainDiscovery(fixture.discovery(), fixture.world().tick(), 32);
        while (fixture.discovery().invalidations().poll().isPresent()) {
            // Drain assembly consequences so this assertion observes only the relocation.
        }
        ComponentRecord before = at(fixture.registry(), fixture.first(), new BlockCell(1, 8, 1));
        BlockCell target = new BlockCell(Integer.MAX_VALUE, Integer.MAX_VALUE, Integer.MAX_VALUE);
        fixture.registry().relocate(
                before.key(),
                before.ship(),
                before.revision(),
                new ComponentPlacement(target, before.placement().forward()),
                ComponentCause.EXPLICIT_MUTATION,
                fixture.world().tick()).orElseThrow();

        List<dev.voidcraft.model.topology.TopologyInvalidation> queued =
                fixture.discovery().queuedInvalidations(fixture.first(), 4);
        assertEquals(2, queued.size());
        assertTrue(queued.stream().anyMatch(invalidation ->
                invalidation.region().orElseThrow().contains(before.placement().cell())));
        assertTrue(queued.stream().anyMatch(invalidation ->
                invalidation.region().orElseThrow().contains(target)));
    }

    @Test
    void aLaterThrowingRegistryListenerCannotPublishFalseCommittedTelemetry() {
        Fixture fixture = fixtureWithOneShip();
        int detailsBefore = fixture.discovery().journal().detailCount();
        int invalidationsBefore = fixture.discovery().invalidations().size();
        fixture.registry().addListener(event -> {
            throw new IllegalStateException("veto after discovery observers were registered");
        });

        org.junit.jupiter.api.Assertions.assertThrows(IllegalStateException.class, () ->
                fixture.registry().register(
                        fixture.first(),
                        ProbeTypes.MARKER,
                        new ComponentPlacement(new BlockCell(40, 8, 40), new ModelVector(0, 1, 0)),
                        FULL,
                        ComponentOperatingState.OPERATIONAL,
                        Optional.empty(),
                        ComponentCause.EXPLICIT_MUTATION,
                        fixture.world().tick()));

        assertEquals(0, fixture.registry().size());
        assertEquals(detailsBefore, fixture.discovery().journal().detailCount());
        assertEquals(invalidationsBefore, fixture.discovery().invalidations().size());
    }

    @Test
    void damageLikeBurstKeepsCausalAndInvalidationRetentionBounded() {
        Fixture fixture = fixtureWithOneShip();
        drainDiscovery(fixture.discovery(), fixture.world().tick(), 32);
        while (fixture.discovery().invalidations().poll().isPresent()) {
            // The bounded consumer below should see only this damage burst.
        }
        fixture.world().advanceTick();
        List<ComponentRecord> records = new ArrayList<>(fixture.registry().recordsOf(fixture.first()));
        Set<ComponentKey> expectedAffected = records.subList(0, 100).stream()
                .map(ComponentRecord::key)
                .collect(java.util.stream.Collectors.toSet());

        for (int i = 0; i < 100; i++) {
            ComponentRecord record = fixture.registry().get(records.get(i).key()).orElseThrow();
            fixture.registry().update(
                    record.key(),
                    record.ship(),
                    record.revision(),
                    new ComponentHealth(9, 10),
                    ComponentOperatingState.DEGRADED,
                    Optional.empty(),
                    ComponentCause.DAMAGE,
                    fixture.world().tick()).orElseThrow();
        }

        assertTrue(fixture.discovery().journal().detailCount() <= 768);
        assertTrue(fixture.discovery().journal().aggregateCount() <= 384);
        assertEquals(0L, fixture.discovery().journal().droppedFacts());
        assertTrue(fixture.discovery().invalidations().size()
                <= fixture.discovery().invalidations().capacity());
        assertFalse(fixture.discovery().explain(records.get(0).key(), 8).isEmpty());
        Set<ComponentKey> downstreamAffected = new LinkedHashSet<>();
        Optional<dev.voidcraft.model.topology.TopologyInvalidation> activeInvalidation =
                Optional.empty();
        Optional<ComponentKey> downstreamCursor = Optional.empty();
        while (activeInvalidation.isPresent() || fixture.discovery().invalidations().size() > 0) {
            int examinedComponents = 0;
            while (examinedComponents < 7) {
                if (activeInvalidation.isEmpty()) {
                    activeInvalidation = fixture.discovery().invalidations().poll();
                    downstreamCursor = Optional.empty();
                    if (activeInvalidation.isEmpty()) {
                        break;
                    }
                }
                dev.voidcraft.model.topology.TopologyInvalidation invalidation =
                        activeInvalidation.orElseThrow();
                if (invalidation.component().isPresent()) {
                    ComponentKey key = invalidation.component().orElseThrow();
                    dev.voidcraft.model.component.ComponentResult<ComponentRecord> component =
                            fixture.registry().get(key);
                    if (component.isAvailable()
                            && component.orElseThrow().health().current() == 9) {
                        downstreamAffected.add(key);
                    }
                    examinedComponents++;
                    activeInvalidation = Optional.empty();
                    continue;
                }
                dev.voidcraft.domain.component.ComponentCursorPage page =
                        fixture.registry().snapshotRecordsAfter(
                                fixture.first(), downstreamCursor, 7 - examinedComponents);
                page.matches().stream()
                        .filter(record -> invalidation.wholeShip()
                                || invalidation.region().orElseThrow().contains(record.placement().cell()))
                        .filter(record -> record.health().current() == 9)
                        .map(ComponentRecord::key)
                        .forEach(downstreamAffected::add);
                examinedComponents += page.examined();
                if (page.exhausted()) {
                    activeInvalidation = Optional.empty();
                    downstreamCursor = Optional.empty();
                } else {
                    downstreamCursor = page.lastExamined();
                }
            }
            assertTrue(examinedComponents <= 7);
        }
        assertEquals(expectedAffected, downstreamAffected);

        String expectedChecksum = expectedAffected.stream()
                .sorted(java.util.Comparator.comparingLong(ComponentKey::value))
                .map(key -> key.value() + ":9:2")
                .collect(java.util.stream.Collectors.joining("|"));
        String actualChecksum = fixture.registry().recordsOf(fixture.first()).stream()
                .filter(record -> record.health().current() == 9)
                .sorted(java.util.Comparator.comparingLong(record -> record.key().value()))
                .map(record -> record.key().value()
                        + ":" + record.health().current()
                        + ":" + record.revision().value())
                .collect(java.util.stream.Collectors.joining("|"));
        assertEquals(expectedChecksum, actualChecksum);
        assertEquals(155, fixture.registry().recordsOf(fixture.first()).stream()
                .filter(record -> record.health().current() == 10)
                .count());
    }

    @Test
    void discoveredReloadAllowsOnlyBoundedIndexReadsBeforePublication() {
        Fixture fixture = fixtureWithOneShip();
        drainDiscovery(fixture.discovery(), fixture.world().tick(), 32);
        fixture.world().suspend(fixture.first());
        fixture.world().beginReload(fixture.first());
        ShipHandle discovered = fixture.world().handleOf(fixture.first());

        assertTrue(fixture.discovery().hasPendingDiscovery());
        assertFalse(fixture.discovery().readyForActivation(discovered));
        assertTrue(fixture.world().blocks().extentOf(discovered).isAvailable());
        DiscoveryTickResult firstPage =
                fixture.discovery().processDiscovery(fixture.world().tick(), 7);
        assertTrue(firstPage.examinedCells() <= 7);
        assertFalse(fixture.discovery().readyForActivation(discovered));

        drainDiscovery(fixture.discovery(), fixture.world().tick(), 7);
        assertTrue(fixture.discovery().readyForActivation(discovered));
        fixture.world().publishReloadIndex(fixture.first());
        assertTrue(fixture.world().directory().resolve(fixture.first()).isAvailable());
    }

    @Test
    void aSingleOversizedInitialEventCollapsesBeforeItsFirstCursor() {
        FakeShipWorld world = FakeShipWorld.withOnePlateShip();
        ShipKey ship = world.directory().resolve(new ShipKey(1L)).orElseThrow().ship();
        ComponentRegistry registry = new ComponentRegistry(ProbeTypes.catalog());
        IncrementalComponentDiscovery discovery = new IncrementalComponentDiscovery(
                registry,
                discoveryCatalog(),
                world.blocks(),
                world.lifecycle(),
                4,
                10L,
                new BoundedInvalidationQueue(8),
                new BoundedCausalJournal(CausalJournalLimits.patrol()));
        discovery.onStructureChanged(new ShipStructureChange(
                world.handleOf(ship),
                BlockRegion.between(new BlockCell(0, 8, 0), new BlockCell(100, 8, 0)),
                StructureChangeKind.BLOCKS_MIXED,
                world.tick(),
                Optional.empty()));

        assertTrue(discovery.queuedInvalidations(ship, 4).stream()
                .anyMatch(dev.voidcraft.model.topology.TopologyInvalidation::wholeShip));
        DiscoveryTickResult first = discovery.processDiscovery(world.tick(), 1);
        assertTrue(first.examinedCells() <= 1);
        drainDiscovery(discovery, world.tick(), 13);
        assertEquals(255, registry.countOf(ship));
    }

    @Test
    void coalescedCausalRootDescribesTheEntireMergedRegion() {
        Fixture fixture = fixtureWithOneShip();
        drainDiscovery(fixture.discovery(), fixture.world().tick(), 32);
        fixture.world().advanceTick();
        BlockCell first = new BlockCell(0, 8, 0);
        BlockCell second = new BlockCell(15, 8, 15);
        fixture.world().authorBlockChange(
                fixture.first(), new BlockMutation.SetBlock(first, FakeShipWorld.STONE));
        fixture.world().authorBlockChange(
                fixture.first(), new BlockMutation.SetBlock(second, FakeShipWorld.STONE));

        dev.voidcraft.model.telemetry.CausalEntry coalesced = fixture.discovery().journal()
                .details(fixture.first())
                .stream()
                .filter(entry -> entry.causeRef().equals("coalesced-structure"))
                .reduce((ignored, newest) -> newest)
                .orElseThrow();
        assertTrue(coalesced.region().orElseThrow().contains(first));
        assertTrue(coalesced.region().orElseThrow().contains(second));
    }

    @Test
    void retirementDropsLiveComponentsAndQueuesDurableDeletion() {
        Fixture fixture = fixtureWithOneShip();
        drainDiscovery(fixture.discovery(), fixture.world().tick(), 32);
        fixture.registry().markClean(fixture.first());

        fixture.world().retire(fixture.first());

        assertEquals(0, fixture.registry().countOf(fixture.first()));
        assertTrue(fixture.registry().dirtyShips().contains(fixture.first()));
        assertTrue(fixture.discovery().journal().details(fixture.first()).isEmpty());
        assertEquals(0, fixture.discovery().invalidations().size());
    }

    private static Fixture fixtureWithOneShip() {
        FakeShipWorld world = FakeShipWorld.withOnePlateShip();
        ShipKey ship = world.directory().resolve(new ShipKey(1L)).orElseThrow().ship();
        ComponentRegistry registry = new ComponentRegistry(ProbeTypes.catalog());
        IncrementalComponentDiscovery discovery = discovery(world, registry);
        assertTrue(discovery.scheduleAssembly(world.handleOf(ship), world.tick()));
        return new Fixture(world, ship, registry, discovery);
    }

    private static IncrementalComponentDiscovery discovery(
            FakeShipWorld world, ComponentRegistry registry) {
        return new IncrementalComponentDiscovery(
                registry, discoveryCatalog(), world.blocks(), world.lifecycle());
    }

    private static ComponentDiscoveryCatalog discoveryCatalog() {
        ComponentDiscoveryCatalog catalog = new ComponentDiscoveryCatalog();
        catalog.register(
                FakeShipWorld.STONE,
                ProbeTypes.MARKER,
                Set.of(
                        InvalidationTopic.COMPONENT_INDEX,
                        InvalidationTopic.POWER_TOPOLOGY,
                        InvalidationTopic.ATMOSPHERE_TOPOLOGY,
                        InvalidationTopic.DAMAGE_TOPOLOGY,
                        InvalidationTopic.SENSOR_TOPOLOGY),
                sample -> Optional.of(new DiscoveredComponent(
                        ProbeTypes.MARKER,
                        new ComponentPlacement(sample.cell(), new ModelVector(0, 1, 0)),
                        FULL,
                        ComponentOperatingState.OPERATIONAL,
                        Optional.empty())));
        return catalog;
    }

    private static void drainDiscovery(
            IncrementalComponentDiscovery discovery, TickStamp tick, int budget) {
        int guard = 0;
        while (discovery.hasPendingDiscovery()) {
            DiscoveryTickResult result = discovery.processDiscovery(tick, budget);
            assertTrue(result.examinedCells() <= budget);
            assertTrue(++guard < 1_000);
        }
    }

    private static ComponentRecord at(ComponentRegistry registry, ShipKey ship, BlockCell cell) {
        return registry.inRegion(ship, BlockRegion.of(cell)).orElseThrow().stream()
                .findFirst()
                .orElseThrow();
    }

    private static Set<BlockCell> occupiedPlateCells() {
        Set<BlockCell> occupied = new LinkedHashSet<>();
        for (int x = 0; x < 16; x++) {
            for (int z = 0; z < 16; z++) {
                BlockCell cell = new BlockCell(x, 8, z);
                if (!cell.equals(FakeShipWorld.PLATE_HATCH)) {
                    occupied.add(cell);
                }
            }
        }
        return occupied;
    }

    private record Fixture(
            FakeShipWorld world,
            ShipKey first,
            ComponentRegistry registry,
            IncrementalComponentDiscovery discovery) {
    }
}
