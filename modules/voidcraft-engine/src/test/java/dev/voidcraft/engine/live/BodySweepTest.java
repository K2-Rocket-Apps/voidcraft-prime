package dev.voidcraft.engine.live;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.block.BlockCollisionBox;
import dev.voidcraft.model.hull.ShipBand;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.space.Rotation;
import dev.voidcraft.model.space.ShipFrame;
import dev.voidcraft.model.space.WorldAabb;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import org.junit.jupiter.api.Test;

final class BodySweepTest {
    private static final DimensionKey WORLD = new DimensionKey("minecraft", "overworld");
    private static final BlockCell CELL = new BlockCell(0, 0, 0);
    private static final BlockCollisionBox FULL = BlockCollisionBox.FULL_CELL;
    private static final ShipFrame FRAME = new ShipFrame(WORLD, ModelPoint.ORIGIN, WorldPoint.ORIGIN,
            Rotation.IDENTITY, 1);

    private static WorldAabb player(double y, double height) {
        return new WorldAabb(WORLD, new WorldPoint(0.2, y, 0.2), new WorldPoint(0.8, y + height, 0.8));
    }

    @Test
    void aCrawlingBodyFitsTheDuctButCannotStandUpInsideIt() {
        var ceiling = new BlockCell(0, 1, 0);
        var crawl = new BodySweep(player(0, 1), new WorldVector(1, 0, 0), FRAME);
        assertTrue(crawl.hit(ceiling, FULL).isEmpty());
        var stand = new BodySweep(player(0, 1.8), WorldVector.ZERO, FRAME);
        var inside = stand.hit(ceiling, FULL).orElseThrow();
        assertEquals(0, inside.fraction());
        assertEquals(0.8, inside.penetration(), 1e-12);
    }

    @Test
    void aSlabStopsAFallAndAllowsHorizontalTravelAndJumping() {
        var slab = new BlockCollisionBox(0, 0, 0, 1, 0.5, 1);
        var fall = new BodySweep(player(2, 1.8), new WorldVector(0, -3, 0), FRAME);
        var floor = fall.hit(CELL, slab).orElseThrow();
        assertEquals(0.5, floor.fraction(), 1e-12);
        assertEquals(1, floor.normal().y(), 1e-12);
        for (var move : new WorldVector[] {new WorldVector(5, 0, 0), new WorldVector(0, 1, 0), WorldVector.ZERO}) {
            assertTrue(new BodySweep(player(0.5, 1.8), move, FRAME).hit(CELL, slab).isEmpty());
        }
        var down = new BodySweep(player(0.5, 1.8), new WorldVector(0, -1, 0), FRAME);
        assertEquals(0, down.hit(CELL, slab).orElseThrow().fraction(), 1e-12);
    }

    @Test
    void aThinLadderAndTheCeilingCannotBeSkippedInOneMove() {
        var ladder = new BlockCollisionBox(0, 0, 0.875, 1, 1, 1);
        var charge = new BodySweep(player(0, 1.8), new WorldVector(0, 0, 30), FRAME);
        assertEquals(0.075 / 30, charge.hit(CELL, ladder).orElseThrow().fraction(), 1e-12);
        var jump = new BodySweep(player(0, 1.8), new WorldVector(0, 2, 0), FRAME);
        var ceiling = jump.hit(new BlockCell(0, 2, 0), FULL).orElseThrow();
        assertEquals(0.1, ceiling.fraction(), 1e-12);
        assertEquals(-1, ceiling.normal().y(), 1e-12);
    }

    @Test
    void aCornerThatIsOnlyGrazedDoesNotSnagTheBody() {
        var moving = new BodySweep(player(0, 1.8), new WorldVector(1, 0, 1), FRAME);
        assertTrue(moving.hit(new BlockCell(1, 0, 0), new BlockCollisionBox(0, 0, 0, 1, 1, 0.4)).isEmpty());
        var corner = moving.hit(new BlockCell(1, 0, 1), FULL).orElseThrow();
        assertEquals(0.2, corner.fraction(), 1e-12);
    }

