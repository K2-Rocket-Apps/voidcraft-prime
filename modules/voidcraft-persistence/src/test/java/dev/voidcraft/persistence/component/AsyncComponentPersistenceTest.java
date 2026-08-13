package dev.voidcraft.persistence.component;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.component.ComponentRegistry;
import dev.voidcraft.domain.component.fixture.ProbeTypes;
import dev.voidcraft.model.component.ComponentCause;
import dev.voidcraft.model.component.ComponentHealth;
import dev.voidcraft.model.component.ComponentOperatingState;
import dev.voidcraft.model.component.ComponentPlacement;
import dev.voidcraft.model.component.ComponentRecord;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.time.TickStamp;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class AsyncComponentPersistenceTest {

    @Test
    void immutableSnapshotWritesOffThreadAndAcknowledgesOnTheGameThread(@TempDir Path directory) {
        ComponentRegistry registry = new ComponentRegistry(ProbeTypes.catalog());
        ShipKey ship = new ShipKey(1L);
        registry.register(
                ship,
                ProbeTypes.MARKER,
                new ComponentPlacement(new BlockCell(1, 2, 3), new ModelVector(0, 1, 0)),
                new ComponentHealth(10, 10),
                ComponentOperatingState.OPERATIONAL,
                Optional.empty(),
                ComponentCause.FIXTURE,
                new TickStamp(1L)).orElseThrow();
        FileComponentStore store = new FileComponentStore(
                directory, new ComponentCodec(ProbeTypes.catalog()));
        AsyncComponentPersistence persistence = new AsyncComponentPersistence(store);
        List<Throwable> failures = new ArrayList<>();

        persistence.capture(registry);
        long deadline = System.nanoTime() + java.util.concurrent.TimeUnit.SECONDS.toNanos(5);
        while (!registry.dirtyShips().isEmpty() && System.nanoTime() < deadline) {
            persistence.drain(registry, failures::add);
            Thread.onSpinWait();
        }
        persistence.flush(registry, failures::add);

        assertTrue(failures.isEmpty());
        assertTrue(registry.dirtyShips().isEmpty());
        ComponentRegistry restored = new ComponentRegistry(ProbeTypes.catalog());
        new ComponentPersister(store).loadAll(restored);
        assertEquals(1, restored.countOf(ship));
    }

    @Test
    void captureExaminesNoMoreThanItsPerTickRecordBudget(@TempDir Path directory) {
        ComponentRegistry registry = new ComponentRegistry(ProbeTypes.catalog());
        ShipKey ship = new ShipKey(1L);
        for (int i = 0; i < 20; i++) {
            registry.register(
                    ship,
                    ProbeTypes.MARKER,
                    new ComponentPlacement(new BlockCell(i, 0, 0), new ModelVector(0, 1, 0)),
                    new ComponentHealth(10, 10),
                    ComponentOperatingState.OPERATIONAL,
                    Optional.empty(),
                    ComponentCause.FIXTURE,
                    new TickStamp(1L)).orElseThrow();
        }
        FileComponentStore store = new FileComponentStore(
                directory, new ComponentCodec(ProbeTypes.catalog()));
        AsyncComponentPersistence persistence = new AsyncComponentPersistence(store, 3);
        List<Throwable> failures = new ArrayList<>();
        long deadline = System.nanoTime() + java.util.concurrent.TimeUnit.SECONDS.toNanos(5);

        while (!registry.dirtyShips().isEmpty() && System.nanoTime() < deadline) {
            assertTrue(persistence.capture(registry) <= 3);
            persistence.drain(registry, failures::add);
            Thread.onSpinWait();
        }
        persistence.flush(registry, failures::add);

        assertTrue(failures.isEmpty());
        assertTrue(registry.dirtyShips().isEmpty());
        ComponentRegistry restored = new ComponentRegistry(ProbeTypes.catalog());
        new ComponentPersister(store).loadAll(restored);
        assertEquals(20, restored.countOf(ship));
    }

    @Test
    void generationChangeRestartsPartialCaptureBeforeAnotherPage(@TempDir Path directory) {
        ComponentRegistry registry = new ComponentRegistry(ProbeTypes.catalog());
        ShipKey ship = new ShipKey(1L);
        ComponentRecord first = registry.register(
                ship,
                ProbeTypes.MARKER,
                new ComponentPlacement(new BlockCell(0, 0, 0), new ModelVector(0, 1, 0)),
                new ComponentHealth(10, 10),
                ComponentOperatingState.OPERATIONAL,
                Optional.empty(),
                ComponentCause.FIXTURE,
                new TickStamp(1L)).orElseThrow();
        registry.register(
                ship,
                ProbeTypes.MARKER,
                new ComponentPlacement(new BlockCell(1, 0, 0), new ModelVector(0, 1, 0)),
                new ComponentHealth(10, 10),
                ComponentOperatingState.OPERATIONAL,
                Optional.empty(),
                ComponentCause.FIXTURE,
                new TickStamp(1L)).orElseThrow();
        FileComponentStore store = new FileComponentStore(
                directory, new ComponentCodec(ProbeTypes.catalog()));
        AsyncComponentPersistence persistence = new AsyncComponentPersistence(store, 1, 2);
        List<Throwable> failures = new ArrayList<>();

        assertEquals(1, persistence.capture(registry));
        for (int revision = 2; revision <= 20; revision++) {
            ComponentRecord current = registry.get(first.key()).orElseThrow();
            registry.update(
                    current.key(),
                    current.ship(),
                    current.revision(),
                    new ComponentHealth(revision == 20 ? 9 : 10, 10),
                    revision == 20
                            ? ComponentOperatingState.DEGRADED
                            : ComponentOperatingState.OPERATIONAL,
                    current.extension(),
                    ComponentCause.DAMAGE,
                    new TickStamp(revision)).orElseThrow();
            assertEquals(1, persistence.capture(registry));
            persistence.drain(registry, failures::add);
        }
        long deadline = System.nanoTime() + java.util.concurrent.TimeUnit.SECONDS.toNanos(5);
        while (!registry.dirtyShips().isEmpty() && System.nanoTime() < deadline) {
            assertTrue(persistence.capture(registry) <= 1);
            persistence.drain(registry, failures::add);
            Thread.onSpinWait();
        }
        persistence.flush(registry, failures::add);

        assertTrue(failures.isEmpty());
        assertTrue(registry.dirtyShips().isEmpty());
        ComponentRegistry restored = new ComponentRegistry(ProbeTypes.catalog());
        new ComponentPersister(store).loadAll(restored);
        assertEquals(2, restored.countOf(ship));
        ComponentRecord restoredFirst = restored.get(first.key()).orElseThrow();
        assertEquals(9, restoredFirst.health().current());
        assertEquals(20L, restoredFirst.revision().value());
    }

    @Test
    void captureStateCeilingFailsWithoutAcknowledgingTheDirtyShip(@TempDir Path directory) {
        ComponentRegistry registry = new ComponentRegistry(ProbeTypes.catalog());
        ShipKey ship = new ShipKey(1L);
        for (int i = 0; i < 3; i++) {
            registry.register(
                    ship,
                    ProbeTypes.MARKER,
                    new ComponentPlacement(new BlockCell(i, 0, 0), new ModelVector(0, 1, 0)),
                    new ComponentHealth(10, 10),
                    ComponentOperatingState.OPERATIONAL,
                    Optional.empty(),
                    ComponentCause.FIXTURE,
                    new TickStamp(1L)).orElseThrow();
        }
        FileComponentStore store = new FileComponentStore(
                directory, new ComponentCodec(ProbeTypes.catalog()));
        AsyncComponentPersistence persistence = new AsyncComponentPersistence(store, 1, 2);
        List<Throwable> failures = new ArrayList<>();

        assertEquals(1, persistence.capture(registry));
        assertEquals(1, persistence.capture(registry));
        assertEquals(1, persistence.capture(registry));
        persistence.drain(registry, failures::add);

        assertEquals(1, failures.size());
        assertTrue(failures.get(0).getMessage().contains("2-record limit"));
        assertTrue(registry.dirtyShips().contains(ship));
        assertTrue(store.loadShip(ship).isEmpty());
        persistence.flush(registry, failures::add);
    }

    @Test
    void retirementDeletesTheDurableShipFile(@TempDir Path directory) {
        ComponentRegistry registry = new ComponentRegistry(ProbeTypes.catalog());
        ShipKey ship = new ShipKey(1L);
        registry.register(
                ship,
                ProbeTypes.MARKER,
                new ComponentPlacement(new BlockCell(0, 0, 0), new ModelVector(0, 1, 0)),
                new ComponentHealth(10, 10),
                ComponentOperatingState.OPERATIONAL,
                Optional.empty(),
                ComponentCause.FIXTURE,
                new TickStamp(1L)).orElseThrow();
        FileComponentStore store = new FileComponentStore(
                directory, new ComponentCodec(ProbeTypes.catalog()));
        new ComponentPersister(store).saveDirty(registry);
        assertTrue(store.loadShip(ship).isPresent());
        registry.retireShip(ship);
        AsyncComponentPersistence persistence = new AsyncComponentPersistence(store, 1);
        List<Throwable> failures = new ArrayList<>();
        long deadline = System.nanoTime() + java.util.concurrent.TimeUnit.SECONDS.toNanos(5);

        while (!registry.dirtyShips().isEmpty() && System.nanoTime() < deadline) {
            persistence.capture(registry);
            persistence.drain(registry, failures::add);
            Thread.onSpinWait();
        }
        persistence.flush(registry, failures::add);

        assertTrue(failures.isEmpty());
        assertTrue(registry.dirtyShips().isEmpty());
        assertTrue(store.loadShip(ship).isEmpty());
    }
}
