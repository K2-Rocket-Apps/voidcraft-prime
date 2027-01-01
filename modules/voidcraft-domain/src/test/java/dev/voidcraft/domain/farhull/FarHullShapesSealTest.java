package dev.voidcraft.domain.farhull;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.ship.ShipBlockPort;
import dev.voidcraft.domain.ship.ShipDirectory;
import dev.voidcraft.domain.ship.ShipStructureListener;
import dev.voidcraft.model.block.BlockMutationPlan;
import dev.voidcraft.model.block.BlockSample;
import dev.voidcraft.model.block.BlockSection;
import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.block.CommittedPlan;
import dev.voidcraft.model.fault.FaultCode;
import dev.voidcraft.model.fault.ShipResult;
import dev.voidcraft.model.ship.ShipEpoch;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.ship.ShipLifecycleState;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockRegion;
import java.util.ArrayDeque;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.Executor;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * A finished scan is sealed on the mesher's thread, not the server's: sealing may share colours among up to 255, which
 * compares every pair, and renumbers up to 2,097,152 cells. A failure there ends as a mesh failure does.
 */
@DisplayName("a far hull's grid is sealed off the server tick")
class FarHullShapesSealTest {

    private static final ShipHandle SHIP = new ShipHandle(new ShipKey(7), ShipEpoch.INITIAL);
    private static final BlockTypeId PLATE = new BlockTypeId("voidcraft", "hull_plate");
    private static final BlockRegion EXTENT = BlockRegion.between(new BlockCell(0, 0, 0), new BlockCell(15, 15, 15));
    private static final long TICK = 1_000;

    /** A mesher that runs nothing until told. */
    private static final class Held implements Executor {
        final ArrayDeque<Runnable> tasks = new ArrayDeque<>();
        boolean refuse;

        @Override
        public void execute(Runnable task) {
            if (refuse) {
                throw new RejectedExecutionException("busy");
            }
            tasks.add(task);
        }

        void runAll() {
            while (!tasks.isEmpty()) {
                tasks.poll().run();
            }
        }
    }

    private static final ShipDirectory DIRECTORY = new ShipDirectory() {
        @Override
        public ShipResult<ShipHandle> resolve(ShipKey ship) {
            return ship.equals(SHIP.ship()) ? ShipResult.of(SHIP) : ShipResult.unavailable(FaultCode.SHIP_NOT_LOADED);
        }

        @Override
        public ShipResult<ShipLifecycleState> stateOf(ShipKey ship) {
            return ShipResult.unavailable(FaultCode.SHIP_NOT_LOADED);
        }

        @Override
        public Set<ShipHandle> activeShips() {
            return Set.of(SHIP);
        }
    };

    /** One section: a plate floor. */
    private static final ShipBlockPort BLOCKS = new ShipBlockPort() {
        @Override
        public ShipResult<BlockRegion> extentOf(ShipHandle ship) {
            return ShipResult.of(EXTENT);
        }

        @Override
        public boolean supportsSectionReads() {
            return true;
        }

        @Override
        public ShipResult<BlockSection> readSection(ShipHandle ship, int sectionX, int sectionY, int sectionZ) {
            short[] indices = new short[BlockSection.CELLS];
            for (int x = 0; x < BlockSection.EDGE; x++) {
                for (int z = 0; z < BlockSection.EDGE; z++) {
                    indices[BlockSection.index(x, 0, z)] = 1;
                }
            }
            return ShipResult.of(BlockSection.of(new BlockCell(0, 0, 0), List.of(BlockSection.Entry.AIR,
                    new BlockSection.Entry(PLATE, true, Optional.empty())), indices));
        }

        @Override
        public long maxSampleRegionCells() {
            return 0;
        }

        @Override
        public ShipResult<BlockSample> sample(ShipHandle ship, BlockCell cell) {
            throw new UnsupportedOperationException();
        }

        @Override
        public ShipResult<List<BlockSample>> sampleRegion(ShipHandle ship, BlockRegion region) {
            throw new UnsupportedOperationException();
        }

        @Override
        public ShipResult<CommittedPlan> commit(BlockMutationPlan plan) {
            throw new UnsupportedOperationException();
        }

        @Override
        public ShipResult<CommittedPlan> commitWithoutStructureNotification(BlockMutationPlan plan) {
            throw new UnsupportedOperationException();
        }

        @Override
        public void addStructureListener(ShipStructureListener listener) {
        }
    };

    private static FarHullShapes shapes(Held mesher, Function<FarHullGrid, FarHullGrid.Sealed> seal) {
        return new FarHullShapes(DIRECTORY, BLOCKS, type -> 0x707070, mesher, seal);
    }

    @Test
    @DisplayName("nothing is sealed on the tick the scan ends; the mesher seals it, and her shape comes back")
    void sealedOnTheMesher() {
        AtomicInteger sealed = new AtomicInteger();
        Held mesher = new Held();
        FarHullShapes shapes = shapes(mesher, grid -> {
            sealed.incrementAndGet();
            return grid.seal();
        });
        shapes.demand(SHIP.ship(), false, TICK);
        shapes.tick(TICK);
        assertEquals(1, mesher.tasks.size(), "the finished scan is handed to the mesher");
        assertEquals(0, sealed.get(), "the server tick sealed nothing");
        mesher.runAll();
        assertEquals(1, sealed.get());
        shapes.tick(TICK + 1);
        assertTrue(shapes.shape(SHIP.ship()).isPresent(), "her shape came back: " + shapes.describe());
    }

    @Test
    @DisplayName("a seal that fails ends as a mesh failure: no shape, counted, and she is scanned again")
    void aFailedSealIsAMeshFailure() {
        AtomicInteger attempts = new AtomicInteger();
        Held mesher = new Held();
        FarHullShapes shapes = shapes(mesher, grid -> {
            attempts.incrementAndGet();
            throw new IllegalStateException("seal broke");
        });
        shapes.demand(SHIP.ship(), false, TICK);
        shapes.tick(TICK);
        mesher.runAll();
        shapes.tick(TICK + 1);
        assertTrue(shapes.shape(SHIP.ship()).isEmpty());
        assertTrue(shapes.describe().endsWith("failures=1"), shapes.describe());
        long later = TICK + 1 + 2 * FarHullShapes.REFRESH_TICKS;
        shapes.demand(SHIP.ship(), false, later);
        shapes.tick(later);
        assertEquals(1, mesher.tasks.size(), "she was scanned again after the refresh");
        mesher.runAll();
        assertEquals(2, attempts.get());
    }

    @Test
    @DisplayName("a busy mesher leaves her unsealed and stale, and she is scanned again")
    void aBusyMesher() {
        AtomicInteger sealed = new AtomicInteger();
        Held mesher = new Held();
        mesher.refuse = true;
        FarHullShapes shapes = shapes(mesher, grid -> {
            sealed.incrementAndGet();
            return grid.seal();
        });
        shapes.demand(SHIP.ship(), false, TICK);
        shapes.tick(TICK);
        assertEquals(0, sealed.get());
        mesher.refuse = false;
        long later = TICK + 2 * FarHullShapes.REFRESH_TICKS;
        shapes.demand(SHIP.ship(), false, later);
        shapes.tick(later);
        mesher.runAll();
        shapes.tick(later + 1);
        assertEquals(1, sealed.get());
        assertTrue(shapes.shape(SHIP.ship()).isPresent());
    }
}