    @Test
    void aDeckRolledSixtyDegreesStopsTheBodyOnItsRealSurface() {
        var rotation = Rotation.ofAxisAngle(0, 0, 1, Math.PI / 3);
        var up = rotation.rotate(new ModelVector(0, 1, 0));
        var frame = new ShipFrame(WORLD, new ModelPoint(0.5, 1, 0.5), WorldPoint.ORIGIN, rotation, 1);
        var centre = WorldPoint.ORIGIN.plus(up.scaled(2));
        var probe = WorldAabb.around(WORLD, centre, 0.1);
        var hit = new BodySweep(probe, up.scaled(-4), frame).hit(CELL, FULL).orElseThrow();
        assertEquals((2 - 0.1 * (Math.sqrt(3) + 1) / 2) / 4, hit.fraction(), 1e-12);
        assertEquals(1, hit.normal().dot(up), 1e-12);
        var elsewhere = WorldAabb.around(new DimensionKey("minecraft", "the_end"), centre, 0.1);
        assertTrue(new BodySweep(elsewhere, up.scaled(-4), frame).hit(CELL, FULL).isEmpty());
    }

    @Test
    void tangentMotionOnTurnedSurfacesStaysClear() {
        for (int i = 1; i < 180; i++) {
            var frame = new ShipFrame(WORLD, new ModelPoint(0.5, 1, 0.5), WorldPoint.ORIGIN,
                    Rotation.ofAxisAngle(1, 2, 3, Math.toRadians(i)), 1);
            var up = frame.toWorld(new ModelVector(0, 1, 0));
            double height = 0.1 * (Math.abs(up.x()) + Math.abs(up.y()) + Math.abs(up.z()));
            var probe = WorldAabb.around(WORLD, WorldPoint.ORIGIN.plus(up.scaled(height)), 0.1);
            for (int sign : new int[] {-1, 1}) {
                var move = frame.toWorld(new ModelVector(sign, 0, 0));
                assertTrue(new BodySweep(probe, move, frame).hit(CELL, FULL).isEmpty(), "roll " + i);
            }
        }
    }

    @Test
    void horizontalWorldLimitDoesNotEraseAVerticalGap() {
        var anchor = new WorldPoint(29_999_980, 10, -29_999_980);
        var frame = new ShipFrame(WORLD, ShipBand.PIVOT, anchor, Rotation.IDENTITY, 1);
        var cell = new BlockCell(ShipBand.ORIGIN_XZ, (int) ShipBand.PIVOT.y(), ShipBand.ORIGIN_XZ);
        var centre = anchor.plus(new WorldVector(0.5, 1.25 + 1e-9, 0.5));
        var body = WorldAabb.around(WORLD, centre, 0.25);
        var fall = new BodySweep(body, new WorldVector(0, -2e-9, 0), frame);
        assertEquals(0.5, fall.hit(cell, FULL).orElseThrow().fraction(), 1e-6);
    }

    @Test
    void anEarlyHitIsStillRealWhenTheTotalJourneyIsVeryLong() {
        var foil = new BlockCollisionBox(0.5, 0, 0, 0.500000001, 1, 1);
        var body = WorldAabb.around(WORLD, new WorldPoint(0.25, 0.5, 0.5), 1e-9);
        var travel = new BodySweep(body, new WorldVector(20_000_000, 0, 0), FRAME);
        assertEquals((0.25 - 1e-9) / 20_000_000, travel.hit(CELL, foil).orElseThrow().fraction(), 1e-21);
    }

    @Test
    void exactLandingsCountButAStoppingGapDoesNot() {
        for (int i = 1; i <= 100; i++) {
            double y = 1 + 0.01 * i;
            var landing = new BodySweep(player(y, 1.8), new WorldVector(0, 1 - y, 0), FRAME);
            var shortFall = new BodySweep(player(y, 1.8), new WorldVector(0, 1 - y + 1e-9, 0), FRAME);
            assertEquals(1, landing.hit(CELL, FULL).orElseThrow().fraction(), 1e-12);
            assertTrue(shortFall.hit(CELL, FULL).isEmpty());
        }
    }

