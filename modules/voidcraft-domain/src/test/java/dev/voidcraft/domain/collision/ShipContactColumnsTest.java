package dev.voidcraft.domain.collision;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.block.BlockCollisionBox;
import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.collision.CollisionWitness;
import dev.voidcraft.model.fault.ShipResult;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.space.Rotation;
import dev.voidcraft.model.space.ShipFrame;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import java.util.List;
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

    private static CollisionWitness offsetHit(double speed, Rotation roll, double shift) {
        var hit = EpisodeFixtures.shipOnShip(A, B, 10, speed, 64, new BlockCell(0, 4, 0));
        var old = (CollisionWitness.Body) hit.bodyB();
        var point = new ModelPoint(0, 4 + shift, shift);
        var frame = new ShipFrame(hit.dimension(), point, hit.point(), roll, 1);
        var b = new CollisionWitness.Body(old.before(), old.beforeResponse(), old.after(), frame,
                old.cell(), point, old.normal(), old.preContactPointVelocity(), old.derivedImpulse());
        return new CollisionWitness(hit.dimension(), hit.bodyA(), b, hit.point(), hit.normal(), hit.stepFraction(),
                hit.closingSpeed(), hit.engineImpulse(), hit.confidence(), hit.engine(), hit.provenance(),
                hit.separationMetres());
    }

    @Test
    void overlappingProbesReadEachOpposingCellOnceAndRereadOnTheNextMeasurement() {
        var seen = new java.util.HashSet<BlockCell>();
        var occupied = new java.util.concurrent.atomic.AtomicBoolean(true);
        var probe = new ShipContactColumns(new Port(c -> c.x() == 0, c -> {
            assertTrue(seen.add(c), "duplicate read of " + c);
            return occupied.get() && c.x() == 0;
        }));
        var hit = offsetHit(100, Rotation.IDENTITY, 0.25);
        assertEquals(9, probe.measure(hit, true).size());
        assertEquals(16, seen.size());
        seen.clear();
        occupied.set(false);
        assertTrue(probe.measure(hit, true).isEmpty());
        assertEquals(16, seen.size());
    }

    @Test
    void aFaceStraddlingFourBlocksIsOneColumnAtFullAreaOnBothHulls() {
        var one = new BlockCell(0, 4, 0);
        Predicate<BlockCell> sheet = c -> c.x() == 0 && Math.abs(c.y() - 4) <= 1 && Math.abs(c.z()) <= 1;
        for (double speed : new double[] {10, 30, 100, 300}) {
            for (var roll : List.of(Rotation.IDENTITY, Rotation.ofAxisAngle(1, 0, 0, 0.4))) {
                var hit = offsetHit(speed, roll, 0.25);
                for (boolean side : new boolean[]{true, false}) {
                    var port = side ? new Port(one::equals, sheet) : new Port(sheet, one::equals);
                    var result = new ShipContactColumns(port).measure(hit, side);
                    assertEquals(1, result.size());
                    var column = result.get(0);
                    assertEquals(1, column.areaSquareMetres(), 1e-8);
                    assertEquals(Math.min(1, speed / 60), column.depthMetres(), 1e-8);
                    var frame = side ? hit.bodyA().contactFrame()
                            : ((CollisionWitness.Body) hit.bodyB()).contactFrame();
                    var centre = frame.toModel(column.centroid());
                    assertEquals(4.5, centre.y(), 1e-8);
                    assertEquals(.5, centre.z(), 1e-8);
                }
            }
        }
    }

    @Test
    void aMissingCornerDoesNotBecomeABearingFaceEvenWithBackingAcrossAir() {
        var hit = offsetHit(100, Rotation.IDENTITY, 0.25);
        var one = hit.bodyA().cell();
        var port = new Port(one::equals, c -> c.x() == 0 && !(c.y() == 3 && c.z() == -1) || c.x() == 2);
        var result = new ShipContactColumns(port).measure(hit, true);
        assertEquals(1, result.size());
        assertEquals(1 - .25 * .25, result.get(0).areaSquareMetres(), 1e-8);
    }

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
    void theWitnessStaysInTheFirstPageEvenWithASingleColumnBudget() {
        var hit = EpisodeFixtures.shipOnShip(A, B, 10, 30, 64, new BlockCell(0, 4, 0));
        var columns = new ShipContactColumns(SLABS).measure(hit, true);
        assertEquals(hit.bodyA().cell(), columns.get(0).exterior());
    }

    @Test
    void aFastCrossingCannotCollapseTwoBroadFacesToTheWitnessCell() {
        var hit = EpisodeFixtures.shipOnShip(A, B, 10, 100, 64, new BlockCell(0, 4, 0));
        Predicate<BlockCell> skin = c -> c.x() == 0 && Math.abs(c.y() - 4) <= 1 && Math.abs(c.z()) <= 1;
        var probe = new ShipContactColumns(new Port(skin, skin));
        for (boolean side : new boolean[] {true, false}) {
            var columns = probe.measure(hit, side);
            assertEquals(9, columns.stream().map(ContactPatch.Column::exterior).distinct().count());
            assertEquals(9, columns.stream().mapToDouble(ContactPatch.Column::areaSquareMetres).sum(), 1e-8);
        }
    }

    @Test
    void crossingTheFirstLayerCannotHalveItsMeasuredStroke() {
        var cell = new BlockCell(0, 4, 0);
        var probe = new ShipContactColumns(new Port(cell::equals, cell::equals));
        for (double speed : new double[] {30, 59.99, 60, 60.01, 100, 300}) {
            var hit = EpisodeFixtures.shipOnShip(A, B, 10, speed, 64, cell);
            for (boolean side : new boolean[] {true, false}) {
                var columns = probe.measure(hit, side);
                assertEquals(1, columns.size());
                assertEquals(Math.min(1, speed / 60), columns.get(0).depthMetres(), 1e-8, "at " + speed);
            }
        }
    }

    @Test
    void aMissingFacingColumnCannotBeReplacedByMaterialAcrossTheGap() {
        var hit = EpisodeFixtures.shipOnShip(A, B, 10, 150, 64, new BlockCell(0, 4, 0));
        var probe = new ShipContactColumns(new Port(c -> c.x() == 0,
                c -> c.x() == 0 && c.z() == 0 || c.x() == 2));
        var columns = probe.measure(hit, true);
        assertEquals(3, columns.size());
        assertTrue(columns.stream().allMatch(column -> column.exterior().z() == 0));
    }

    @Test
    void slightPitchAtTheHelmCannotLeaveOneHullWithOnlyTheTangentSliver() {
        // Space helm flight, callback 33395: about 0.00075 rad pitch and virtually axial closure.
        var space = new DimensionKey("voidcraft", "space");
        var rotation = Rotation.ofAxisAngle(0, 0, 1, .00075);
        var cell = new BlockCell(0, 0, 0);
        var pointA = new ModelPoint(1, 0, .5);
        var pointB = new ModelPoint(0, 0, .5);
        var at = new WorldPoint(1, 0, .5);
        var a = new ShipFrame(space, pointA, at, rotation, 1);
        var b = new ShipFrame(space, pointB, at, Rotation.IDENTITY, 1);
        var movedA = new ShipFrame(space, pointA, new WorldPoint(1.5, 0, .5), rotation, 1);
        var movedB = new ShipFrame(space, pointB, new WorldPoint(.5, 0, .5), Rotation.IDENTITY, 1);
        var box = BlockCollisionBox.FULL_CELL;
        var left = ContactFootprint.entry(a, new ContactFootprint.Shape(movedA, cell, box),
                new ContactFootprint.Shape(b, cell, box), pointA, a.toModel(new WorldVector(-1, 0, 0)), .5, false);
        var right = ContactFootprint.entry(b, new ContactFootprint.Shape(movedB, cell, box),
                new ContactFootprint.Shape(a, cell, box), pointB, new ModelVector(1, 0, 0), .5, false);
        assertTrue(left.isPresent() && right.isPresent(), left + " vs " + right);
        assertTrue(left.get().areaSquareMetres() > .99);
        assertEquals(left.get().areaSquareMetres(), right.get().areaSquareMetres(), 1e-7);
        assertEquals(.5, left.get().depthMetres(), .001);
        assertEquals(left.get().depthMetres(), right.get().depthMetres(), 1e-7);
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
