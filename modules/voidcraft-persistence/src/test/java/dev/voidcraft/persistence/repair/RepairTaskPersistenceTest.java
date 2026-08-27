package dev.voidcraft.persistence.repair;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.component.ComponentRegistry;
import dev.voidcraft.domain.component.ComponentTypeCatalog;
import dev.voidcraft.domain.repair.RepairInventoryPort;
import dev.voidcraft.domain.repair.RepairSystem;
import dev.voidcraft.domain.repair.RepairTuning;
import dev.voidcraft.domain.ship.ShipBlockPort;
import dev.voidcraft.domain.ship.ShipStructureListener;
import dev.voidcraft.model.block.BlockMutationPlan;
import dev.voidcraft.model.block.BlockSample;
import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.block.CommittedPlan;
import dev.voidcraft.model.fault.ShipResult;
import dev.voidcraft.model.repair.RepairActionKey;
import dev.voidcraft.model.repair.RepairFaultCode;
import dev.voidcraft.model.repair.RepairKind;
import dev.voidcraft.model.repair.RepairMaterial;
import dev.voidcraft.model.repair.RepairReservation;
import dev.voidcraft.model.repair.RepairTarget;
import dev.voidcraft.model.repair.RepairToolId;
import dev.voidcraft.model.ship.ShipEpoch;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockRegion;
import dev.voidcraft.model.time.TickStamp;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class RepairTaskPersistenceTest {

    private static final ShipKey SHIP = new ShipKey(51L);
    private static final ShipHandle HANDLE = new ShipHandle(SHIP, new ShipEpoch(2L));
    private static final ShipHandle OTHER_HANDLE = new ShipHandle(new ShipKey(52L), new ShipEpoch(2L));
    private static final BlockCell CELL = new BlockCell(3, 4, 5);

    @TempDir
    Path directory;

    @Test
    @DisplayName("outstanding repair work saves atomically and restores only after its ship is active")
    void saveAndRestoreAfterActivation() {
        RepairTaskPersister writer = new RepairTaskPersister(new FileRepairTaskStore(directory, new RepairTaskCodec()));
        RepairSystem original = repairs();
        var task = original.report(
                HANDLE,
                RepairKind.HULL_SEAL,
                new RepairTarget.Block(CELL),
                new BlockTypeId("voidcraft", "hull_plating"),
                "damage:restart",
                new TickStamp(3L)).orElseThrow();

        assertEquals(1, writer.saveDirty(original));
        assertTrue(Files.exists(directory.resolve("ship-51.dat")));
        assertTrue(original.snapshotDirty().isEmpty());

        RepairTaskPersister reader = new RepairTaskPersister(new FileRepairTaskStore(directory, new RepairTaskCodec()));
        assertEquals(1, reader.loadAll((file, failure) -> {
            throw new AssertionError(file, failure);
        }));
        RepairSystem restored = repairs();
        reader.reservePendingTaskIds(restored);
        var laterTask = restored.report(
                OTHER_HANDLE,
                RepairKind.HULL_SEAL,
                new RepairTarget.Block(CELL),
                "damage:other-ship",
                new TickStamp(4L)).orElseThrow();
        assertEquals(0, reader.installPending(restored, List.of()));
        assertEquals(1, reader.installPending(restored, List.of(HANDLE)));

        assertEquals(task, restored.tasks(HANDLE).get(0).id());
        assertEquals(2L, laterTask.value());
        assertEquals(new RepairTarget.Block(CELL), restored.tasks(HANDLE).get(0).target());
    }

    private static RepairSystem repairs() {
        AtomicLong planIds = new AtomicLong(1L);
        return new RepairSystem(
                RepairTuning.defaults(),
                unreachableBlocks(),
                new ComponentRegistry(new ComponentTypeCatalog()),
                (action, task) -> Optional.empty(),
                noInventory(),
                Optional.empty(),
                Optional.empty(),
                Optional.empty(),
                planIds::getAndIncrement);
    }

    private static RepairInventoryPort noInventory() {
        return new RepairInventoryPort() {
            @Override
            public Optional<RepairReservation> reserve(
                    RepairActionKey action, RepairToolId tool, RepairMaterial material) {
                return Optional.empty();
            }

            @Override
            public void consume(RepairReservation reservation) {
            }

            @Override
            public void refund(RepairReservation reservation) {
            }
        };
    }

    private static ShipBlockPort unreachableBlocks() {
        return new ShipBlockPort() {
            @Override
            public ShipResult<BlockRegion> extentOf(ShipHandle ship) {
                throw new AssertionError("repair persistence does not read blocks");
            }

            @Override
            public long maxSampleRegionCells() {
                return 1L;
            }

            @Override
            public ShipResult<BlockSample> sample(ShipHandle ship, BlockCell cell) {
                throw new AssertionError("repair persistence does not read blocks");
            }

            @Override
            public ShipResult<List<BlockSample>> sampleRegion(ShipHandle ship, BlockRegion region) {
                throw new AssertionError("repair persistence does not read blocks");
            }

            @Override
            public ShipResult<CommittedPlan> commit(BlockMutationPlan plan) {
                throw new AssertionError("repair persistence does not write blocks");
            }

            @Override
            public ShipResult<CommittedPlan> commitWithoutStructureNotification(
                    BlockMutationPlan plan) {
                throw new AssertionError("repair persistence does not write blocks");
            }

            @Override
            public void addStructureListener(ShipStructureListener listener) {
                throw new AssertionError("repair persistence does not observe blocks");
            }
        };
    }
}
