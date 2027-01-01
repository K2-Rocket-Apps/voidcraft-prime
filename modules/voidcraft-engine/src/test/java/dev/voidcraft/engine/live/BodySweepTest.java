package dev.voidcraft.engine.live;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.block.BlockCollisionBox;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.space.Rotation;
import dev.voidcraft.model.space.ShipFrame;
import dev.voidcraft.model.space.WorldAabb;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import java.util.Random;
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
}
