package dev.voidcraft.persistence.hazard;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.hazard.HazardSystem;
import dev.voidcraft.model.damage.DamageKind;
import dev.voidcraft.model.damage.DamagePlan;
import dev.voidcraft.model.damage.EnergyAccount;
import dev.voidcraft.model.damage.PartitionVerdict;
import dev.voidcraft.model.damage.SplitObservation;
import dev.voidcraft.model.hazard.HazardTuning;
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
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class HazardPersistenceTest {

    private static final ShipKey SHIP = new ShipKey(32L);
    private static final ShipHandle HANDLE = new ShipHandle(SHIP, new ShipEpoch(2L));

    @TempDir
    Path directory;

    @Test
    @DisplayName("dirty hazards save atomically then restore only after the matching ship becomes active")
    void saveAndRestoreAfterActivation() {
        HazardPersister writer = new HazardPersister(new FileHazardStore(directory, new HazardCodec()));
        HazardSystem original = active();
        original.onDamageCommitted(plan(), new TickStamp(3L));
        original.solve(SHIP, new TickStamp(4L));
        original.onLifecycleTransition(new ShipLifecycleTransition(
                HANDLE,
                new ShipHandle(SHIP, new ShipEpoch(3L)),
                ShipLifecycleState.ACTIVE,
                ShipLifecycleState.QUIESCING,
                LifecycleReason.ABSENT_FROM_LOADED_SET,
                new TickStamp(5L)));
        original.onLifecycleTransition(new ShipLifecycleTransition(
                new ShipHandle(SHIP, new ShipEpoch(3L)),
                new ShipHandle(SHIP, new ShipEpoch(4L)),
                ShipLifecycleState.QUIESCING,
                ShipLifecycleState.SUSPENDED,
                LifecycleReason.ABSENT_FROM_LOADED_SET,
                new TickStamp(6L)));

        assertEquals(1, writer.saveDirty(original));
        assertTrue(Files.exists(directory.resolve("ship-32.dat")));
        assertTrue(original.snapshotDirty().isEmpty());

        HazardPersister reader = new HazardPersister(new FileHazardStore(directory, new HazardCodec()));
        assertEquals(1, reader.loadAll((file, failure) -> {
            throw new AssertionError(file, failure);
        }));
        HazardSystem restored = new HazardSystem(HazardTuning.defaults());
        assertEquals(0, reader.installPending(restored));
        activate(restored);
        assertEquals(1, reader.installPending(restored));
        restored.solve(SHIP, new TickStamp(5L));
        assertEquals(1, restored.last(SHIP).orElseThrow().hazards().size());
    }

    @Test
    @DisplayName("corrupt persisted hazards are reported and never overwritten by a failed load")
    void corruptDataRemainsForRecovery() throws Exception {
        Files.createDirectories(directory);
        Path corrupt = directory.resolve("ship-32.dat");
        Files.write(corrupt, new byte[] {1, 2, 3});
        HazardPersister persister = new HazardPersister(new FileHazardStore(directory, new HazardCodec()));

        assertEquals(0, persister.loadAll((file, failure) -> assertEquals("ship-32.dat", file)));
        assertTrue(Files.exists(corrupt));
        assertFalse(Files.size(corrupt) == 0L);
    }

    private static HazardSystem active() {
        HazardSystem hazards = new HazardSystem(HazardTuning.defaults());
        activate(hazards);
        return hazards;
    }

    private static void activate(HazardSystem hazards) {
        hazards.onLifecycleTransition(new ShipLifecycleTransition(
                new ShipHandle(SHIP, ShipEpoch.INITIAL),
                HANDLE,
                ShipLifecycleState.DISCOVERED,
                ShipLifecycleState.ACTIVE,
                LifecycleReason.INDEX_BUILD_PUBLISHED,
                new TickStamp(1L)));
    }

    private static DamagePlan plan() {
        return new DamagePlan(
                DamagePlan.SCHEMA_VERSION,
                HANDLE,
                1L,
                1L,
                DamageKind.BLAST,
                "weapon:impact:7",
                List.of(),
                List.of(),
                List.of(),
                EnergyAccount.afterShield(1, 0, 0),
                new SplitObservation(PartitionVerdict.CONNECTED, 0, 1),
                List.of(new BlockCell(3, 4, 5)),
                List.of(),
                false);
    }
}
