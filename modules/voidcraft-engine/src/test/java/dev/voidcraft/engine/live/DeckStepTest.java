package dev.voidcraft.engine.live;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.block.BlockCollisionBox;
import dev.voidcraft.model.hull.ShipBand;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockRegion;
import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.space.Rotation;
import dev.voidcraft.model.space.ShipFrame;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

class DeckStepTest {
    private static final DimensionKey WORLD = new DimensionKey("minecraft", "overworld");
    private static final WorldVector HALF = new WorldVector(0.3, 0.9, 0.3);
    private static final ModelPoint START = ShipBand.PIVOT;

    private static ShipFrame pose(int tick) {
        double roll = Math.toRadians(Math.min(60, tick)) / 2;
        double yaw = Math.toRadians(tick) / 2;
        var rotation = Rotation.normalized(Math.sin(yaw) * Math.sin(roll), Math.sin(yaw) * Math.cos(roll),
                Math.cos(yaw) * Math.sin(roll), Math.cos(yaw) * Math.cos(roll));
        return new ShipFrame(WORLD, START, new WorldPoint(29_000_000 + tick, 72, -600), rotation, 1);
    }

    private static List<BodySlide.Shape> floor(BlockRegion region) {
        var list = new ArrayList<BodySlide.Shape>();
        for (int x = region.min().x(); x <= region.max().x(); x++) {
            for (int z = region.min().z(); z <= region.max().z(); z++) {
                var cell = new BlockCell(x, (int) START.y() - 1, z);
                if (region.contains(cell)) {
                    list.add(new BodySlide.Shape(cell, BlockCollisionBox.FULL_CELL));
                }
            }
        }
        return list;
    }

    @Test
    void oneMinuteOfTurningAndRollingKeepsTheSameFeetEvenNearTheWorldBorder() {
        for (double stride : List.of(0.0, 0.125)) {
            ModelPoint feet = START;
            double distance = 0;
            for (int tick = 1; tick <= 1200; tick++) {
                double dx = ((tick - 1) / 80) % 2 == 0 ? stride : -stride;
                distance += dx;
                var step = DeckStep.move(pose(tick), feet, HALF, new ModelVector(dx, -0.08, 0), DeckStepTest::floor);
                assertFalse(step.slide().embedded(), "inside at tick " + tick);
                assertTrue(step.onDeck(), "no floor at tick " + tick);
                feet = step.feet();
                assertEquals(0, feet.minus(START.plus(new ModelVector(distance, 0, 0))).length(), 0.01, "tick " + tick);
            }
        }
    }

    @Test
    void walkingOffTheLastBlockReleasesTheDeckDuringTheSameMove() {
        var start = START.plus(new ModelVector(0.5, 0, 0.5));
        var tile = new BodySlide.Shape(start.plus(new ModelVector(0, -1, 0)).containingCell(),
                BlockCollisionBox.FULL_CELL);
        var ledge = DeckStep.move(pose(0), start, HALF, new ModelVector(0.79, -0.08, 0), r -> List.of(tile));
        assertTrue(ledge.onDeck(), "last centimetre of the box is still over the edge");
        var off = DeckStep.move(pose(0), ledge.feet(), HALF, new ModelVector(0.125, -0.08, 0), r -> List.of(tile));
        assertFalse(off.slide().contacts().isEmpty(), "started the move on the deck");
        assertFalse(off.onDeck(), "the whole box is beyond the edge");
        assertEquals(0.125, off.feet().x() - ledge.feet().x(), 1e-8);
    }

    @Test
    void supportDependsOnWhereTheBoxEndsEvenWithoutADownwardInput() {
        for (int tick : List.of(0, 30, 45, 60, 95, 245)) {
            var frame = pose(tick);
            var hovering = START.plus(new ModelVector(0, 0.0001, 0));
            var along = new ModelVector(0.125, 0, 0);
            var standing = DeckStep.move(frame, START, HALF, new ModelVector(0, 0, 0), DeckStepTest::floor);
            assertTrue(standing.onDeck(), "stood still at tick " + tick);
            assertTrue(DeckStep.move(frame, START, HALF, along, DeckStepTest::floor).onDeck());
            assertFalse(DeckStep.move(frame, hovering, HALF, along, DeckStepTest::floor).onDeck());
            assertFalse(DeckStep.move(frame, START, HALF, new ModelVector(0, 0.1, 0), DeckStepTest::floor).onDeck());
        }
    }