    @Test
    void passingACornerEarlyInTheMoveCannotClipOneAxis() {
        for (int i = 1; i <= 100; i++) {
            double at = 1 - i * 0.001;
            var box = new WorldAabb(WORLD, new WorldPoint(at - 0.6, 0.2, at), new WorldPoint(at, 0.8, at + 0.6));
            var move = new BodySweep(box, new WorldVector(1, 0, 1), FRAME);
            assertTrue(move.hit(new BlockCell(1, 0, 0), FULL).isEmpty(), "graze " + i);
        }
    }

    @Test
    void walkingOverASeamSeventyThreeBlocksFromTheAnchorDoesNotCatchAnInternalFace() {
        int x = ShipBand.ORIGIN_XZ;
        int y = (int) ShipBand.PIVOT.y();
        var frame = new ShipFrame(WORLD, ShipBand.PIVOT, new WorldPoint(-80, -8, 0),
                Rotation.ofAxisAngle(0, 0, 1, Math.toRadians(5)), 1);
        var p = frame.toWorld(new ModelPoint(x + 72.875, y + 1, x + 0.5));
        var body = new WorldAabb(WORLD, p.plus(new WorldVector(-0.6, 0, 0)), p.plus(new WorldVector(0, 1.8, 0.6)));
        var move = new BodySweep(body, frame.toWorld(new ModelVector(0.25, 0, 0)), frame);
        assertTrue(move.hit(new BlockCell(x + 72, y, x), FULL).isEmpty());
        assertTrue(move.hit(new BlockCell(x + 73, y, x), FULL).isEmpty());
    }

    @Test
    void translatingTheModelAnchorCannotBuryAPlayerStandingOnTheDeck() {
        for (int i = 1; i < 180; i++) {
            var rotation = Rotation.ofAxisAngle(1, 2, 3, Math.toRadians(i));
            var up = rotation.rotate(new ModelVector(0, 1, 0));
            var tangent = rotation.rotate(new ModelVector(1, 0, 0));
            var anchor = WorldPoint.ORIGIN.plus(rotation.rotate(new ModelVector(-128.5, -1, -0.5)));
            var frame = new ShipFrame(WORLD, ModelPoint.ORIGIN, anchor, rotation, 1);
            var cell = new BlockCell(128, 0, 0);
            double height = 0.1 * (Math.abs(up.x()) + Math.abs(up.y()) + Math.abs(up.z()));
            var probe = WorldAabb.around(WORLD, WorldPoint.ORIGIN.plus(up.scaled(height)), 0.1);
            assertTrue(new BodySweep(probe, tangent, frame).hit(cell, FULL).isEmpty(), "walk " + i);
            assertTrue(new BodySweep(probe, up, frame).hit(cell, FULL).isEmpty(), "jump " + i);
            var fall = new BodySweep(probe, up.scaled(-0.01), frame).hit(cell, FULL).orElseThrow();
            assertEquals(0, fall.fraction(), 1e-12);
            assertEquals(0, fall.penetration());
        }
    }

    @Test
    void nearlyAxisAlignedTangentDoesNotHitEitherSideOfTheSeam() {
        int x = ShipBand.ORIGIN_XZ;
        int y = (int) ShipBand.PIVOT.y();
        var frame = new ShipFrame(WORLD, ShipBand.PIVOT, new WorldPoint(256, 64, 256),
                Rotation.ofAxisAngle(1, 10, 1, Math.toRadians(270)), 1);
        var p = frame.toWorld(new ModelPoint(x + 0.875, y + 1, x + 0.5));
        var body = new WorldAabb(WORLD, p.plus(new WorldVector(0, 0, -0.6)), p.plus(new WorldVector(0.6, 1.8, 0)));
        var move = new BodySweep(body, frame.toWorld(new ModelVector(0.25, 0, 0)), frame);
        assertTrue(move.hit(new BlockCell(x, y, x), FULL).isEmpty());
        assertTrue(move.hit(new BlockCell(x + 1, y, x), FULL).isEmpty());
    }
}
