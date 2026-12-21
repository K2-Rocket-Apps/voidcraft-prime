package dev.voidcraft.bootstrap.collision;

import static org.junit.jupiter.api.Assertions.assertEquals;

import dev.voidcraft.domain.collision.CollisionMaterialPort;
import dev.voidcraft.domain.collision.CollisionWarning;
import dev.voidcraft.domain.collision.CollisionWarning.Ground;
import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.fault.FaultCode;
import dev.voidcraft.model.fault.ShipResult;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

final class WorldTerrainProbeTest {
    private static final DimensionKey WORLD = new DimensionKey("minecraft", "overworld");
    private final List<BlockCell> reads = new ArrayList<>();
    private boolean ready;
    private final WorldTerrainProbe probe = new WorldTerrainProbe(new CollisionMaterialPort() {
        @Override
        public ShipResult<Sample> hullMaterial(ShipHandle ship, BlockCell cell) {
            throw new AssertionError("Helm must sample world terrain");
        }

        @Override
        public ShipResult<Sample> terrainMaterial(DimensionKey dimension, BlockCell cell) {
            assertEquals(WORLD, dimension);
            reads.add(cell);
            if (cell.x() != -2080) { return ShipResult.of(Sample.EMPTY); }
            return ready ? ShipResult.of(new Sample(new BlockTypeId("minecraft", "stone"), true, 1.5, 6))
                    : ShipResult.unavailable(FaultCode.REGION_NOT_RESIDENT);
        }
    });

    @Test
    void eastRidgeStopsAtAnUnavailableColumnAndRetriesAfterItBecomesResident() {
        for (boolean resident : List.of(false, true)) {
            reads.clear();
            ready = resident;
            var result = probe.probe(WORLD, new WorldPoint(-2081.25, 143.1, -2623.4), new WorldVector(1, 0, 0), 8, 8);
            assertEquals(List.of(new CollisionWarning.Sample(1, Ground.CLEAR),
                    new CollisionWarning.Sample(2, resident ? Ground.SOLID : Ground.UNKNOWN)), result);
            assertEquals(List.of(new BlockCell(-2081, 143, -2624), new BlockCell(-2080, 143, -2624)), reads);
        }
    }

    @Test
    void emptyAndOversizedQueriesKeepTheReadBudget() {
        var forward = new WorldVector(0, 0, 1);
        assertEquals(List.of(), probe.probe(WORLD, WorldPoint.ORIGIN, forward, 0, 10));
        assertEquals(List.of(), probe.probe(WORLD, WorldPoint.ORIGIN, forward, 10, 0));
        probe.probe(WORLD, WorldPoint.ORIGIN, forward, 300, 300);
        assertEquals(CollisionWarning.MAX_SAMPLES, reads.size());
    }
}
