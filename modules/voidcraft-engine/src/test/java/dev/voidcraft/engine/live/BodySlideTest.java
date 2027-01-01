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
import java.util.List;
import org.junit.jupiter.api.Test;

class BodySlideTest {
    private static final DimensionKey WORLD = new DimensionKey("minecraft", "overworld");
    private static final ShipFrame FRAME = new ShipFrame(WORLD, ModelPoint.ORIGIN, WorldPoint.ORIGIN,
            Rotation.IDENTITY, 1);
    private static final WorldAabb BODY = new WorldAabb(WORLD, new WorldPoint(0.25, 1.25, 0.25),
            new WorldPoint(0.75, 2.25, 0.75));
    private static final BodySlide.Shape FLOOR = block(0, 0, 0);

    private static BodySlide.Shape block(int x, int y, int z) {
        return new BodySlide.Shape(new BlockCell(x, y, z), BlockCollisionBox.FULL_CELL);
    }

    @Test
    void landingOnTheJointBetweenTwoBlocksAllowsTheWholeStrideInEitherCellOrder() {
        var next = block(1, 0, 0);
        for (var deck : List.of(List.of(FLOOR, next), List.of(next, FLOOR))) {
            var result = BodySlide.resolve(BODY, new WorldVector(1, -1, 0), FRAME, deck);
            assertEquals(new WorldVector(1, -0.25, 0), result.travelled());
            assertEquals(1, result.contacts().size());
            assertEquals(1, result.contacts().get(0).normal().y());
        }
    }

    @Test
    void aSeamInAVerticalWallCannotClipTravelAlongIt() {
        var high = block(1, 1, 0);
        var low = block(1, 0, 0);
        var result = BodySlide.resolve(BODY, new WorldVector(1, -1, 0), FRAME, List.of(low, high));
        assertEquals(new WorldVector(0.25, -1, 0), result.travelled());
        assertEquals(1, result.contacts().size());
    }

    @Test
    void simultaneousFloorAndWallStopBothComponentsButLeaveSidewaysTravel() {
        var wall = block(1, 1, 0);
        for (var obstacles : List.of(List.of(wall, FLOOR), List.of(FLOOR, wall))) {
            var result = BodySlide.resolve(BODY, new WorldVector(1, -1, 0.2), FRAME, obstacles);
            assertEquals(new WorldVector(0.25, -0.25, 0.2), result.travelled());
            assertEquals(2, result.contacts().size());
        }
    }

    @Test
    void aSecondSweepAfterLandingMustStillFindAWall() {
        var result = BodySlide.resolve(BODY, new WorldVector(3, -2, 0), FRAME, List.of(block(2, 1, 0), FLOOR));
        assertEquals(new WorldVector(1.25, -0.25, 0), result.travelled());
        assertEquals(2, result.contacts().size());
    }

    @Test
    void stopForRecoveryIfTheInitialPoseIsInsideABlock() {
        var result = BodySlide.resolve(BODY, new WorldVector(1, 0, 0), FRAME, List.of(block(0, 1, 0)));
        assertTrue(result.embedded());
        assertEquals(WorldVector.ZERO, result.travelled());
    }

    @Test
    void aShortSlideOnATiltedDeckDoesNotKeepHittingTheSameFaceAtZero() {
        for (int i = 1; i < 180; i++) {
            var rotation = Rotation.ofAxisAngle(1, 2, 3, Math.toRadians(i));
            var up = rotation.rotate(new ModelVector(0, 1, 0));
            var tangent = rotation.rotate(new ModelVector(1, 0, 0));
            var frame = new ShipFrame(WORLD, new ModelPoint(0.5, 1, 0.5), WorldPoint.ORIGIN, rotation, 1);
            double height = 0.1 * (Math.abs(up.x()) + Math.abs(up.y()) + Math.abs(up.z()));
            var probe = WorldAabb.around(WORLD, WorldPoint.ORIGIN.plus(up.scaled(height + 0.25)), 0.1);
            var move = up.scaled(-0.5).plus(tangent.scaled(0.01));
            var result = BodySlide.resolve(probe, move, frame, List.of(FLOOR));
            assertEquals(1, result.contacts().size(), "tilt " + i);
            assertEquals(0.01, result.travelled().dot(tangent), 1e-12);
            assertEquals(-0.25, result.travelled().dot(up), 1e-12);
        }
    }
}
