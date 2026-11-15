package dev.voidcraft.bootstrap.planet;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.condition.ComponentConditionLedger;
import dev.voidcraft.domain.combat.ShipCombatStatusSystem;
import dev.voidcraft.domain.component.ComponentRegistry;
import dev.voidcraft.domain.component.fixture.ProbeTypes;
import dev.voidcraft.domain.planet.PlanetTransferPorts.Progress;
import dev.voidcraft.domain.power.PowerAllocationPersistState;
import dev.voidcraft.domain.power.PowerAllocationSystem;
import dev.voidcraft.domain.power.PowerNetworkSystem;
import dev.voidcraft.domain.power.PowerTopologyBudgets;
import dev.voidcraft.domain.power.PowerTopologyScheduler;
import dev.voidcraft.domain.power.ReactorPersistState;
import dev.voidcraft.domain.power.ReactorThermalSystem;
import dev.voidcraft.domain.power.SpanningForestEngine;
import dev.voidcraft.domain.shield.ShieldSystem;
import dev.voidcraft.domain.ship.ShipCheckpointPort;
import dev.voidcraft.model.component.ComponentCause;
import dev.voidcraft.model.component.ComponentHealth;
import dev.voidcraft.model.component.ComponentOperatingState;
import dev.voidcraft.model.component.ComponentPlacement;
import dev.voidcraft.model.planet.PlanetTransfer.Bytes;
import dev.voidcraft.model.planet.PlanetTransfer.Checkpoint;
import dev.voidcraft.model.planet.PlanetTransfer.Fault;
import dev.voidcraft.model.planet.PlanetTransfer.Id;
import dev.voidcraft.model.power.ReactorTuning;
import dev.voidcraft.model.shield.ShieldBankSnapshot;
import dev.voidcraft.model.ship.LifecycleReason;
import dev.voidcraft.model.ship.ShipEpoch;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.ship.ShipLifecycleState;
import dev.voidcraft.model.ship.ShipLifecycleTransition;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.time.TickStamp;
import dev.voidcraft.persistence.combat.CombatStatusCodec;
import dev.voidcraft.persistence.combat.CombatStatusPersister;
import dev.voidcraft.persistence.combat.FileCombatStatusStore;
import dev.voidcraft.persistence.component.AsyncComponentPersistence;
import dev.voidcraft.persistence.component.ComponentCodec;
import dev.voidcraft.persistence.component.FileComponentStore;
import dev.voidcraft.persistence.power.FilePowerAllocationStore;
import dev.voidcraft.persistence.power.FilePowerStore;
import dev.voidcraft.persistence.power.FileReactorStore;
import dev.voidcraft.persistence.power.PowerAllocationFrameCodec;
import dev.voidcraft.persistence.power.PowerAllocationPersister;
import dev.voidcraft.persistence.power.PowerCodec;
import dev.voidcraft.persistence.power.PowerPersister;
import dev.voidcraft.persistence.power.ReactorFrameCodec;
import dev.voidcraft.persistence.power.ReactorPersister;
import dev.voidcraft.persistence.shield.FileShieldStore;
import dev.voidcraft.persistence.shield.ShieldCodec;
import dev.voidcraft.persistence.shield.ShieldPersister;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class PlanetCheckpointsTest {
    private static final ShipKey SHIP = new ShipKey(39);
    private static final ShipHandle HANDLE = new ShipHandle(SHIP, new ShipEpoch(3));
    private static final Id ID = new Id(new UUID(39, 8), 1);
    private static final String BINDING = "test-adapter/700";

    @Test
    void allParticipantsShare128ValuesPerTickAndReadyRequiresWholeBundleValidation(@TempDir Path path)
            throws Exception {
        try (var f = new Fixture(path, 300)) {
            assertEquals(0, f.capture(0, 1).examined());
            assertEquals(0, f.identity.captures);
            assertEquals(128, f.fillTick(1));
            assertEquals(0, f.capture(128, 1).examined());
            assertEquals(128, f.fillTick(2));
            f.blockValidation = true;
            assertEquals(47, f.finishCaptures(3)); // identity 1, components 300, shields 1, combat 1.
            assertEquals(Progress.PENDING, f.capture(0, 3).progress());
            assertEquals(1, f.validationJobs.size());
            f.nextValidation();
            var ready = f.capture(0, 3);
            assertEquals(Progress.READY, ready.progress());
            assertEquals(PlanetCheckpointBundle.PARTICIPANTS,
                    ready.checkpoints().stream().map(Checkpoint::participant).toList());
            assertTrue(ready.checkpoints().stream().allMatch(value -> value.generation() == 3));
            assertEquals(ready.checkpoints(), f.capture(0, 4).checkpoints());
        }
    }

    @Test
    void completedParticipantsAreRevalidatedAndActualIdentityFenceIsNeverJustCached(@TempDir Path path)
            throws Exception {
        try (var f = new Fixture(path.resolve("changed"), 1)) {
            f.awaitReady();
            f.register(2);
            var changed = f.capture(0, 20);
            assertEquals(Fault.CONFLICT, changed.fault());
            assertEquals("components", changed.participant());
            assertTrue(changed.checkpoints().isEmpty());
        }
        try (var f = new Fixture(path.resolve("unfenced"), 1)) {
            f.awaitReady();
            f.identity.ownsFence = false;
            var changed = f.capture(0, 20);
            assertEquals(Fault.CONFLICT, changed.fault());
            assertEquals("identity", changed.participant());
            assertTrue(changed.checkpoints().isEmpty());
        }
    }

    @Test
    void malformedRecoveryBundleIsRefusedBeforeAnyParticipantCaptureOrWrite(@TempDir Path path) throws Exception {
        List<Checkpoint> original;
        try (var f = new Fixture(path.resolve("original"), 1)) { original = f.awaitReady().checkpoints(); }
        Path recovery = path.resolve("recovery");
        try (var f = new Fixture(recovery, 1)) {
            var bad = new ArrayList<>(original);
            bad.set(6, new Checkpoint("reactor", 3, "reactor/39", new Bytes(new byte[] {1})));
            f.retained = bad;
            assertEquals(Progress.PENDING, f.capture(128, 1).progress());
            assertEquals(0, f.identity.captures);
            f.nextValidation();
            var result = f.capture(128, 2);
            assertEquals(Fault.CONFLICT, result.fault());
            assertEquals("reactor", result.participant());
            assertEquals(0, f.identity.captures);
            try (var files = Files.walk(recovery)) {
                assertTrue(files.noneMatch(file -> file.toString().endsWith(".dat")));
            }
        }
    }

    @Test
    void recoveryKeepsEveryOriginalPayloadAndGeneration(@TempDir Path path) throws Exception {
        List<Checkpoint> original;
        try (var f = new Fixture(path.resolve("original"), 1)) { original = f.awaitReady().checkpoints(); }
        try (var f = new Fixture(path.resolve("recovery"), 3)) {
            f.retained = original;
            assertEquals(original, f.awaitReady().checkpoints());
            assertEquals(3, f.components.countOf(SHIP), "checkpoint writes do not install over live state");
        }
    }

    @Test
    void timedOutValidationCannotReviveOrPartiallyReleaseEarlierWriters(@TempDir Path path) throws Exception {
        try (var f = new Fixture(path, 1)) {
            f.blockValidation = true;
            f.finishCaptures(1);
            f.clock.set(TimeUnit.SECONDS.toNanos(11));
            assertEquals(Fault.TIMEOUT, f.capture(0, 2).fault());
            f.identity.resolved = true;
            assertThrows(IllegalStateException.class, () -> f.checkpoints.release(ID, HANDLE));
            assertEquals(0, f.identity.releases);
            assertEquals(0, f.componentPersistence.capture(f.components), "failed release must leave all fences held");
            f.nextValidation();
            assertEquals(Fault.TIMEOUT, f.capture(0, 3).fault());
            f.checkpoints.release(ID, HANDLE);
            assertEquals(1, f.identity.releases);
            assertTrue(f.componentPersistence.capture(f.components) > 0);
        }
    }

    @Test
    void conflictingClaimAndBackwardsTickCannotResetSharedBudget(@TempDir Path path) throws Exception {
        try (var f = new Fixture(path, 300)) {
            assertEquals(128, f.fillTick(5));
            assertEquals(Fault.CONFLICT, f.checkpoints.capture(new Id(ID.journal(), 2), HANDLE, BINDING,
                    List.of(), 128, new TickStamp(5)).fault());
            assertEquals(0, f.capture(128, 5).examined());
            assertEquals(Fault.CONFLICT, f.capture(128, 4).fault());
            assertTrue(f.capture(128, 6).checkpoints().isEmpty());
        }
    }

    private static final class Fixture implements AutoCloseable {
        final ComponentRegistry components = new ComponentRegistry(ProbeTypes.catalog());
        final PowerNetworkSystem power = new PowerNetworkSystem(components,
                new PowerTopologyScheduler(PowerTopologyBudgets.tierS(), SpanningForestEngine::new));
        final PowerAllocationSystem allocation = new PowerAllocationSystem(components, power);
        final AtomicLong clock = new AtomicLong();
        final ArrayDeque<Runnable> validationJobs = new ArrayDeque<>();
        final ExecutorService writer = Executors.newSingleThreadExecutor();
        final Identity identity = new Identity();
        final AsyncComponentPersistence componentPersistence;
        final PowerPersister powerPersistence;
        final PlanetCheckpoints checkpoints;
        List<Checkpoint> retained = List.of();
        boolean blockValidation;
        Fixture(Path path, int records) throws Exception {
            Files.createDirectories(path);
            for (int i = 0; i < records; i++) { register(i); }
            var discovered = new ShipLifecycleTransition(new ShipHandle(SHIP, ShipEpoch.INITIAL), HANDLE,
                    ShipLifecycleState.UNTRACKED, ShipLifecycleState.DISCOVERED,
                    LifecycleReason.APPEARED_IN_LOADED_SET, new TickStamp(0));
            power.onLifecycleTransition(discovered); allocation.onLifecycleTransition(discovered);
            allocation.install(new PowerAllocationPersistState(SHIP, Map.of(), Map.of()));
            var reactor = new ReactorThermalSystem(components, power, allocation, ReactorTuning.defaults(),
                    Optional.empty());
            reactor.install(new ReactorPersistState(SHIP, Map.of(), Map.of(), Map.of()));
            reactor.onLifecycleTransition(discovered);
            var shields = new ShieldSystem(components);
            shields.install(ShieldBankSnapshot.charged(SHIP, 100));
            var combat = new ShipCombatStatusSystem(new ShipCombatStatusSystem.Sources(components,
                    new ComponentConditionLedger(components), ship -> Optional.empty(),
                    (ship, cell) -> Optional.empty(),
                    ship -> OptionalInt.of(512)));
            combat.tick(1, List.of(SHIP));
            componentPersistence = new AsyncComponentPersistence(new FileComponentStore(path.resolve("components"),
                    new ComponentCodec(components.catalog())));
            powerPersistence = PowerPersister.offThread(
                    new FilePowerStore(path.resolve("power"), new PowerCodec()), 20);
            var allocationPersistence = new PowerAllocationPersister(new FilePowerAllocationStore(
                    path.resolve("power-alloc"), new PowerAllocationFrameCodec()), writer);
            checkpoints = new PlanetCheckpoints(identity,
                    new PlanetComponentCheckpoint(components, componentPersistence, clock::get),
                    new PlanetPowerCheckpoint(power, allocation, powerPersistence, allocationPersistence, clock::get),
                    new PlanetShieldCheckpoint(shields, new ShieldPersister(new FileShieldStore(
                            path.resolve("shields"), new ShieldCodec()), writer), clock::get),
                    new PlanetCombatCheckpoint(combat, new CombatStatusPersister(new FileCombatStatusStore(
                            path.resolve("combat-status"), new CombatStatusCodec()), writer), clock::get),
                    new PlanetReactorCheckpoint(reactor, new ReactorPersister(new FileReactorStore(
                            path.resolve("reactor"), new ReactorFrameCodec()), writer), clock::get),
                    new PlanetCheckpointBundle(components.catalog(), identity), validationJobs::add, clock::get);
        }
        void register(int x) {
            components.register(SHIP, ProbeTypes.MARKER,
                    new ComponentPlacement(new BlockCell(x, 0, 0), new ModelVector(0, 1, 0)),
                    new ComponentHealth(10, 10), ComponentOperatingState.OPERATIONAL, Optional.empty(),
                    ComponentCause.FIXTURE, new TickStamp(1)).orElseThrow();
        }
        PlanetCheckpoints.Capture capture(int budget, long tick) {
            return checkpoints.capture(ID, HANDLE, BINDING, retained, budget, new TickStamp(tick));
        }
        int fillTick(long tick) throws Exception {
            int total = 0; long until = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
            while (System.nanoTime() < until && total < 128) {
                var result = capture(128, tick); total += result.examined();
                assertEquals(Fault.NONE, result.fault(), result.participant());
                assertTrue(total <= 128);
                if (!blockValidation && !validationJobs.isEmpty()) { nextValidation(); }
                if (result.progress() == Progress.READY) { return total; }
                Thread.sleep(1);
            }
            return total;
        }
        int finishCaptures(long tick) throws Exception {
            int total = 0; long until = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
            while (System.nanoTime() < until) {
                var result = capture(128, tick); total += result.examined();
                assertEquals(Fault.NONE, result.fault(), result.participant());
                assertTrue(total <= 128);
                if (!validationJobs.isEmpty()) { return total; }
                Thread.sleep(1);
            }
            throw new AssertionError("captures did not finish");
        }
        PlanetCheckpoints.Capture awaitReady() throws Exception {
            for (long tick = 1; tick <= 10; tick++) {
                long until = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(100);
                while (System.nanoTime() < until) {
                    var result = capture(128, tick);
                    assertEquals(Fault.NONE, result.fault(), result.participant());
                    if (result.progress() == Progress.READY) { return result; }
                    if (!validationJobs.isEmpty()) { nextValidation(); }
                    Thread.sleep(1);
                }
            }
            throw new AssertionError("checkpoint bundle did not become ready");
        }
        void nextValidation() { CompletableFuture.runAsync(validationJobs.remove()).join(); }
        public void close() throws Exception {
            while (!validationJobs.isEmpty()) { nextValidation(); }
            writer.shutdown(); assertTrue(writer.awaitTermination(5, TimeUnit.SECONDS));
            powerPersistence.flush(power);
            componentPersistence.flush(components, failure -> { throw new AssertionError(failure); });
        }
    }

    private static final class Identity implements ShipCheckpointPort {
        boolean ownsFence = true;
        boolean resolved;
        int captures;
        int releases;
        public Capture capture(Id id, ShipHandle handle, Optional<Checkpoint> retained) {
            captures++;
            if (!ownsFence) { return new Capture(id, handle, Progress.REFUSED, Optional.empty(), Fault.CONFLICT); }
            return new Capture(id, handle, Progress.READY, Optional.of(retained.orElseGet(() ->
                    new Checkpoint("identity", 3, BINDING, new Bytes(new byte[] {1})))), Fault.NONE);
        }
        public Fault validateRetained(Checkpoint checkpoint, ShipHandle scope, String binding) {
            return binding.equals(BINDING) && checkpoint.payload().equals(new Bytes(new byte[] {1}))
                    ? Fault.NONE : Fault.CONFLICT;
        }
        public boolean releaseReady(Id id, ShipHandle handle) { return resolved; }
        public void release(Id id, ShipHandle handle) {
            if (!resolved) { throw new IllegalStateException("identity ownership unresolved"); }
            releases++;
        }
    }
}
