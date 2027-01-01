package dev.voidcraft.bootstrap.engine.own;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.contract.hull.AboardWire;
import dev.voidcraft.engine.live.BodySlide;
import dev.voidcraft.model.block.BlockCollisionBox;
import dev.voidcraft.model.hull.ShipBand;
import dev.voidcraft.model.hull.ShipId;
import dev.voidcraft.model.hull.SupportRecord;
import dev.voidcraft.model.space.BlockRegion;
import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.space.Rotation;
import dev.voidcraft.model.space.ShipFrame;
import dev.voidcraft.model.space.WorldPoint;
import java.util.List;
import java.util.Optional;
import java.util.function.Function;
import org.junit.jupiter.api.Test;

class AboardMoveCheckTest {
    private static final ShipId SHIP = new ShipId(123, 456);
    private static final ModelPoint FEET = ShipBand.PIVOT.plus(new ModelVector(0.5, 0, 0.5));
    private static final ModelVector HALF = new ModelVector(0.3, 0.9, 0.3);
    private static final BodySlide.Shape TILE = tile(0, -1);
    private static final AboardWire.Lookup VISIT = (visit, number) ->
            visit == 12 && number == 3 ? Optional.of(SHIP) : Optional.empty();

    private static BodySlide.Shape tile(int dx, int dy) {
        return new BodySlide.Shape(FEET.plus(new ModelVector(dx, dy, 0)).containingCell(),
                BlockCollisionBox.FULL_CELL);
    }

    private static AboardMoveCheck.Deck deck(int tick, ModelPoint feet, double reach,
            Function<BlockRegion, List<BodySlide.Shape>> shapes) {
        double roll = Math.toRadians(tick % 360) / 2;
        var rotation = Rotation.normalized(0, 0, Math.sin(roll), Math.cos(roll));
        var frame = new ShipFrame(new DimensionKey("minecraft", "overworld"), ShipBand.PIVOT,
                new WorldPoint(29_000_000 + tick, 81, 9), rotation, 1);
        var support = new SupportRecord.Deck(SHIP, 4, feet, ModelVector.ZERO, FEET);
        return new AboardMoveCheck.Deck(tick, 3L * tick, support, frame, HALF, reach, shapes);
    }

    private static AboardWire.Move move(long sequence, ModelPoint feet, boolean ground) {
        return new AboardWire.Move(12, sequence, 3, 4, sequence, feet, 0, 0, ground);
    }

    @Test
    void standingOnATurningDeckForAMinuteUsesNoWalkingAllowance() {
        var check = new AboardMoveCheck();
        for (int tick = 1; tick <= 1200; tick++) {
            var packet = AboardWire.move(AboardWire.encode(move(tick, FEET, true)));
            var result = check.check(packet, VISIT, deck(tick, FEET, 0, region -> List.of(TILE)));
            assertEquals(AboardMoveCheck.Status.ACCEPTED, result.status());
            assertEquals(FEET, result.feet());
            assertTrue(result.onDeck());
        }
    }

    @Test
    void aWallBetweenTwoClearEndsBlocksThePacket() {
        var check = new AboardMoveCheck();
        var deck = deck(60, FEET, 3, region -> List.of(TILE, tile(1, 0), tile(2, -1)));
        var move = move(1, FEET.plus(new ModelVector(2, 0, 0)), true);
        var stopped = check.check(move, VISIT, deck);
        assertEquals(AboardMoveCheck.Status.BLOCKED, stopped.status());
        assertTrue(stopped.feet().x() <= FEET.x() + 0.200001);
        assertEquals(AboardMoveCheck.Status.DUPLICATE, check.check(move, VISIT, deck).status());
    }

    @Test
    void theClientCannotGrantItselfAFloorOrWalkOutOfAnEmbeddedStart() {
        var check = new AboardMoveCheck();
        var air = check.check(move(1, FEET, true), VISIT, deck(5, FEET, 0, region -> List.of()));
        assertFalse(air.onDeck());
        assertEquals(AboardMoveCheck.Status.GROUND_MISMATCH, air.status());
        var stuck = check.check(move(2, FEET.plus(new ModelVector(1, 0, 0)), false), VISIT,
                deck(6, FEET, 2, region -> List.of(tile(0, 0))));
        assertEquals(AboardMoveCheck.Status.EMBEDDED, stuck.status());
        assertEquals(FEET, stuck.feet());
    }

    @Test
    void successiveReportsSpendOneServerTicksAllowanceEvenWhenTheyTurnBack() {
        var check = new AboardMoveCheck();
        var next = FEET.plus(new ModelVector(0.125, 0, 0));
        var step = check.check(move(1, next, true), VISIT, deck(8, FEET, 0.125, region -> List.of(TILE)));
        assertEquals(AboardMoveCheck.Status.ACCEPTED, step.status());
        var same = check.check(move(2, FEET, true), VISIT, deck(8, next, 0.125, region -> List.of(TILE)));
        assertEquals(AboardMoveCheck.Status.TOO_FAR, same.status());
        assertEquals(next, same.feet());
        var later = check.check(move(3, FEET, true), VISIT, deck(9, next, 0.125, region -> List.of(TILE)));
        assertEquals(AboardMoveCheck.Status.ACCEPTED, later.status());
    }

    @Test
    void staleFramesAndOutOfRangeTargetsDoNotScanBlocks() {
        var check = new AboardMoveCheck();
        var deck = deck(10, FEET, 1, region -> { throw new AssertionError(); });
        var stale = new AboardWire.Move(11, 1, 3, 4, 0, FEET, 0, 0, true);
        assertEquals(AboardMoveCheck.Status.WRONG_SHIP, check.check(stale, VISIT, deck).status());
        assertEquals(AboardMoveCheck.Status.WRONG_SHIP, check.check(move(1, FEET, true),
                (v, n) -> Optional.of(new ShipId(4, 3)), deck).status());
        var previous = new AboardWire.Move(12, 1, 3, 3, 0, FEET, 0, 0, true);
        assertEquals(AboardMoveCheck.Status.WRONG_SHIP, check.check(previous, VISIT, deck).status());
        var future = new AboardWire.Move(12, 2, 3, 4, 31, FEET, 0, 0, true);
        assertEquals(AboardMoveCheck.Status.FUTURE_STEP, check.check(future, VISIT, deck).status());
        var far = move(3, new ModelPoint(Double.MAX_VALUE, 0, 0), true);
        assertEquals(AboardMoveCheck.Status.TOO_FAR, check.check(far, VISIT, deck).status());
    }
}
