package dev.voidcraft.bootstrap.scenario;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.adapter.fake.FakeShipWorld;
import dev.voidcraft.domain.shield.ShieldSystem;
import dev.voidcraft.model.shield.ShieldBankSnapshot;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.persistence.shield.FileShieldStore;
import dev.voidcraft.persistence.shield.ShieldCodec;
import dev.voidcraft.persistence.shield.ShieldPersister;
import dev.voidcraft.persistence.shield.ShieldStore;
import java.io.UncheckedIOException;
import java.nio.file.AccessDeniedException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ShipSpawnShieldPersistenceTest {

    @Test
    void independentlySpawnedEndeavoursSaveDespiteOneDeniedBankAndReload(@TempDir Path directory) {
        ScenarioHarness harness = new ScenarioHarness();
        ShipSpawnService spawns = new ShipSpawnService(harness.systems, new FakeScenarioStage(harness.world));
        harness.spawns = spawns;
        harness.step(null);
        ShipKey first = spawn(harness, spawns, -600);
        ShipKey second = spawn(harness, spawns, 600);
        assertNotEquals(first, second);
        ShieldSystem shields = harness.systems.shields();
        assertEquals(first, shields.snapshot(first).orElseThrow().ship());
        assertEquals(second, shields.snapshot(second).orElseThrow().ship());
        FileShieldStore files = new FileShieldStore(directory, new ShieldCodec());
        class LockedStore implements ShieldStore {
            boolean locked = true;

            @Override
            public Optional<ShieldBankSnapshot> load(ShipKey ship) {
                return files.load(ship);
            }

            @Override
            public List<ShieldBankSnapshot> loadAll() {
                return files.loadAll();
            }

            @Override
            public void delete(ShipKey ship) {
                files.delete(ship);
            }

            @Override
            public void save(ShieldBankSnapshot snapshot) {
                if (locked && snapshot.ship().equals(first)) {
                    throw new UncheckedIOException(new AccessDeniedException("ship-" + first.value() + ".dat"));
                }
                files.save(snapshot);
            }
        }
        LockedStore store = new LockedStore();
        ShieldPersister persister = new ShieldPersister(store);
        List<ShieldPersister.Failure> failures = new ArrayList<>();
        persister.saveDirty(shields, failures::add);
        assertEquals(1, failures.size());
        assertEquals(first, failures.get(0).ship());
        assertEquals(List.of(first), shields.snapshotDirty().stream().map(ShieldBankSnapshot::ship).toList());
        assertTrue(files.load(second).isPresent());
        assertFalse(files.load(first).isPresent());
        store.locked = false;
        persister.flush(shields, failures::add);
        ShieldSystem reopened = new ShieldSystem(harness.systems.registry());
        assertEquals(2, new ShieldPersister(new FileShieldStore(directory, new ShieldCodec())).loadAll(reopened));
        assertEquals(shields.snapshot(first), reopened.snapshot(first));
        assertEquals(shields.snapshot(second), reopened.snapshot(second));
        assertTrue(reopened.snapshotDirty().isEmpty());
    }

    private static ShipKey spawn(ScenarioHarness harness, ShipSpawnService spawns, double x) {
        List<String> told = spawns.spawn("endeavour", FakeShipWorld.OVERWORLD,
                new WorldPoint(x, FakeScenarioStage.SURFACE_Y + 1, 0.5), 0,
                Optional.of(UUID.fromString("00000000-0000-0000-0000-00000000c041")));
        int number = Integer.parseInt(told.get(0).replaceAll(".* as spawned ship (\\d+):.*", "$1"));
        harness.runUntil(null, 500, () -> spawns.built(number));
        assertTrue(spawns.built(number), spawns.spawned().toString());
        return spawns.ship(number).orElseThrow().key();
    }
}
