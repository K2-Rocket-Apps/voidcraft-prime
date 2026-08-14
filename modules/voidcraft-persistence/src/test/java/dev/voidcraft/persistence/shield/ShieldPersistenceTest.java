package dev.voidcraft.persistence.shield;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.component.ComponentRegistry;
import dev.voidcraft.domain.shield.ShieldEmitterTypes;
import dev.voidcraft.domain.shield.ShieldSystem;
import dev.voidcraft.model.component.ComponentCause;
import dev.voidcraft.model.component.ComponentHealth;
import dev.voidcraft.model.component.ComponentOperatingState;
import dev.voidcraft.model.component.ComponentPlacement;
import dev.voidcraft.model.component.ComponentRecord;
import dev.voidcraft.model.shield.ShieldBankSnapshot;
import dev.voidcraft.model.shield.ShieldRegion;
import dev.voidcraft.model.shield.ShieldRegionState;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.time.TickStamp;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ShieldPersistenceTest {

    @Test
    @DisplayName("independent region state and emitter keys round-trip through bytes")
    void roundTrip(@TempDir Path directory) {
        ComponentRegistry registry = new ComponentRegistry(ShieldEmitterTypes.catalog());
        ShipKey ship = new ShipKey(7L);
        ComponentRecord emitter = registry.register(
                ship,
                ShieldEmitterTypes.EMITTER,
                new ComponentPlacement(new BlockCell(2, 3, 4), new ModelVector(0, 0, 1)),
                new ComponentHealth(8, 8),
                ComponentOperatingState.OPERATIONAL,
                Optional.empty(),
                ComponentCause.EXPLICIT_MUTATION,
                new TickStamp(3L)).orElseThrow();
        ShieldSystem system = new ShieldSystem(registry);
        system.install(ShieldBankSnapshot.charged(ship, 120));
        system.setEmitters(ship, 0L, ShieldRegion.FORWARD, List.of(emitter.key())).orElseThrow();
        system.replaceRegion(
                ship,
                1L,
                new ShieldRegionState(ShieldRegion.PORT, 80, 20, false, true, 0.5, List.of()))
                .orElseThrow();

        ShieldPersister persister = new ShieldPersister(new FileShieldStore(directory, new ShieldCodec()));
        persister.saveDirty(system);
        assertTrue(system.snapshotDirty().isEmpty());

        ShieldSystem restored = new ShieldSystem(registry);
        assertEquals(1, persister.loadAll(restored));
        ShieldBankSnapshot bank = restored.snapshot(ship).orElseThrow();
        assertEquals(2L, bank.revision());
        assertEquals(List.of(emitter.key()), bank.region(ShieldRegion.FORWARD).emitters());
        assertEquals(20.0, bank.region(ShieldRegion.PORT).charge());
        assertTrue(bank.region(ShieldRegion.PORT).collapsed());
        assertEquals(120.0, bank.region(ShieldRegion.STARBOARD).charge());
        assertEquals(system.snapshot(ship).orElseThrow(), bank);
    }

    @Test
    @DisplayName("reload into an empty registry drops emitter keys that no longer validate")
    void missingEmittersAreStripped(@TempDir Path directory) {
        ComponentRegistry registry = new ComponentRegistry(ShieldEmitterTypes.catalog());
        ShipKey ship = new ShipKey(8L);
        ComponentRecord emitter = registry.register(
                ship,
                ShieldEmitterTypes.EMITTER,
                new ComponentPlacement(new BlockCell(1, 1, 1), new ModelVector(0, 0, 1)),
                new ComponentHealth(8, 8),
                ComponentOperatingState.OPERATIONAL,
                Optional.empty(),
                ComponentCause.EXPLICIT_MUTATION,
                new TickStamp(3L)).orElseThrow();
        ShieldSystem system = new ShieldSystem(registry);
        system.install(ShieldBankSnapshot.charged(ship, 50));
        system.setEmitters(ship, 0L, ShieldRegion.FORWARD, List.of(emitter.key())).orElseThrow();
        ShieldPersister persister = new ShieldPersister(new FileShieldStore(directory, new ShieldCodec()));
        persister.saveDirty(system);

        ShieldSystem empty = new ShieldSystem(new ComponentRegistry(ShieldEmitterTypes.catalog()));
        persister.loadAll(empty);
        assertTrue(empty.snapshot(ship).orElseThrow().region(ShieldRegion.FORWARD).emitters().isEmpty());
        assertEquals(1, empty.snapshotDirty().size());
    }

    @Test
    @DisplayName("a checksum mismatch or newer schema is refused")
    void corruptAndFutureAreRefused() {
        ShieldCodec codec = new ShieldCodec();
        byte[] bytes = codec.encode(ShieldBankSnapshot.charged(new ShipKey(1L), 10));
        bytes[bytes.length - 1] ^= 0x01;
        assertThrows(CorruptShieldDataException.class, () -> codec.decode(bytes));
        byte[] future = ShieldCodec.frame(99, new byte[] {1, 2, 3, 4});
        assertThrows(UnsupportedShieldSchemaException.class, () -> codec.decode(future));
    }
}
