package dev.voidcraft.persistence.combat;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;

import dev.voidcraft.domain.combat.ShipCombatStatusSystem;
import dev.voidcraft.domain.component.ComponentRegistry;
import dev.voidcraft.domain.component.ComponentTypeCatalog;
import dev.voidcraft.domain.condition.ComponentConditionLedger;
import dev.voidcraft.model.combat.CombatCapability;
import dev.voidcraft.model.combat.CombatStatusCause;
import dev.voidcraft.model.combat.DestructionKind;
import dev.voidcraft.model.combat.EquipmentLoss;
import dev.voidcraft.model.combat.LostEquipment;
import dev.voidcraft.model.combat.ShipCombatRecord;
import dev.voidcraft.model.combat.ShipCombatStatus;
import dev.voidcraft.model.combat.StrikeProvenance;
import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.component.ComponentTypeId;
import dev.voidcraft.model.ship.LifecycleReason;
import dev.voidcraft.model.ship.ShipEpoch;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.ship.ShipLifecycleState;
import dev.voidcraft.model.ship.ShipLifecycleTransition;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.time.TickStamp;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.Set;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Issue #312: a ship's combat status survives a restart, and nothing unreadable is overwritten. */
class CombatStatusPersistenceTest {

    private static final ShipKey SHIP = new ShipKey(41L);

    @TempDir
    Path directory;

    @Test
    @DisplayName("every field of a record, cause and provenance included, round-trips through the codec")
    void codecRoundTrip() {
        CombatStatusCodec codec = new CombatStatusCodec();
        ShipCombatRecord killed = killed();
        assertEquals(killed, codec.decode(codec.encode(killed)));
        ShipCombatRecord destroyed = new ShipCombatRecord(SHIP, ShipCombatStatus.DESTROYED, 900L,
                new CombatStatusCause(Set.of(CombatCapability.POWER), Optional.of(DestructionKind.STRUCTURAL),
                        90, 200, List.of(), 3),
                Set.of(CombatCapability.values()), 2, 200);
        assertEquals(destroyed, codec.decode(codec.encode(destroyed)));
        ShipCombatRecord fresh = ShipCombatRecord.fresh(SHIP, 5L);
        assertEquals(fresh, codec.decode(codec.encode(fresh)));
    }

    @Test
    @DisplayName("a flipped byte fails the checksum, and a future schema is refused by name")
    void corruptAndFutureDataAreRefused() {
        CombatStatusCodec codec = new CombatStatusCodec();
        byte[] bytes = codec.encode(killed());
        byte[] flipped = bytes.clone();
        flipped[flipped.length - 3] ^= 0x40;
        assertThrows(CorruptCombatStatusDataException.class, () -> codec.decode(flipped));
        assertThrows(CorruptCombatStatusDataException.class, () -> codec.decode(new byte[3]));
        byte[] future = bytes.clone();
        future[Long.BYTES + 3] = 9;
        java.util.zip.CRC32 checksum = new java.util.zip.CRC32();
        checksum.update(future, Long.BYTES, future.length - Long.BYTES);
        java.nio.ByteBuffer.wrap(future).putLong(0, checksum.getValue());
        assertThrows(UnsupportedCombatStatusSchemaException.class, () -> codec.decode(future));
    }

    @Test
    @DisplayName("a dirty record is written once, and a restart restores it once its ship is active again")
    void restartRestoresThenRetirementDeletes() throws Exception {
        CombatStatusPersister writer = new CombatStatusPersister(
                new FileCombatStatusStore(directory, new CombatStatusCodec()));
        ShipCombatStatusSystem before = system();
        before.onLifecycleTransition(transition(1L, ShipLifecycleState.DISCOVERED, ShipLifecycleState.ACTIVE));
        before.install(killed());
        assertEquals(0, writer.saveDirty(before), "an installed record is what is already on disk");
        // The match runtime resets her for a new match: a changed record, so a dirty one.
        before.reset(SHIP, 1_000L);
        assertEquals(1, writer.saveDirty(before));
        Path file = directory.resolve("ship-41.dat");
        assertEquals(ShipCombatRecord.fresh(SHIP, 1_000L), new CombatStatusCodec().decode(Files.readAllBytes(file)));
        assertEquals(0, writer.saveDirty(before), "an acknowledged record is not written again");

        // What the last process wrote before it stopped.
        new FileCombatStatusStore(directory, new CombatStatusCodec()).save(killed());
        CombatStatusPersister reader = new CombatStatusPersister(
                new FileCombatStatusStore(directory, new CombatStatusCodec()));
        assertEquals(1, reader.loadAll((name, failure) -> {
            throw new AssertionError(name, failure);
        }));
        ShipCombatStatusSystem after = system();
        assertEquals(0, reader.installPending(after), "nothing is installed onto a ship not yet active");
        after.onLifecycleTransition(transition(1L, ShipLifecycleState.DISCOVERED, ShipLifecycleState.ACTIVE));
        assertEquals(1, reader.installPending(after));
        assertEquals(killed(), after.record(SHIP).orElseThrow(), "status, cause, provenance and latches restored");
        assertEquals(ShipCombatStatus.MISSION_KILLED, after.status(SHIP));

        after.onLifecycleTransition(transition(2L, ShipLifecycleState.ACTIVE, ShipLifecycleState.RETIRED));
        assertEquals(1, reader.saveDirty(after));
        assertFalse(Files.exists(file), "a retired ship's status is deleted");
    }

