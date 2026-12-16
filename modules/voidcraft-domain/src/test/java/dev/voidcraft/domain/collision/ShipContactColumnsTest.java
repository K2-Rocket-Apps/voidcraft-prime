package dev.voidcraft.domain.collision;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.collision.CollisionWitness;
import dev.voidcraft.model.fault.ShipResult;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.DimensionKey;
import java.util.function.Predicate;
import org.junit.jupiter.api.Test;

/** Issues #669 (C2) and #651 (B4): the measured footprint of one hull pressed by another. */
class ShipContactColumnsTest {
    private static final ShipHandle A = EpisodeFixtures.ship(1);
    private static final ShipHandle B = EpisodeFixtures.ship(2);
    private static final BlockTypeId PLATE = new BlockTypeId("voidcraft", "hull_plate");

    private record Port(Predicate<BlockCell> a, Predicate<BlockCell> b) implements CollisionMaterialPort {
        @Override
        public ShipResult<Sample> hullMaterial(ShipHandle ship, BlockCell cell) {
            boolean occupied = ship.equals(A) ? a.test(cell) : b.test(cell);
            return ShipResult.of(occupied ? new Sample(PLATE, true, 5, 6) : Sample.EMPTY);
        }

        @Override
        public ShipResult<Sample> terrainMaterial(DimensionKey dimension, BlockCell cell) {
            return ShipResult.of(Sample.EMPTY);
        }
    }

    private static final Port SLABS = new Port(c -> c.x() == 0 && Math.abs(c.y() - 4) <= 1 && Math.abs(c.z()) <= 1,
            c -> c.x() >= 0 && c.x() <= 3 && Math.abs(c.y() - 4) <= 1 && Math.abs(c.z()) <= 1);

    @Test
    void aSlowRamMeetsTheFacingCellsOfTheOtherHull() {
        var witness = EpisodeFixtures.shipOnShip(A, B, 10, 10, 64, new BlockCell(0, 4, 0));
        var columns = new ShipContactColumns(SLABS).measure(witness, true);
        assertEquals(9, columns.size());
        columns.forEach(column -> assertEquals(1, column.areaSquareMetres(), 1e-9));
    }

    @Test
    void aFastRamWhoseSliceHasPassedTheFacingLayerStillMeetsTheHullBehindIt() {
        // 120 m/s for one 60 Hz step is 2 m: the compressed slice is past the other hull's facing layer.
        var witness = EpisodeFixtures.shipOnShip(A, B, 10, 120, 64, new BlockCell(0, 4, 0));
        var columns = new ShipContactColumns(SLABS).measure(witness, true);
        assertEquals(9, columns.size());
        columns.forEach(column -> assertEquals(1, column.areaSquareMetres(), 1e-9));
    }

    @Test
    void theExactWitnessSurvivesACrossingOfTwoThinHulls() {
        var cell = new BlockCell(0, 4, 0);
        var thin = new Port(cell::equals, cell::equals);
        var hit = EpisodeFixtures.shipOnShip(A, B, 10, 120, 64, cell);
        var columns = new ShipContactColumns(thin).measure(hit, true);
        assertEquals(1, columns.size());
        assertEquals(1, columns.get(0).areaSquareMetres(), 1e-9);
        assertTrue(new ShipContactColumns(new Port(cell::equals, c -> false)).measure(hit, true).isEmpty());
    }

    @Test
    void aCoincidentEdgeIsNotAFullBearingFace() {
        var hit = EpisodeFixtures.shipOnShip(A, B, 10, 30, 64, new BlockCell(0, 4, 0));
        var a = hit.bodyA();
        var b = (CollisionWitness.Body) hit.bodyB();
        var edgeA = atEdge(a, a.cell());
        var edgeB = atEdge(b, b.cell().offset(0, 1, 0));
        var edge = new CollisionWitness(hit.dimension(), edgeA, edgeB, a.contactFrame().toWorld(edgeA.point()),
                hit.normal(), hit.stepFraction(), hit.closingSpeed(), hit.engineImpulse(), hit.confidence(),
                hit.engine(), hit.provenance(), hit.separationMetres());
        assertTrue(ContactEpisodeBook.seam(edge));
        assertTrue(!ContactEpisodeBook.seam(hit));
    }

    private static CollisionWitness.Body atEdge(CollisionWitness.Body body, BlockCell cell) {
        var point = body.point().plus(new dev.voidcraft.model.space.ModelVector(0, 0.5, 0));
        return new CollisionWitness.Body(body.before(), body.beforeResponse(), body.after(), body.contactFrame(),
                cell, point, body.normal(), body.preContactPointVelocity(), body.derivedImpulse());
    }

    @Test
    void aGroundContactIsNotAShipContact() {
        var witness = EpisodeFixtures.ontoGround(A, 10, 30);
        assertTrue(new ShipContactColumns(SLABS).measure(witness, true).isEmpty());
    }
}
