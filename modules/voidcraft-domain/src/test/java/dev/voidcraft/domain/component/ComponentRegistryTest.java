package dev.voidcraft.domain.component;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.component.fixture.ProbeExtension;
import dev.voidcraft.domain.component.fixture.ProbeTypes;
import dev.voidcraft.model.component.ComponentCause;
import dev.voidcraft.model.component.ComponentEvent;
import dev.voidcraft.model.component.ComponentExtension;
import dev.voidcraft.model.component.ComponentFaultCode;
import dev.voidcraft.model.component.ComponentHealth;
import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.component.ComponentOperatingState;
import dev.voidcraft.model.component.ComponentPlacement;
import dev.voidcraft.model.component.ComponentRecord;
import dev.voidcraft.model.component.ComponentResult;
import dev.voidcraft.model.component.ComponentRevision;
import dev.voidcraft.model.component.ComponentTypeId;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockRegion;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.time.TickStamp;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class ComponentRegistryTest {

    private static final ShipKey SHIP = new ShipKey(1L);
    private static final ShipKey OTHER = new ShipKey(2L);
    private static final TickStamp T0 = new TickStamp(0L);
    private static final ComponentHealth FULL = new ComponentHealth(10, 10);
    private static final ComponentPlacement ORIGIN =
            new ComponentPlacement(new BlockCell(0, 0, 0), new ModelVector(1, 0, 0));

    private static ComponentRegistry registry() {
        return new ComponentRegistry(ProbeTypes.catalog());
    }

    private static ComponentResult<ComponentRecord> registerProbe(ComponentRegistry registry, BlockCell cell) {
        return registry.register(
                SHIP,
                ProbeTypes.PROBE,
                new ComponentPlacement(cell, new ModelVector(1, 0, 0)),
                FULL,
                ComponentOperatingState.OPERATIONAL,
                Optional.of(new ProbeExtension(7)),
                ComponentCause.FIXTURE,
                T0);
    }

    private static ComponentResult<ComponentRecord> registerMarker(ComponentRegistry registry, BlockCell cell) {
        return registry.register(
                SHIP,
                ProbeTypes.MARKER,
                new ComponentPlacement(cell, new ModelVector(0, 1, 0)),
                FULL,
                ComponentOperatingState.OPERATIONAL,
                Optional.empty(),
                ComponentCause.FIXTURE,
                T0);
    }

    @Test
    @DisplayName("register mints a stable id and get returns the same record")
    void registerMintsStableIds() {
        ComponentRegistry registry = registry();
        ComponentRecord first = registerProbe(registry, new BlockCell(1, 2, 3)).orElseThrow();
        ComponentRecord second = registerMarker(registry, new BlockCell(4, 5, 6)).orElseThrow();
        assertEquals(new ComponentKey(1L), first.key());
        assertEquals(new ComponentKey(2L), second.key());
        assertEquals(first, registry.get(first.key()).orElseThrow());
        assertEquals(SHIP, first.ship());
        assertEquals(new ComponentRevision(1L), first.revision());
    }

    @Test
    @DisplayName("register, update, and remove each emit a versioned event with cause")
    void mutationsEmitCausedEvents() {
        ComponentRegistry registry = registry();
        List<ComponentEvent> events = new ArrayList<>();
        registry.addListener(events::add);
        ComponentRecord live = registerProbe(registry, new BlockCell(0, 0, 0)).orElseThrow();
        ComponentRecord updated = registry.update(
                live.key(),
                SHIP,
                live.revision(),
                new ComponentHealth(4, 10),
                ComponentOperatingState.DEGRADED,
                Optional.of(new ProbeExtension(8)),
                ComponentCause.EXPLICIT_MUTATION,
                new TickStamp(1L)).orElseThrow();
        registry.remove(updated.key(), SHIP, updated.revision(), ComponentCause.EXPLICIT_MUTATION, new TickStamp(2L));
        ComponentRecord again = registerMarker(registry, new BlockCell(1, 0, 0)).orElseThrow();
        registry.relocate(
                again.key(), SHIP, again.revision(), ORIGIN, ComponentCause.EXPLICIT_MUTATION, new TickStamp(3L))
                .orElseThrow();
        assertEquals(5, events.size());
        assertTrue(events.get(0) instanceof ComponentEvent.Registered);
        assertTrue(events.get(1) instanceof ComponentEvent.Updated);
        assertTrue(events.get(2) instanceof ComponentEvent.Removed);
        assertTrue(events.get(4) instanceof ComponentEvent.Updated);
        assertEquals(ComponentCause.FIXTURE, events.get(0).cause());
        assertEquals(ComponentCause.EXPLICIT_MUTATION, events.get(1).cause());
        assertEquals(new ComponentRevision(2L), events.get(1).revision());
        assertEquals(ComponentCause.EXPLICIT_MUTATION, events.get(4).cause());
    }

    @Test
    @DisplayName("capability queries return only types that declare the capability")
    void capabilityIndexIsSelective() {
        ComponentRegistry registry = registry();
        ComponentRecord probe = registerProbe(registry, new BlockCell(0, 0, 0)).orElseThrow();
        ComponentRecord marker = registerMarker(registry, new BlockCell(1, 0, 0)).orElseThrow();
        List<ComponentRecord> inspectable = registry.byCapability(SHIP, ProbeTypes.INSPECTABLE);
        List<ComponentRecord> locatable = registry.byCapability(SHIP, ProbeTypes.LOCATABLE);
        assertEquals(List.of(probe), inspectable);
        assertEquals(List.of(probe, marker), locatable);
        assertTrue(registry.byCapability(OTHER, ProbeTypes.LOCATABLE).isEmpty());
    }

    @Test
    @DisplayName("a capability count and first answer as the capability list does, without building it")
    void capabilityCountAndFirstMatchTheList() {
        ComponentRegistry registry = registry();
        assertEquals(0, registry.countByCapability(SHIP, ProbeTypes.LOCATABLE, record -> true));
        assertEquals(Optional.empty(), registry.firstByCapability(SHIP, ProbeTypes.LOCATABLE));
        ComponentRecord first = registerMarker(registry, new BlockCell(0, 0, 0)).orElseThrow();
        for (int x = 1; x < 12; x++) {
            (x % 3 == 0 ? registerProbe(registry, new BlockCell(x, 0, 0))
                    : registerMarker(registry, new BlockCell(x, 0, 0))).orElseThrow();
        }
        registry.remove(first.key(), SHIP, first.revision(), ComponentCause.EXPLICIT_MUTATION, T0).orElseThrow();
        for (var capability : List.of(ProbeTypes.LOCATABLE, ProbeTypes.INSPECTABLE)) {
            List<ComponentRecord> all = registry.byCapability(SHIP, capability);
            assertEquals(all.stream().findFirst(), registry.firstByCapability(SHIP, capability));
            assertEquals(all.size(), registry.countByCapability(SHIP, capability, record -> true));
            assertEquals(all.stream().filter(record -> record.placement().cell().x() % 2 == 0).count(),
                    registry.countByCapability(SHIP, capability, record -> record.placement().cell().x() % 2 == 0));
        }
        assertEquals(11, registry.countByCapability(SHIP, ProbeTypes.LOCATABLE, record -> true));
        assertEquals(3, registry.countByCapability(SHIP, ProbeTypes.INSPECTABLE, record -> true));
        assertEquals(0, registry.countByCapability(OTHER, ProbeTypes.LOCATABLE, record -> true));
    }

    @Test
    @DisplayName("a spatial query returns only components whose cells fall inside the region")
    void spatialQueryHonoursRegionBounds() {
        ComponentRegistry registry = registry();
        ComponentRecord inside = registerProbe(registry, new BlockCell(0, 0, 0)).orElseThrow();
        registerMarker(registry, new BlockCell(100, 0, 0)).orElseThrow();
        ComponentRecord alsoInside = registerProbe(registry, new BlockCell(2, 0, 2)).orElseThrow();
        List<ComponentRecord> found = registry.inRegion(
                SHIP, BlockRegion.between(new BlockCell(0, 0, 0), new BlockCell(2, 0, 2))).orElseThrow();
        assertEquals(List.of(inside, alsoInside), found);
    }

    @Test
    @DisplayName("relocate updates the spatial index and advances the revision")
    void relocateMovesTheIndexedCell() {
        ComponentRegistry registry = registry();
        ComponentRecord live = registerProbe(registry, new BlockCell(0, 0, 0)).orElseThrow();
        ComponentPlacement moved =
                new ComponentPlacement(new BlockCell(32, 0, 0), new ModelVector(0, 0, 1));
        ComponentRecord after = registry.relocate(
                live.key(), SHIP, live.revision(), moved, ComponentCause.EXPLICIT_MUTATION, T0)
                .orElseThrow();
        assertEquals(new ComponentRevision(2L), after.revision());
        assertEquals(moved, after.placement());
        assertTrue(registry.inRegion(SHIP, BlockRegion.of(new BlockCell(0, 0, 0))).orElseThrow().isEmpty());
        assertEquals(List.of(after),
                registry.inRegion(SHIP, BlockRegion.of(new BlockCell(32, 0, 0))).orElseThrow());
    }

    @Test
    @DisplayName("a region query that would return more than the bound fails rather than truncating")
    void oversizedRegionQueryFailsSafely() {
        ComponentRegistry registry = new ComponentRegistry(ProbeTypes.catalog(), 1L, 1);
        registerProbe(registry, new BlockCell(0, 0, 0)).orElseThrow();
        registerMarker(registry, new BlockCell(1, 0, 0)).orElseThrow();
        ComponentResult<List<ComponentRecord>> result = registry.inRegion(
                SHIP, BlockRegion.between(new BlockCell(0, 0, 0), new BlockCell(8, 8, 8)));
        assertFalse(result.isAvailable());
        assertEquals(ComponentFaultCode.REQUEST_TOO_LARGE, result.fault().orElseThrow().code());
    }

    @Test
    @DisplayName("duplicate restore, wrong-ship, stale revision, unknown type, and missing extension fail safely")
    void invalidMutationsFailSafely() {
        ComponentRegistry registry = registry();
        ComponentRecord live = registerProbe(registry, new BlockCell(0, 0, 0)).orElseThrow();

        ComponentResult<ComponentRecord> unknownType = registry.register(
                SHIP,
                new ComponentTypeId("voidcraft", "no-such-type"),
                ORIGIN,
                FULL,
                ComponentOperatingState.OPERATIONAL,
                Optional.empty(),
                ComponentCause.EXPLICIT_MUTATION,
                T0);
        assertEquals(ComponentFaultCode.UNKNOWN_TYPE, unknownType.fault().orElseThrow().code());

        ComponentResult<ComponentRecord> missingExtension = registry.register(
                SHIP,
                ProbeTypes.PROBE,
                ORIGIN,
                FULL,
                ComponentOperatingState.OPERATIONAL,
                Optional.empty(),
                ComponentCause.FIXTURE,
                T0);
        assertEquals(ComponentFaultCode.UNSUPPORTED_EXTENSION, missingExtension.fault().orElseThrow().code());

        ComponentResult<ComponentRecord> wrongShip = registry.update(
                live.key(),
                OTHER,
                live.revision(),
                FULL,
                ComponentOperatingState.OPERATIONAL,
                Optional.of(new ProbeExtension(1)),
                ComponentCause.EXPLICIT_MUTATION,
                T0);
        assertEquals(ComponentFaultCode.WRONG_SHIP, wrongShip.fault().orElseThrow().code());

        ComponentResult<ComponentRecord> stale = registry.update(
                live.key(),
                SHIP,
                new ComponentRevision(99L),
                new ComponentHealth(1, 10),
                ComponentOperatingState.DEGRADED,
                Optional.of(new ProbeExtension(1)),
                ComponentCause.EXPLICIT_MUTATION,
                T0);
        assertEquals(ComponentFaultCode.STALE_REVISION, stale.fault().orElseThrow().code());
        assertEquals(live, registry.get(live.key()).orElseThrow());

        ComponentResult<List<ComponentRecord>> duplicate = registry.restoreShip(SHIP, List.of(live));
        assertEquals(ComponentFaultCode.DUPLICATE_ID, duplicate.fault().orElseThrow().code());

        assertEquals(ComponentFaultCode.STALE_REVISION, registry.relocate(
                live.key(), SHIP, new ComponentRevision(99L), ORIGIN, ComponentCause.EXPLICIT_MUTATION, T0)
                .fault().orElseThrow().code());
        assertEquals(ComponentFaultCode.WRONG_SHIP, registry.relocate(
                live.key(), OTHER, live.revision(), ORIGIN, ComponentCause.EXPLICIT_MUTATION, T0)
                .fault().orElseThrow().code());
        assertEquals(live, registry.get(live.key()).orElseThrow());

        ComponentResult<ComponentRecord> impostor = registry.update(
                live.key(),
                SHIP,
                live.revision(),
                FULL,
                ComponentOperatingState.OPERATIONAL,
                Optional.of(new ImpostorExtension()),
                ComponentCause.EXPLICIT_MUTATION,
                T0);
        assertEquals(ComponentFaultCode.UNSUPPORTED_EXTENSION, impostor.fault().orElseThrow().code());
        assertEquals(live, registry.get(live.key()).orElseThrow());

        assertEquals(ComponentFaultCode.COMPONENT_UNKNOWN,
                registry.get(new ComponentKey(99L)).fault().orElseThrow().code());
    }

    @Test
    @DisplayName("drop and restore round-trip keeps keys, revisions, and extension state")
    void dropAndRestoreRoundTrip() {
        ComponentRegistry registry = registry();
        List<ComponentEvent> events = new ArrayList<>();
        registry.addListener(events::add);
        ComponentRecord original = registerProbe(registry, new BlockCell(3, 4, 5)).orElseThrow();
        events.clear();
        List<ComponentRecord> snapshot = registry.dropLiveState(SHIP);
        assertTrue(registry.get(original.key()).fault().isPresent());
        ComponentRegistry rehydrated = registry();
        List<ComponentEvent> restoreEvents = new ArrayList<>();
        rehydrated.addListener(restoreEvents::add);
        List<ComponentRecord> restored = rehydrated.restoreShip(SHIP, snapshot).orElseThrow();
        assertEquals(original.key(), restored.get(0).key());
        assertEquals(original.revision(), restored.get(0).revision());
        assertEquals(original.extension(), restored.get(0).extension());
        assertEquals(2L, rehydrated.nextKeyValue());
        assertTrue(events.isEmpty());
        assertTrue(restoreEvents.isEmpty());
    }

    @Test
    @DisplayName("a restore list that repeats a key is refused atomically")
    void restoreRejectsDuplicateKeysInTheIncomingList() {
        ComponentRegistry registry = registry();
        ComponentRecord live = registerProbe(registry, new BlockCell(0, 0, 0)).orElseThrow();
        List<ComponentRecord> snapshot = registry.dropLiveState(SHIP);
        ComponentResult<List<ComponentRecord>> result =
                registry.restoreShip(SHIP, List.of(snapshot.get(0), snapshot.get(0)));
        assertEquals(ComponentFaultCode.DUPLICATE_ID, result.fault().orElseThrow().code());
        assertEquals(0, registry.size());
        assertEquals(live.key(), snapshot.get(0).key());
    }

    @Test
    @DisplayName("a throwing listener rolls back the mutation and does not leave a live component")
    void throwingListenerRollsBack() {
        ComponentRegistry registry = registry();
        java.util.concurrent.atomic.AtomicBoolean blow = new java.util.concurrent.atomic.AtomicBoolean(true);
        registry.addListener(event -> {
            if (blow.get()) {
                throw new IllegalStateException("listener refused the commit");
            }
        });
        org.junit.jupiter.api.Assertions.assertThrows(
                IllegalStateException.class, () -> registerProbe(registry, new BlockCell(0, 0, 0)));
        assertEquals(0, registry.size());
        assertEquals(2L, registry.nextKeyValue());
        blow.set(false);
        ComponentRecord live = registerProbe(registry, new BlockCell(0, 0, 0)).orElseThrow();
        assertEquals(new ComponentKey(2L), live.key());
    }

    @Test
    @DisplayName("a removed component's key is never reused, even after drop")
    void removedKeysAreNotReused() {
        ComponentRegistry registry = registry();
        ComponentRecord first = registerProbe(registry, new BlockCell(0, 0, 0)).orElseThrow();
        registry.remove(first.key(), SHIP, first.revision(), ComponentCause.EXPLICIT_MUTATION, T0);
        ComponentRecord second = registerMarker(registry, new BlockCell(1, 0, 0)).orElseThrow();
        assertEquals(new ComponentKey(2L), second.key());
        registry.advanceNextKeyToAtLeast(10L);
        ComponentRecord third = registerProbe(registry, new BlockCell(2, 0, 0)).orElseThrow();
        assertEquals(new ComponentKey(10L), third.key());
    }

    @Test
    @DisplayName("dirty tracking names only ships that mutated since they were marked clean")
    void dirtyTrackingIsPerShip() {
        ComponentRegistry registry = registry();
        registerProbe(registry, new BlockCell(0, 0, 0)).orElseThrow();
        assertEquals(java.util.Set.of(SHIP), registry.dirtyShips());
        registry.markClean(SHIP);
        assertTrue(registry.dirtyShips().isEmpty());
        registerMarker(registry, new BlockCell(1, 0, 0)).orElseThrow();
        Optional<ComponentPersistBatch> batch = registry.snapshotDirty();
        assertTrue(batch.isPresent());
        assertEquals(java.util.Set.of(SHIP), java.util.Set.copyOf(
                batch.get().ships().stream().map(ComponentShipPersist::ship).toList()));
        registry.acknowledge(batch.get());
        assertTrue(registry.dirtyShips().isEmpty());
    }

    @Test
    @DisplayName("ownership transfer preserves identity, reindexes both ships, and dirties both snapshots")
    void ownershipTransferPreservesStableIdentity() {
        ComponentRegistry registry = registry();
        List<ComponentEvent> events = new ArrayList<>();
        registry.addListener(events::add);
        ComponentRecord before = registerMarker(registry, new BlockCell(3, 0, 0)).orElseThrow();
        registry.markClean(SHIP);

        ComponentRecord after = registry.transferOwnership(
                before.key(),
                SHIP,
                before.revision(),
                OTHER,
                ComponentCause.OWNERSHIP_RECONCILIATION,
                new TickStamp(1L)).orElseThrow();

        assertEquals(before.key(), after.key());
        assertEquals(OTHER, after.ship());
        assertEquals(before.revision().next(), after.revision());
        assertTrue(registry.recordsOf(SHIP).isEmpty());
        assertEquals(List.of(after), registry.recordsOf(OTHER));
        assertEquals(java.util.Set.of(SHIP, OTHER), registry.dirtyShips());
        assertTrue(events.get(1) instanceof ComponentEvent.OwnershipTransferred);
    }

    private static final class ImpostorExtension implements ComponentExtension {
        @Override
        public ComponentTypeId typeId() {
            return ProbeTypes.PROBE;
        }

        @Override
        public int schemaVersion() {
            return 1;
        }
    }
}