    @Test
    @DisplayName("an unreadable file is reported and left in place, byte for byte")
    void unreadableFileIsLeftAlone() throws Exception {
        Files.createDirectories(directory);
        Path file = directory.resolve("ship-41.dat");
        byte[] garbage = {1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13};
        Files.write(file, garbage);
        CombatStatusPersister reader = new CombatStatusPersister(
                new FileCombatStatusStore(directory, new CombatStatusCodec()));
        String[] reported = new String[1];
        assertEquals(0, reader.loadAll((name, failure) -> reported[0] = name));
        assertEquals("ship-41.dat", reported[0]);
        assertArrayEquals(garbage, Files.readAllBytes(file));

        // Her ship becomes active and is derived and changed: nothing is written over the unreadable file.
        ShipCombatStatusSystem system = system();
        system.onLifecycleTransition(transition(1L, ShipLifecycleState.DISCOVERED, ShipLifecycleState.ACTIVE));
        system.install(killed());
        system.reset(SHIP, 5L);
        assertEquals(0, reader.saveDirty(system), "a ship whose file could not be read is never written");
        assertArrayEquals(garbage, Files.readAllBytes(file));
        system.onLifecycleTransition(transition(2L, ShipLifecycleState.ACTIVE, ShipLifecycleState.RETIRED));
        assertEquals(0, reader.saveDirty(system));
        assertArrayEquals(garbage, Files.readAllBytes(file), "nor deleted");
    }

    @Test
    @DisplayName("a file holding another ship's record is refused, not installed onto the wrong ship")
    void misnamedFileIsUnreadable() throws Exception {
        Files.createDirectories(directory);
        Files.write(directory.resolve("ship-99.dat"), new CombatStatusCodec().encode(killed()));
        CombatStatusPersister reader = new CombatStatusPersister(
                new FileCombatStatusStore(directory, new CombatStatusCodec()));
        String[] reported = new String[1];
        assertEquals(0, reader.loadAll((name, failure) -> reported[0] = name));
        assertEquals("ship-99.dat", reported[0]);
        assertEquals(Set.of(new ShipKey(99L)), reader.unreadableShips());
    }

    private static ShipCombatRecord killed() {
        LostEquipment gun = new LostEquipment(new ComponentKey(17L),
                new ComponentTypeId("voidcraft", "weapon/beam_mount"),
                new BlockCell(3, -2, 9), CombatCapability.WEAPONS, EquipmentLoss.DESTROYED,
                Optional.of(new StrikeProvenance(Optional.of(new ShipKey(77L)), "beam:ship#77/12", 640L)));
        LostEquipment tube = new LostEquipment(new ComponentKey(18L),
                new ComponentTypeId("voidcraft", "launcher/mount"),
                new BlockCell(4, -2, 9), CombatCapability.WEAPONS, EquipmentLoss.REMOVED,
                Optional.of(new StrikeProvenance(Optional.empty(), "environment", 641L)));
        LostEquipment engine = new LostEquipment(new ComponentKey(19L),
                new ComponentTypeId("voidcraft", "propulsion/main_engine"), new BlockCell(0, 0, -8),
                CombatCapability.PROPULSION, EquipmentLoss.UNPOWERED, Optional.empty());
        CombatStatusCause cause = new CombatStatusCause(Set.of(CombatCapability.WEAPONS, CombatCapability.PROPULSION),
                Optional.empty(), 180, 200, List.of(gun, tube, engine), 0);
        return new ShipCombatRecord(SHIP, ShipCombatStatus.MISSION_KILLED, 642L, cause,
                Set.of(CombatCapability.values()), 2, 200);
    }

    private static ShipCombatStatusSystem system() {
        ComponentRegistry registry = new ComponentRegistry(new ComponentTypeCatalog());
        return new ShipCombatStatusSystem(new ShipCombatStatusSystem.Sources(registry,
                new ComponentConditionLedger(registry), ship -> Optional.empty(), (ship, cell) -> Optional.empty(),
                ship -> OptionalInt.empty()));
    }

    private static ShipLifecycleTransition transition(long epoch, ShipLifecycleState from, ShipLifecycleState to) {
        return new ShipLifecycleTransition(new ShipHandle(SHIP, new ShipEpoch(epoch)),
                new ShipHandle(SHIP, new ShipEpoch(epoch + 1)), from, to, LifecycleReason.APPEARED_IN_LOADED_SET,
                new TickStamp(epoch));
    }
}
