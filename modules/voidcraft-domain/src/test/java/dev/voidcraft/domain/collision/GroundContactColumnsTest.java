package dev.voidcraft.domain.collision;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.block.BlockCollisionBox;
import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.fault.ShipResult;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.space.WorldVector;
import java.util.List;
import java.util.function.Predicate;
import org.junit.jupiter.api.Test;

/** Issue #651 (B4): the measured footprint of a hull meeting the ground. */
class GroundContactColumnsTest {
    private static final ShipHandle A = EpisodeFixtures.ship(1);
    private static final BlockTypeId PLATE = new BlockTypeId("voidcraft", "hull_plate");
    private static final BlockTypeId STONE = new BlockTypeId("minecraft", "stone");
    private static final BlockTypeId SLAB = new BlockTypeId("minecraft", "smooth_stone_slab");

    private record Port(Predicate<BlockCell> hull, Predicate<BlockCell> ground, boolean slab)
            implements CollisionMaterialPort {
        @Override
        public ShipResult<Sample> hullMaterial(ShipHandle ship, BlockCell cell) {
            return ShipResult.of(hull.test(cell) ? new Sample(PLATE, true, 5, 6) : Sample.EMPTY);
        }

        @Override
        public ShipResult<Sample> terrainMaterial(DimensionKey dimension, BlockCell cell) {
            if (!ground.test(cell)) {
                return ShipResult.of(Sample.EMPTY);
            }
            return ShipResult.of(slab
                    ? new Sample(SLAB, true, 2, 6, List.of(new BlockCollisionBox(0, 0, 0, 1, .5, 1)))
                    : new Sample(STONE, true, 1.5, 6));
        }
    }

    @Test
    void aFlatKeelOnFlatGroundIsNineColumnsOfTheDistanceItWouldHaveSunk() {
        var witness = EpisodeFixtures.ontoGround(A, 10, 30);
        var columns = new GroundContactColumns(new Port(c -> c.y() == 0, c -> c.y() <= 63, false))
                .measure(witness);
        assertEquals(9, columns.size());
        for (var column : columns) {
            assertEquals(1, column.areaSquareMetres(), 1e-9);
            assertEquals(30 * GroundContactColumns.STEP_SECONDS, column.depthMetres(), 1e-9);
            assertEquals(0, column.exterior().y());
        }
    }

    @Test
    void aOneCellTipGetsOneColumnAndAirBeneathANeighbourGivesNone() {
        var witness = EpisodeFixtures.ontoGround(A, 10, 30);
        var tip = new GroundContactColumns(new Port(c -> c.equals(new BlockCell(0, 0, 0)), c -> c.y() <= 63, false));
        assertEquals(1, tip.measure(witness).size());
        var ledge = new GroundContactColumns(new Port(c -> c.y() == 0, c -> c.y() <= 63 && c.x() <= 0, false));
        assertEquals(6, ledge.measure(witness).size());
    }

    @Test
    void aSlabIsMeasuredByItsOwnShapeAndNotAFullCube() {
        var witness = EpisodeFixtures.ontoGround(A, 10, 30);
        var columns = new GroundContactColumns(new Port(c -> c.y() == 0, c -> c.y() == 63, true)).measure(witness);
        // The hull's bottom face is at y = 64; the slab's top is at 63.5: no overlap after half a metre of travel.
        assertTrue(columns.isEmpty());
        var deep = EpisodeFixtures.againstTerrain(A, 10, new WorldVector(0, -60, 0), new WorldVector(0, 1, 0));
        var sunk = new GroundContactColumns(new Port(c -> c.y() == 0, c -> c.y() == 63, true)).measure(deep);
        assertEquals(9, sunk.size());
        sunk.forEach(column -> assertEquals(.5, column.depthMetres(), 1e-9));
    }

    @Test
    void aFastKeelWhoseSliceHasPassedTheTopLayerStillMeetsTheGroundBelowIt() {
        // 90 m/s for one 60 Hz step is 1.5 m: the compressed slice is below the top stone layer by then.
        var witness = EpisodeFixtures.ontoGround(A, 10, 90);
        var columns = new GroundContactColumns(new Port(c -> c.y() == 0, c -> c.y() <= 63, false))
                .measure(witness);
        assertEquals(9, columns.size());
        columns.forEach(column -> assertEquals(1, column.areaSquareMetres(), 1e-9));
    }

    @Test
    void aShipAgainstAShipIsNotAGroundContact() {
        var witness = EpisodeFixtures.shipOnShip(A, EpisodeFixtures.ship(2), 10, 10, 64, new BlockCell(0, 0, 0));
        assertTrue(new GroundContactColumns(new Port(c -> true, c -> true, false)).measure(witness).isEmpty());
    }
}
