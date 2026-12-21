package dev.voidcraft.domain.collision;

import static org.junit.jupiter.api.Assertions.*;

import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import org.junit.jupiter.api.Test;

class CollisionCommandTest {
    @Test
    void numericShipTargetIsNotMistakenForCoordinates() {
        var ram = (CollisionCommand.Ram) CollisionCommand.parse("ram 12 34 100 offset 0 8 0 spin 0 1 0");
        assertEquals("34", ram.target());
        assertNull(ram.point());
        assertEquals(100, ram.speed());
        assertEquals(new WorldVector(0, 8, 0), ram.offset());
        assertEquals(new WorldVector(0, 1, 0), ram.spin());
        var world = (CollisionCommand.Ram) CollisionCommand.parse("ram 12 0 80 60 30");
        assertEquals(new WorldPoint(0, 80, 60), world.point());
        assertNull(world.target());
    }

    @Test
    void carveIsBoundedToTwoFacesAndTenThousandBlocks() {
        var carve = (CollisionCommand.Carve) CollisionCommand.parse("carve 12 5000 front");
        assertEquals(new CollisionCommand.Carve("12", 5000, "front"), carve);
        for (String text : new String[] {"carve 12 0 front", "carve 12 10001 side", "carve 12 5 top",
                "carve 12 5", "carve 12 1.5 side"}) {
            assertThrows(IllegalArgumentException.class, () -> CollisionCommand.parse(text), text);
        }
    }

    @Test
    void shieldsAreOnlyStoodDownOrRaisedForOneShip() {
        assertEquals(new CollisionCommand.Shields("12", false), CollisionCommand.parse("shields 12 off"));
        assertEquals(new CollisionCommand.Shields("12", true), CollisionCommand.parse("shields 12 on"));
        for (String text : new String[] {"shields 12", "shields 12 down", "shields 12 off now"}) {
            assertThrows(IllegalArgumentException.class, () -> CollisionCommand.parse(text), text);
        }
    }

    @Test
    void rangeCanStageAnOpposingBowClearOfThePad() {
        assertEquals(new CollisionCommand.Target("2", "opposing", 15), CollisionCommand.parse("target 2 opposing 15"));
        assertEquals(new CollisionCommand.Target("2", "raise", 40), CollisionCommand.parse("target 2 raise 40"));
        for (String invalid : new String[] {"raise 257", "raise -1", "opposing 1001", "opposing NaN"}) {
            assertThrows(IllegalArgumentException.class, () -> CollisionCommand.parse("target 2 " + invalid));
        }
    }

    @Test
    void malformedOrUnboundedInputCannotReachMutation() {
        for (String text : new String[] {"", "drop 1 NaN", "ram 1 2 Infinity", "ram 1 2 -1",
                "ram 1 2 10 offset 0 0", "ram 1 2 10 spin 0 0 0 spin 1 0 0", "reset extra",
                "graze 1 2 10 91", "record 10001", "where", "where 1 2", "fixture wall 0 1.5 0",
                "target 1 unknown 2"}) {
            assertThrows(IllegalArgumentException.class, () -> CollisionCommand.parse(text), text);
        }
    }

    @Test
    void whereNamesOneShipAndReadsNothingElse() {
        assertEquals("ship#7", ((CollisionCommand.Where) CollisionCommand.parse("where ship#7")).ship());
    }

    @Test
    void defaultsAndEveryVerbAreExplicit() {
        assertEquals(-0.0, ((CollisionCommand.Drop) CollisionCommand.parse("drop 1 10")).vy());
        assertEquals(-5, ((CollisionCommand.Drop) CollisionCommand.parse("drop 1 10 -5")).vy());
        for (String text : new String[] {"rest 1", "status", "reset", "stop", "record 10000",
                "graze 1 2 30 45", "fixture water 0 80 0", "hull canopy_glass 0 90 0",
                "target 2 stationary 0", "target 2 away 10", "target 2 toward 10", "target 2 spin 1"}) {
            assertNotNull(CollisionCommand.parse(text), text);
        }
    }
}