    private static List<BodySlide.Shape> duct(BlockRegion region) {
        var list = floor(region);
        for (int x = -11; x <= -7; x++) {
            for (int z = 6; z <= 8; z++) {
                var cell = START.plus(new ModelVector(x, z == 7 ? 1 : 0, z)).containingCell();
                if (region.contains(cell)) {
                    list.add(new BodySlide.Shape(cell, BlockCollisionBox.FULL_CELL));
                }
            }
        }
        return list;
    }

    @Test
    void aCrawlerHeldByDeckGravityTurnsWithTheDuct() {
        var feet = START.plus(new ModelVector(-9.5, 0, 7.5));
        var crawl = new WorldVector(0.3, 0.3, 0.3);
        var down = new ModelVector(0, -0.08, 0);
        // A free world-aligned box first crosses the ceiling between these ticks.
        assertTrue(DeckStep.move(pose(39), feet, crawl, down, DeckStepTest::duct).onDeck());
        assertTrue(DeckStep.move(pose(40), feet, crawl, down, DeckStepTest::duct).slide().embedded());
        for (int tick = 0; tick <= 1200; tick++) {
            var frame = pose(tick);
            var held = DeckStep.moveHeld(frame, feet, new ModelVector(0.3, 0.3, 0.3), down, DeckStepTest::duct);
            assertFalse(held.slide().embedded(), "inside at tick " + tick);
            assertTrue(held.onDeck(), "unsupported at tick " + tick);
            assertEquals(feet, held.feet());
            var up = frame.toWorld(new ModelVector(0, 1, 0));
            assertEquals(1, held.slide().contacts().get(0).normal().dot(up), 1e-12);
        }
        assertTrue(DeckStep.moveHeld(pose(40), feet, new ModelVector(0.3, 0.9, 0.3), down, DeckStepTest::duct)
                .slide().embedded());
    }

    @Test
    void aTurnedCrawlStillStopsAtTheSideWallAndReportsWorldTravel() {
        var feet = START.plus(new ModelVector(-9.5, 0, 7.5));
        var crawl = new ModelVector(0.3, 0.3, 0.3);
        var frame = pose(45);
        var push = new ModelVector(0.125, -0.08, 1.0);
        var move = DeckStep.moveHeld(frame, feet, crawl, push, DeckStepTest::duct);
        var expected = new ModelVector(0.125, 0, 0.2);
        assertTrue(move.onDeck());
        assertFalse(move.slide().embedded());
        assertEquals(0, move.feet().minus(feet).minus(expected).length(), 1e-8);
        assertEquals(0, move.slide().travelled().minus(frame.toWorld(expected)).length(), 1e-8);
    }

    @Test
    void aStandingBoxDoesNotFitACrawlSpace() {
        var feet = START.plus(new ModelVector(0.5, 0, 0.5));
        var roof = new BodySlide.Shape(feet.plus(new ModelVector(0, 1, 0)).containingCell(),
                BlockCollisionBox.FULL_CELL);
        var crawl = new WorldVector(0.3, 0.3, 0.3);
        var move = new ModelVector(0.25, 0, 0);
        assertTrue(DeckStep.move(pose(0), feet, HALF, move, r -> List.of(roof)).slide().embedded());
        var through = DeckStep.move(pose(0), feet, crawl, move, r -> List.of(roof));
        assertFalse(through.slide().embedded());
        assertEquals(feet.plus(move), through.feet());
    }

    @Test
    void anUpwardMoveStopsAtTheCeilingAndDoesNotCreateSupport() {
        var feet = START.plus(new ModelVector(0.5, 0, 0.5));
        var roof = feet.plus(new ModelVector(0, 2, 0)).containingCell();
        var step = DeckStep.move(pose(0), feet, HALF, new ModelVector(0, 0.5, 0), region -> {
            assertTrue(region.contains(roof));
            return List.of(new BodySlide.Shape(roof, BlockCollisionBox.FULL_CELL));
        });
        assertFalse(step.onDeck());
        assertEquals(0.2, step.feet().y() - feet.y(), 1e-9);
    }

    @Test
    void aBoxCannotHaveAZeroOrNegativeDimension() {
        assertThrows(IllegalArgumentException.class, () -> DeckStep.bounds(pose(0), START, WorldVector.ZERO));
    }
}
